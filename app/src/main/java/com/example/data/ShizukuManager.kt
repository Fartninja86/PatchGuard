package com.example.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.InputStreamReader

private const val TAG = "ShizukuManager"
private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
private const val SHIZUKU_PERMISSION_REQUEST_CODE = 4201
private const val SHIZUKU_MAX_OUTPUT_CHARS = 18000
private const val SHIZUKU_COMMAND_TIMEOUT_MS = 8000L

private val SAFE_SHIZUKU_BINARIES = setOf(
    "dumpsys", "am", "pm", "getprop", "uname", "id", "df", "uptime"
)

private val SAFE_DUMPSYS_SERVICES = setOf(
    "package", "meminfo", "activity", "batterystats", "usagestats", "gfxinfo",
    "battery", "thermalservice", "deviceidle"
)

private val SAFE_AM_SUBCOMMANDS = setOf("get-standby-bucket", "get-current-user")
private val SAFE_PM_SUBCOMMANDS = setOf("path", "dump")
private val PACKAGE_NAME_REGEX = Regex("^[a-zA-Z0-9_.]+$")
private val SHELL_META_REGEX = Regex("""[;&|`$<>]""")

data class ShizukuStatus(
    val isInstalled: Boolean = false,
    val isBinderAlive: Boolean = false,
    val isPermissionGranted: Boolean = false,
    val apiVersion: Int = -1,
    val uid: Int = -1,
    val statusMessage: String = "Checking Shizuku status…"
) {
    val privilegeMode: String
        get() = when {
            !isBinderAlive -> "Standby"
            uid == 0 -> "Root Mode (UID 0)"
            uid == 2000 -> "ADB Shell (UID 2000)"
            uid > 0 -> "UID $uid"
            else -> "Binder Active"
        }

    val canRunDiagnostics: Boolean
        get() = isBinderAlive && isPermissionGranted
}

data class LiveAppDiagnostics(
    val packageName: String,
    val compilerFilter: String,
    val compilationReason: String,
    val standbyBucket: String,
    val pssMemoryMb: String,
    val rawSummary: String,
    val source: String,
    val timestampMillis: Long = System.currentTimeMillis()
)

object ShizukuDiagnosticParsers {

    fun isValidPackageName(pkg: String): Boolean =
        pkg.length in 3..180 && PACKAGE_NAME_REGEX.matches(pkg)

    fun isAllowedReadOnlyCommand(args: List<String>): Boolean {
        if (args.isEmpty()) return false
        if (args.any { SHELL_META_REGEX.containsMatchIn(it) }) return false
        val binary = args[0]
        if (binary !in SAFE_SHIZUKU_BINARIES) return false
        return when (binary) {
            "dumpsys" -> {
                val service = args.getOrNull(1) ?: return false
                service in SAFE_DUMPSYS_SERVICES
            }
            "am" -> args.getOrNull(1) in SAFE_AM_SUBCOMMANDS
            "pm" -> args.getOrNull(1) in SAFE_PM_SUBCOMMANDS
            else -> true
        }
    }

    fun parseDexoptFilter(output: String, packageName: String): Pair<String, String> {
        val statusRegex = Regex("""status=([a-zA-Z0-9_-]+)""")
        val reasonRegex = Regex("""reason=([a-zA-Z0-9_-]+)""")

        val lines = output.lines()
        val scopedStart = lines.indexOfFirst { it.contains("[$packageName]") || it.contains("Package [$packageName]") }
        val searchWindow = if (scopedStart >= 0) {
            lines.subList(scopedStart, (scopedStart + 45).coerceAtMost(lines.size))
        } else {
            lines
        }

        // Prefer dexopt/arm64 status line when present
        val statusLine = searchWindow.firstOrNull {
            it.contains("status=") && (it.contains("arm64") || it.contains("arm") || it.contains("x86") || it.contains("reason="))
        } ?: searchWindow.firstOrNull { it.contains("status=") }

        val status = statusLine?.let { statusRegex.find(it)?.groupValues?.getOrNull(1) } ?: "Unknown"
        val reason = statusLine?.let { reasonRegex.find(it)?.groupValues?.getOrNull(1) } ?: "Unknown"
        return status to reason
    }

