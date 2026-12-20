package com.example.data

import com.example.model.DeviceProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedReader
import java.io.InputStreamReader

data class TerminalEntry(
    val id: String,
    val command: String,
    val output: String,
    val mode: String, // LOCAL_SHELL | SHIZUKU_READY | ADB_SCRIPT
    val exitCode: Int,
    val timestampMillis: Long = System.currentTimeMillis()
)

private val SAFE_BINARIES = setOf(
    "getprop", "uname", "df", "id", "env", "printenv", "date", "whoami",
    "pwd", "ls", "cat", "echo", "uptime", "free", "vmstat"
)

private const val MAX_OUTPUT_CHARS = 15000
private const val COMMAND_TIMEOUT_MS = 8000L

/**
 * Executes safe, non-destructive diagnostic commands in the app sandbox, runs optional
 * read-only Shizuku live checks, and generates copyable ADB / Shizuku ART tuning scripts.
 */
object DiagnosticTerminal {

    val quickCommands = listOf(
        "help",
        "shizuku",
        "device",
        "live-check com.android.settings",
        "uname -a",
        "getprop ro.product.cpu.abilist",
        "getprop ro.build.version.security_patch",
        "df -h",
        "cat /proc/meminfo",
        "id"
    )

    fun sanitizePackageName(raw: String): String =
        raw.trim().replace(Regex("[^a-zA-Z0-9_\\.]"), "")
            .ifBlank { "com.example.yourapp" }

    fun buildAdbScript(rawPackageName: String, deviceProfile: DeviceProfile): String {
        val safePkg = sanitizePackageName(rawPackageName)
        return buildString {
            appendLine("#!/system/bin/sh")
            appendLine("# Safe Non-Root Optimization Script for $safePkg")
            appendLine("# Device: ${deviceProfile.displayName} (Android ${deviceProfile.androidVersion}, API ${deviceProfile.sdkInt})")
            appendLine("# ABI: ${deviceProfile.primaryAbi}")
            appendLine()
            appendLine("# 1) Pre-compile hot code paths (ART speed-profile):")
            appendLine("adb shell cmd package compile -m speed-profile -f $safePkg")
            appendLine()
            appendLine("# 2) Inspect current compilation filter & DEX status:")
            appendLine("adb shell dumpsys package dexopt | grep -A 5 $safePkg")
            appendLine()
            appendLine("# 3) Check standby bucket & battery profile:")
            appendLine("adb shell am get-standby-bucket $safePkg")
            appendLine()
            appendLine("# 4) Check recent memory usage (PSS):")
            appendLine("adb shell dumpsys meminfo $safePkg")
            appendLine()
            appendLine("# Copy & run from a paired ADB host or Shizuku-compatible shell.")
        }.trimEnd()
    }

