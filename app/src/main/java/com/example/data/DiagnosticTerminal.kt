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
    val mode: String, // LOCAL_SHELL | SHIZUKU_READY | SHIZUKU_SCRIPT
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
 * Shizuku-first diagnostic terminal:
 * - Routes read-only privileged commands (dumpsys, am get-standby-bucket, pm path/dump)
 *   directly through the live Shizuku binder without needing a PC or 'adb shell' prefix.
 * - Automatically strips redundant 'adb shell' prefixes when pasted.
 * - Generates pure Shizuku / rish shell scripts (no 'adb shell' boilerplate).
 */
object DiagnosticTerminal {

    val quickCommands = listOf(
        "help",
        "shizuku",
        "shizuku-cmds",
        "live-check com.android.settings",
        "shizuku-script com.android.settings",
        "dumpsys package dexopt",
        "dumpsys meminfo com.android.settings",
        "am get-standby-bucket com.android.settings",
        "pm path com.android.settings",
        "dumpsys battery",
        "getprop ro.product.cpu.abilist",
        "id"
    )

    fun sanitizePackageName(raw: String): String =
        raw.trim().replace(Regex("[^a-zA-Z0-9_\\.]"), "")
            .ifBlank { "com.example.yourapp" }

    /**
     * Strips a redundant leading "adb shell " prefix so pasted commands run natively via Shizuku.
     * Returns Pair(normalizedCommand, wasStripped).
     */
    fun stripAdbShellPrefix(rawCommand: String): Pair<String, Boolean> {
        val trimmed = rawCommand.trim()
        val match = Regex("""^adb\s+shell\s+(.+)$""", RegexOption.IGNORE_CASE).find(trimmed)
        return if (match != null) {
            match.groupValues[1].trim() to true
        } else {
            trimmed to false
        }
    }

    /**
     * Generates a Shizuku / rish native shell script (no 'adb shell' prefixes).
     */
    fun buildShizukuScript(rawPackageName: String, deviceProfile: DeviceProfile): String {
        val safePkg = sanitizePackageName(rawPackageName)
        return buildString {
            appendLine("#!/system/bin/sh")
            appendLine("# Shizuku / rish Native Tuning Script for $safePkg")
            appendLine("# Device: ${deviceProfile.displayName} (Android ${deviceProfile.androidVersion}, API ${deviceProfile.sdkInt})")
            appendLine("# ABI: ${deviceProfile.primaryAbi}")
            appendLine("# Run directly in Shizuku's shell (rish / Termux) — no 'adb shell' needed.")
            appendLine()
            appendLine("# 1) Pre-compile hot code paths (ART speed-profile):")
            appendLine("cmd package compile -m speed-profile -f $safePkg")
            appendLine()
            appendLine("# 2) Check current compilation filter & DEX status (runs in-app):")
            appendLine("dumpsys package $safePkg")
            appendLine()
            appendLine("# 3) Check standby bucket & battery profile (runs in-app):")
            appendLine("am get-standby-bucket $safePkg")
            appendLine()
            appendLine("# 4) Check live memory usage / PSS (runs in-app):")
            appendLine("dumpsys meminfo $safePkg")
            appendLine()
            appendLine("# 5) Inspect frame timing / UI jank (runs in-app):")
            appendLine("dumpsys gfxinfo $safePkg")
            appendLine()
            appendLine("# 6) Verify installed APK paths (runs in-app):")
            appendLine("pm path $safePkg")
        }.trimEnd()
    }

    // Backward-compatible wrapper kept for existing callers/tests.
    fun buildAdbScript(rawPackageName: String, deviceProfile: DeviceProfile): String =
        buildShizukuScript(rawPackageName, deviceProfile)

    private fun buildShizukuCommandsReference(): String = buildString {
        appendLine("Shizuku-Native Terminal Commands (No 'adb shell' needed)")
        appendLine("--------------------------------------------------------")
        appendLine("Run directly inside PatchGuard when Shizuku is Connected:")
        appendLine("  live-check <pkg>            All-in-one ART, bucket & PSS check")
        appendLine("  dumpsys package <pkg>       Full package + ART dexopt status")
        appendLine("  dumpsys package dexopt      Device-wide ART compilation summary")
        appendLine("  am get-standby-bucket <pkg> Battery standby bucket (5-50)")
        appendLine("  dumpsys meminfo <pkg>       Live RAM / TOTAL PSS footprint")
        appendLine("  dumpsys gfxinfo <pkg>       Frame timing & UI render stats")
        appendLine("  dumpsys battery             Live charging, temp & level")
        appendLine("  dumpsys thermalservice      Thermal throttling state")
        appendLine("  dumpsys deviceidle          Doze / idle state")
        appendLine("  pm path <pkg>               Installed base & split APK paths")
        appendLine("  pm dump <pkg>               Detailed package dump")
        appendLine()
        appendLine("Copyable rish / Termux Shizuku commands (write actions):")
        appendLine("  shizuku-script <pkg>        Generate full copyable .sh script")
        appendLine("  cmd package compile -m speed-profile -f <pkg>")
        appendLine("  cmd package compile -m speed -f <pkg>")
        appendLine("  cmd package bg-dexopt-job")
        appendLine()
        appendLine("Tip: Pasting 'adb shell <cmd>' auto-strips 'adb shell' and runs via Shizuku.")
    }.trimEnd()