    fun parseStandbyBucket(output: String): String {
        val token = Regex("""\b(\d{1,2})\b""").find(output)?.groupValues?.getOrNull(1)?.toIntOrNull()
        return when (token) {
            5 -> "EXEMPTED (5)"
            10 -> "ACTIVE (10)"
            20 -> "WORKING_SET (20)"
            30 -> "FREQUENT (30)"
            40 -> "RARE (40)"
            45 -> "RESTRICTED (45)"
            50 -> "NEVER (50)"
            else -> output.trim().take(24).ifBlank { "Unknown" }
        }
    }

    fun parsePssMemoryMb(output: String): String {
        val totalPssMatch = Regex("""TOTAL\s+PSS:\s*(\d+)""", RegexOption.IGNORE_CASE)
            .find(output)
            ?: Regex("""^\s*TOTAL\s+(\d+)""", setOf(RegexOption.MULTILINE, RegexOption.IGNORE_CASE))
                .find(output)
        val kb = totalPssMatch?.groupValues?.getOrNull(1)?.toLongOrNull() ?: return "Not running"
        return String.format("%.1f MB", kb / 1024.0)
    }
}

/**
 * Lifecycle-aware Shizuku binder status, permission, and read-only diagnostic manager.
 * Only executes strictly allowlisted non-destructive diagnostic queries (dumpsys/am get-standby-bucket/pm path).
 */
class ShizukuManager(private val context: Context) {

    private val _status = MutableStateFlow(ShizukuStatus())
    val status: StateFlow<ShizukuStatus> = _status.asStateFlow()