    suspend fun execute(
        rawCommand: String,
        deviceProfile: DeviceProfile,
        shizukuStatus: ShizukuStatus,
        liveAppInspector: (suspend (String) -> Result<LiveAppDiagnostics>)? = null
    ): TerminalEntry = withContext(Dispatchers.IO) {
        val cmd = rawCommand.trim()
        val id = "${System.currentTimeMillis()}_${cmd.hashCode()}"

        if (cmd.equals("help", ignoreCase = true)) {
            val text = buildString {
                appendLine("PatchGuard Diagnostic Terminal (Safe Sandbox)")
                appendLine("-----------------------------------------------")
                appendLine("Built-in commands:")
                appendLine("  help               Show this command guide")
                appendLine("  shizuku            Inspect live Shizuku binder status & UID")
                appendLine("  device             Dump collected hardware/OS telemetry")
                appendLine("  live-check <pkg>   Query ART filter, standby bucket & PSS via Shizuku")
                appendLine("  adb-script <pkg>   Generate safe ADB/Shizuku ART tuning commands")
                appendLine("  clear              Clear session transcript")
                appendLine()
                appendLine("Safe read-only shell commands:")
                appendLine("  ${SAFE_BINARIES.sorted().joinToString(", ")}")
                appendLine()
                appendLine("Note: Destructive, root-exploit, or APK-tampering commands are blocked.")
            }.trimEnd()
            return@withContext TerminalEntry(id, cmd, text, "LOCAL_SHELL", 0)
        }

        if (cmd.equals("shizuku", ignoreCase = true)) {
            val text = buildString {
                appendLine("Shizuku Installed   : ${shizukuStatus.isInstalled}")
                appendLine("Binder Alive        : ${shizukuStatus.isBinderAlive}")
                appendLine("Permission Granted  : ${shizukuStatus.isPermissionGranted}")
                appendLine("API Version         : ${if (shizukuStatus.apiVersion >= 0) shizukuStatus.apiVersion else "N/A"}")
                appendLine("Privilege Mode      : ${shizukuStatus.privilegeMode}")
                appendLine("Live Diagnostics    : ${if (shizukuStatus.canRunDiagnostics) "READY" else "STANDBY"}")
                appendLine("Status              : ${shizukuStatus.statusMessage}")
            }.trimEnd()
            return@withContext TerminalEntry(
                id = id,
                command = cmd,
                output = text,
                mode = if (shizukuStatus.isBinderAlive) "SHIZUKU_READY" else "LOCAL_SHELL",
                exitCode = if (shizukuStatus.isBinderAlive) 0 else 1
            )
        }

        if (cmd.equals("device", ignoreCase = true)) {
            return@withContext TerminalEntry(
                id = id,
                command = cmd,
                output = deviceProfile.toPromptSummary().trimEnd(),
                mode = "LOCAL_SHELL",
                exitCode = 0
            )
        }

        if (cmd.startsWith("live-check", ignoreCase = true)) {
            val rawPkg = cmd.substringAfter("live-check", "").trim()
            if (rawPkg.isBlank()) {
                return@withContext TerminalEntry(
                    id = id,
                    command = cmd,
                    output = "Usage: live-check <package.name>\nExample: live-check com.android.settings",
                    mode = if (shizukuStatus.canRunDiagnostics) "SHIZUKU_READY" else "LOCAL_SHELL",
                    exitCode = 2
                )
            }
            val safePkg = sanitizePackageName(rawPkg)
            if (!shizukuStatus.canRunDiagnostics || liveAppInspector == null) {
                val hint = buildString {
                    appendLine("Live Shizuku diagnostics unavailable (status: ${shizukuStatus.privilegeMode}).")
                    appendLine("Start Shizuku via Wireless Debugging/ADB and tap 'Grant Permission' above.")
                    appendLine("Tip: Run 'adb-script $safePkg' to generate copyable host ADB commands.")
                }.trimEnd()
                return@withContext TerminalEntry(id, cmd, hint, "LOCAL_SHELL", 1)
            }

            val result = liveAppInspector(safePkg)
            return@withContext result.fold(
                onSuccess = { diag ->
                    TerminalEntry(id, cmd, diag.rawSummary, "SHIZUKU_READY", 0)
                },
                onFailure = { err ->
                    TerminalEntry(
                        id = id,
                        command = cmd,
                        output = "Live check failed for $safePkg: ${err.localizedMessage ?: err.javaClass.simpleName}",
                        mode = "SHIZUKU_READY",
                        exitCode = 1
                    )
                }
            )
        }

        if (cmd.startsWith("adb-script", ignoreCase = true)) {
            val rawPkg = cmd.substringAfter("adb-script", "").trim()
            val script = buildAdbScript(rawPkg, deviceProfile)
            return@withContext TerminalEntry(
                id = id,
                command = cmd,
                output = script,
                mode = if (shizukuStatus.isBinderAlive) "SHIZUKU_READY" else "ADB_SCRIPT",
                exitCode = 0
            )
        }

        // Tokenize command safely without passing through /system/bin/sh -c
        val tokens = cmd.split(Regex("\\s+")).filter { it.isNotBlank() }
        val binary = tokens.firstOrNull().orEmpty()
        if (binary !in SAFE_BINARIES) {
            val blockedMsg = buildString {
                appendLine("Blocked or unsupported command: '$binary'")
                appendLine("For safety, only read-only diagnostic commands are executed in-app:")
                appendLine("  ${SAFE_BINARIES.sorted().joinToString(", ")}")
                appendLine("Built-ins: help, shizuku, device, live-check <pkg>, adb-script <pkg>, clear")
            }.trimEnd()
            return@withContext TerminalEntry(id, cmd, blockedMsg, "LOCAL_SHELL", 126)
        }

        // Guard cat against arbitrary private file reads
        if (binary == "cat" && tokens.drop(1).any {
                !it.startsWith("/proc/meminfo") &&
                    !it.startsWith("/proc/cpuinfo") &&
                    !it.startsWith("/proc/version") &&
                    !it.startsWith("/proc/uptime")
            }
        ) {
            return@withContext TerminalEntry(
                id,
                cmd,
                "Allowed 'cat' paths: /proc/meminfo, /proc/cpuinfo, /proc/version, /proc/uptime",
                "LOCAL_SHELL",
                1
            )
        }

        val result = withTimeoutOrNull(COMMAND_TIMEOUT_MS) {
            var process: Process? = null
            try {
                process = ProcessBuilder(tokens)
                    .redirectErrorStream(true)
                    .start()
                val outBuilder = StringBuilder()
                BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        if (outBuilder.length >= MAX_OUTPUT_CHARS) {
                            outBuilder.append("\n… [output truncated]")
                            break
                        }
                        outBuilder.append(line).append('\n')
                    }
                }
                val code = process.waitFor()
                val output = outBuilder.toString().trimEnd().ifBlank { "(no output)" }
                TerminalEntry(id, cmd, output, "LOCAL_SHELL", code)
            } catch (e: Exception) {
                TerminalEntry(
                    id,
                    cmd,
                    "Error executing '$binary': ${e.localizedMessage ?: e.javaClass.simpleName}",
                    "LOCAL_SHELL",
                    127
                )
            } finally {
                process?.destroy()
            }
        }

        result ?: TerminalEntry(
            id,
            cmd,
            "Command timed out after ${COMMAND_TIMEOUT_MS / 1000}s.",
            "LOCAL_SHELL",
            124
        )
    }
}