    suspend fun execute(
        rawCommand: String,
        deviceProfile: DeviceProfile,
        shizukuStatus: ShizukuStatus,
        liveAppInspector: (suspend (String) -> Result<LiveAppDiagnostics>)? = null,
        shizukuRunner: (suspend (List<String>) -> Result<String>)? = null
    ): TerminalEntry = withContext(Dispatchers.IO) {
        val (cmd, strippedAdb) = stripAdbShellPrefix(rawCommand)
        val prefixNote = if (strippedAdb) {
            "[note] Removed redundant 'adb shell' prefix — using Shizuku-native syntax.\n\n"
        } else {
            ""
        }
        val id = "${System.currentTimeMillis()}_${cmd.hashCode()}"

        if (cmd.equals("help", ignoreCase = true)) {
            val text = buildString {
                appendLine("PatchGuard Shizuku Terminal")
                appendLine("---------------------------")
                appendLine("Built-in commands:")
                appendLine("  help                 Show this command guide")
                appendLine("  shizuku              Inspect live Shizuku binder status & UID")
                appendLine("  shizuku-cmds         Exact Shizuku & rish command reference")
                appendLine("  live-check <pkg>     Query ART filter, standby bucket & PSS")
                appendLine("  shizuku-script <pkg> Generate Shizuku/rish tuning script (.sh)")
                appendLine("  device               Dump collected hardware/OS telemetry")
                appendLine("  clear                Clear session transcript")
                appendLine()
                appendLine("Live Shizuku read-only commands (auto-routed via UID 2000/0):")
                appendLine("  dumpsys (package, meminfo, gfxinfo, battery, thermalservice, deviceidle, activity, batterystats, usagestats)")
                appendLine("  am (get-standby-bucket, get-current-user)")
                appendLine("  pm (path, dump)")
                appendLine()
                appendLine("Local read-only commands:")
                appendLine("  ${SAFE_BINARIES.sorted().joinToString(", ")}")
            }.trimEnd()
            return@withContext TerminalEntry(id, rawCommand.trim(), text, "LOCAL_SHELL", 0)
        }

        if (cmd.equals("shizuku-cmds", ignoreCase = true) || cmd.equals("rish", ignoreCase = true)) {
            return@withContext TerminalEntry(
                id = id,
                command = rawCommand.trim(),
                output = buildShizukuCommandsReference(),
                mode = if (shizukuStatus.canRunDiagnostics) "SHIZUKU_READY" else "SHIZUKU_SCRIPT",
                exitCode = 0
            )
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
                if (shizukuStatus.canRunDiagnostics) {
                    appendLine()
                    appendLine("Try: shizuku-cmds   or   dumpsys battery   or   live-check com.android.settings")
                }
            }.trimEnd()
            return@withContext TerminalEntry(
                id = id,
                command = rawCommand.trim(),
                output = text,
                mode = if (shizukuStatus.isBinderAlive) "SHIZUKU_READY" else "LOCAL_SHELL",
                exitCode = if (shizukuStatus.isBinderAlive) 0 else 1
            )
        }

        if (cmd.equals("device", ignoreCase = true)) {
            return@withContext TerminalEntry(
                id = id,
                command = rawCommand.trim(),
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
                    command = rawCommand.trim(),
                    output = "Usage: live-check <package.name>\nExample: live-check com.android.settings",
                    mode = if (shizukuStatus.canRunDiagnostics) "SHIZUKU_READY" else "LOCAL_SHELL",
                    exitCode = 2
                )
            }
            val safePkg = sanitizePackageName(rawPkg)
            if (!shizukuStatus.canRunDiagnostics || liveAppInspector == null) {
                val hint = buildString {
                    appendLine("Live Shizuku diagnostics unavailable (status: ${shizukuStatus.privilegeMode}).")
                    appendLine("Start Shizuku via Wireless Debugging and tap 'Grant Permission' above.")
                    appendLine("Tip: Run 'shizuku-script $safePkg' for ready-to-paste rish/Shizuku commands.")
                }.trimEnd()
                return@withContext TerminalEntry(id, rawCommand.trim(), prefixNote + hint, "LOCAL_SHELL", 1)
            }