    private var listenersRegistered = false

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        refresh()
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        refresh()
    }

    private val permissionListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == SHIZUKU_PERMISSION_REQUEST_CODE) {
                Log.d(TAG, "Shizuku permission result: $grantResult")
                refresh()
            }
        }

    fun startListening() {
        if (!listenersRegistered) {
            runCatching {
                Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
                Shizuku.addBinderDeadListener(binderDeadListener)
                Shizuku.addRequestPermissionResultListener(permissionListener)
                listenersRegistered = true
            }.onFailure {
                Log.w(TAG, "Unable to attach Shizuku listeners", it)
            }
        }
        refresh()
    }

    fun stopListening() {
        if (listenersRegistered) {
            runCatching {
                Shizuku.removeBinderReceivedListener(binderReceivedListener)
                Shizuku.removeBinderDeadListener(binderDeadListener)
                Shizuku.removeRequestPermissionResultListener(permissionListener)
            }
            listenersRegistered = false
        }
    }

    fun refresh() {
        val installed = try {
            context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        } catch (_: Exception) {
            false
        }

        val binderAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!binderAlive) {
            _status.value = ShizukuStatus(
                isInstalled = installed,
                isBinderAlive = false,
                isPermissionGranted = false,
                apiVersion = -1,
                uid = -1,
                statusMessage = if (installed) {
                    "Shizuku is installed, but its service is not running. Start it via Wireless Debugging or ADB."
                } else {
                    "Shizuku app is not installed. Optional — install Shizuku to run privileged terminal diagnostics directly on-device."
                }
            )
            return
        }

        val version = runCatching { Shizuku.getVersion() }.getOrDefault(-1)
        val uid = runCatching { Shizuku.getUid() }.getOrDefault(-1)
        val granted = runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

        val message = if (granted) {
            "Connected to Shizuku v$version (${if (uid == 0) "Root" else "ADB Shell"}). Live read-only diagnostics ready."
        } else {
            "Shizuku service is running (v$version). Grant permission to read live ART, standby bucket, and memory metrics."
        }

        _status.value = ShizukuStatus(
            isInstalled = true,
            isBinderAlive = true,
            isPermissionGranted = granted,
            apiVersion = version,
            uid = uid,
            statusMessage = message
        )
    }

    fun requestPermission(): Boolean {
        return try {
            if (!Shizuku.pingBinder()) {
                refresh()
                false
            } else if (Shizuku.isPreV11()) {
                false
            } else if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                refresh()
                true
            } else {
                Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
                true
            }
        } catch (e: Exception) {
            Log.e(TAG, "Shizuku permission request failed", e)
            false
        }
    }

    /**
     * Executes a strictly allowlisted read-only command via the Shizuku binder process bridge.
     */
    suspend fun runReadOnlyCommand(
        args: List<String>,
        timeoutMs: Long = SHIZUKU_COMMAND_TIMEOUT_MS
    ): Result<String> = withContext(Dispatchers.IO) {
        refresh()
        val current = _status.value
        if (!current.isBinderAlive) {
            return@withContext Result.failure(IllegalStateException("Shizuku service is not running."))
        }
        if (!current.isPermissionGranted) {
            return@withContext Result.failure(SecurityException("Grant Shizuku permission first to run live diagnostics."))
        }
        if (!ShizukuDiagnosticParsers.isAllowedReadOnlyCommand(args)) {
            return@withContext Result.failure(
                SecurityException("Blocked command: only read-only diagnostic commands are permitted.")
            )
        }

        try {
            val output = withTimeoutOrNull(timeoutMs) {
                val method = Shizuku::class.java.getDeclaredMethod(
                    "newProcess",
                    Array<String>::class.java,
                    Array<String>::class.java,
                    String::class.java
                )
                method.isAccessible = true
                val process = method.invoke(null, args.toTypedArray(), null, null) as? Process
                    ?: throw IllegalStateException("Shizuku did not return a valid process.")

                try {
                    val outBuilder = StringBuilder()
                    BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                        var line: String?
                        while (reader.readLine().also { line = it } != null) {
                            if (outBuilder.length >= SHIZUKU_MAX_OUTPUT_CHARS) {
                                outBuilder.append("\n… [output truncated]")
                                break
                            }
                            outBuilder.append(line).append('\n')
                        }
                    }
                    process.waitFor()
                    outBuilder.toString().trimEnd()
                } finally {
                    process.destroy()
                }
            } ?: return@withContext Result.failure(
                IllegalStateException("Shizuku command timed out after ${timeoutMs / 1000}s.")
            )
            Result.success(output.ifBlank { "(no output)" })
        } catch (e: Exception) {
            Log.w(TAG, "Shizuku read-only execution error for ${args.joinToString(" ")}", e)
            Result.failure(e)
        }
    }

    /**
     * Collects live read-only runtime diagnostics (ART filter, standby bucket, PSS memory)
     * for a specific package via Shizuku.
     */
    suspend fun inspectAppLive(packageName: String): Result<LiveAppDiagnostics> {
        val safePkg = packageName.trim()
        if (!ShizukuDiagnosticParsers.isValidPackageName(safePkg)) {
            return Result.failure(IllegalArgumentException("Invalid package name format."))
        }

        val dexResult = runReadOnlyCommand(listOf("dumpsys", "package", safePkg))
        if (dexResult.isFailure) {
            return Result.failure(dexResult.exceptionOrNull() ?: IllegalStateException("Shizuku query failed."))
        }
        val dexOutput = dexResult.getOrDefault("")
        val (filter, reason) = ShizukuDiagnosticParsers.parseDexoptFilter(dexOutput, safePkg)

        val bucketOutput = runReadOnlyCommand(listOf("am", "get-standby-bucket", safePkg)).getOrDefault("")
        val standbyBucket = if (bucketOutput.isNotBlank()) {
            ShizukuDiagnosticParsers.parseStandbyBucket(bucketOutput)
        } else {
            "Unavailable"
        }

        val memOutput = runReadOnlyCommand(listOf("dumpsys", "meminfo", safePkg)).getOrDefault("")
        val pssMemoryMb = if (memOutput.isNotBlank()) {
            ShizukuDiagnosticParsers.parsePssMemoryMb(memOutput)
        } else {
            "Unavailable"
        }

        val summary = buildString {
            appendLine("Live Shizuku Diagnostics — $safePkg")
            appendLine("--------------------------------------------")
            appendLine("ART Compiler Filter : $filter")
            appendLine("Compile Reason      : $reason")
            appendLine("Standby Bucket      : $standbyBucket")
            appendLine("Memory (TOTAL PSS)  : $pssMemoryMb")
            appendLine("Privilege Source    : ${_status.value.privilegeMode}")
        }.trimEnd()

        return Result.success(
            LiveAppDiagnostics(
                packageName = safePkg,
                compilerFilter = filter,
                compilationReason = reason,
                standbyBucket = standbyBucket,
                pssMemoryMb = pssMemoryMb,
                rawSummary = summary,
                source = _status.value.privilegeMode
            )
        )
    }

    fun openShizukuApp() {
        val launch = context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(launch) }
        } else {
            openShizukuGuide()
        }
    }

    fun openShizukuGuide() {
        val intent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://shizuku.rikka.app/guide/setup/")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }
}
