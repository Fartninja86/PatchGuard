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
 * Executes safe, non-destructive diagnostic commands in the app sandbox and
 * generates copyable ADB / Shizuku ART optimization scripts tailored to the device.
 */
object DiagnosticTerminal {

    val quickCommands = listOf(
        "help",
        "shizuku",
        "device",
        "uname -a",
        "getprop ro.product.cpu.abilist",
        "getprop ro.build.version.security_patch",
        "df -h",
        "cat /proc/meminfo",
        "id"
    )

    suspend fun execute(
        rawCommand: String,
        deviceProfile: DeviceProfile,
        shizukuStatus: ShizukuStatus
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

        if (cmd.startsWith("adb-script", ignoreCase = true)) {
            val pkg = cmd.substringAfter("adb-script", "").trim()
                .ifBlank { "com.example.yourapp" }
            val safePkg = pkg.replace(Regex("[^a-zA-Z0-9_\\.]"), "")
            val script = buildString {
                appendLine("# Safe Non-Root Optimization Script for $safePkg")
                appendLine("# Device: ${deviceProfile.displayName} (Android ${deviceProfile.androidVersion}, API ${deviceProfile.sdkInt})")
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
                appendLine("Tip: Run 'adb-script <package.name>' to generate copyable Shizuku/ADB tuning commands.")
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