            val result = liveAppInspector(safePkg)
            return@withContext result.fold(
                onSuccess = { diag ->
                    TerminalEntry(id, rawCommand.trim(), prefixNote + diag.rawSummary, "SHIZUKU_READY", 0)
                },
                onFailure = { err ->
                    TerminalEntry(
                        id = id,
                        command = rawCommand.trim(),
                        output = prefixNote + "Live check failed for $safePkg: ${err.localizedMessage ?: err.javaClass.simpleName}",
                        mode = "SHIZUKU_READY",
                        exitCode = 1
                    )
                }
            )
        }

        if (cmd.startsWith("shizuku-script", ignoreCase = true) ||
            cmd.startsWith("adb-script", ignoreCase = true)
        ) {
            val rawPkg = if (cmd.startsWith("shizuku-script", ignoreCase = true)) {
                cmd.substringAfter("shizuku-script", "").trim()
            } else {
                cmd.substringAfter("adb-script", "").trim()
            }
            val script = buildShizukuScript(rawPkg, deviceProfile)
            return@withContext TerminalEntry(
                id = id,
                command = rawCommand.trim(),
                output = prefixNote + script,
                mode = if (shizukuStatus.isBinderAlive) "SHIZUKU_READY" else "ADB_SCRIPT",
                exitCode = 0
            )
        }

        // Tokenize command safely without passing through /system/bin/sh -c
        val tokens = cmd.split(Regex("\\s+")).filter { it.isNotBlank() }
        val binary = tokens.firstOrNull().orEmpty()

        // Route Shizuku-native read-only commands directly through the live Shizuku binder
        if (ShizukuDiagnosticParsers.isAllowedReadOnlyCommand(tokens)) {
            val requiresShizuku = binary in setOf("dumpsys", "am", "pm")
            if (requiresShizuku) {
                if (!shizukuStatus.canRunDiagnostics || shizukuRunner == null) {
                    val hint = buildString {
                        appendLine("'$binary' requires an active Shizuku connection (current: ${shizukuStatus.privilegeMode}).")
                        appendLine("Start Shizuku and tap 'Grant Permission' above — no PC or 'adb shell' needed.")
                        appendLine("Tip: Run 'shizuku-cmds' to see all supported commands.")
                    }.trimEnd()
                    return@withContext TerminalEntry(
                        id = id,
                        command = rawCommand.trim(),
                        output = prefixNote + hint,
                        mode = "LOCAL_SHELL",
                        exitCode = 1
                    )
                }
                val result = shizukuRunner(tokens)
                return@withContext result.fold(
                    onSuccess = { out ->
                        TerminalEntry(
                            id = id,
                            command = rawCommand.trim(),
                            output = prefixNote + out,
                            mode = "SHIZUKU_READY",
                            exitCode = 0
                        )
                    },
                    onFailure = { err ->
                        TerminalEntry(
                            id = id,
                            command = rawCommand.trim(),
                            output = prefixNote + "Shizuku error: ${err.localizedMessage ?: err.javaClass.simpleName}",
                            mode = "SHIZUKU_READY",
                            exitCode = 1
                        )
                    }
                )
            } else if (shizukuStatus.canRunDiagnostics && shizukuRunner != null) {
                val shizukuResult = shizukuRunner(tokens)
                if (shizukuResult.isSuccess) {
                    return@withContext TerminalEntry(
                        id = id,
                        command = rawCommand.trim(),
                        output = prefixNote + shizukuResult.getOrDefault(""),
                        mode = "SHIZUKU_READY",
                        exitCode = 0
                    )
                }
            }
        }

        if (binary !in SAFE_BINARIES) {
            val blockedMsg = buildString {
                appendLine("Blocked or unsupported command: '$binary'")
                appendLine("Run 'shizuku-cmds' to view supported Shizuku-native read-only commands.")
                appendLine("Write commands like 'cmd package compile' can be copied via 'shizuku-script <pkg>' for rish/Termux.")
                appendLine("Local read-only commands: ${SAFE_BINARIES.sorted().joinToString(", ")}")
            }.trimEnd()
            return@withContext TerminalEntry(id, rawCommand.trim(), prefixNote + blockedMsg, "LOCAL_SHELL", 126)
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
                rawCommand.trim(),
                prefixNote + "Allowed 'cat' paths: /proc/meminfo, /proc/cpuinfo, /proc/version, /proc/uptime",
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
                TerminalEntry(id, rawCommand.trim(), prefixNote + output, "LOCAL_SHELL", code)
            } catch (e: Exception) {
                TerminalEntry(
                    id,
                    rawCommand.trim(),
                    prefixNote + "Error executing '$binary': ${e.localizedMessage ?: e.javaClass.simpleName}",
                    "LOCAL_SHELL",
                    127
                )
            } finally {
                process?.destroy()
            }
        }

        result ?: TerminalEntry(
            id,
            rawCommand.trim(),
            prefixNote + "Command timed out after ${COMMAND_TIMEOUT_MS / 1000}s.",
            "LOCAL_SHELL",
            124
        )
    }
}
