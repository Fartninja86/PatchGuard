package com.example

import com.example.data.DiagnosticTerminal
import com.example.data.LiveAppDiagnostics
import com.example.data.ShizukuStatus
import com.example.model.DeviceProfile
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticTerminalTest {

    private val device = DeviceProfile(
        manufacturer = "Google",
        model = "Pixel 9",
        androidVersion = "15",
        sdkInt = 35,
        primaryAbi = "arm64-v8a",
        supportedAbis = listOf("arm64-v8a"),
        totalRamMb = 12288L,
        availableRamMb = 6144L,
        totalStorageGb = 128f,
        freeStorageGb = 64f,
        refreshRateHz = 120,
        densityDpi = 420,
        securityPatch = "2026-12-01"
    )

    private val standbyShizuku = ShizukuStatus(
        isInstalled = false,
        isBinderAlive = false,
        isPermissionGranted = false
    )

    private val readyShizuku = ShizukuStatus(
        isInstalled = true,
        isBinderAlive = true,
        isPermissionGranted = true,
        apiVersion = 13,
        uid = 2000,
        statusMessage = "Connected"
    )

    @Test
    fun `blocks destructive and unsupported binaries`() = runTest {
        val blocked = listOf("rm -rf /", "su -c id", "pm uninstall com.foo", "sh -c echo hi")
        for (cmd in blocked) {
            val entry = DiagnosticTerminal.execute(cmd, device, standbyShizuku)
            assertEquals("Expected exit 126 for $cmd", 126, entry.exitCode)
            assertTrue(entry.output.contains("Blocked or unsupported command"))
        }
    }

    @Test
    fun `guards cat command to safe proc paths`() = runTest {
        val entry = DiagnosticTerminal.execute("cat /data/data/secret.xml", device, standbyShizuku)
        assertEquals(1, entry.exitCode)
        assertTrue(entry.output.contains("Allowed 'cat' paths"))
    }

    @Test
    fun `generates sanitized shizuku native script without adb shell prefix`() = runTest {
        val entry = DiagnosticTerminal.execute("shizuku-script com.foo;rm -rf /", device, standbyShizuku)
        assertEquals(0, entry.exitCode)
        assertEquals("ADB_SCRIPT", entry.mode)
        assertFalse(entry.output.contains(";"))
        assertFalse(entry.output.contains("\nadb shell "))
        assertTrue(entry.output.contains("cmd package compile -m speed-profile -f"))
        assertTrue(entry.output.contains("am get-standby-bucket"))
        assertTrue(entry.output.contains("dumpsys meminfo"))
        assertTrue(entry.output.contains("pm path"))
    }

    @Test
    fun `auto strips redundant adb shell prefix and routes dumpsys via shizuku`() = runTest {
        var capturedArgs: List<String>? = null
        val entry = DiagnosticTerminal.execute(
            rawCommand = "adb shell dumpsys battery",
            deviceProfile = device,
            shizukuStatus = readyShizuku,
            shizukuRunner = { args ->
                capturedArgs = args
                Result.success("level: 85\ntemperature: 310")
            }
        )
        assertEquals(0, entry.exitCode)
        assertEquals("SHIZUKU_READY", entry.mode)
        assertEquals(listOf("dumpsys", "battery"), capturedArgs)
        assertTrue(entry.output.contains("Removed redundant 'adb shell' prefix"))
        assertTrue(entry.output.contains("level: 85"))
    }

    @Test
    fun `shizuku-cmds displays native command reference and standby dumpsys explains requirement`() = runTest {
        val cmdsEntry = DiagnosticTerminal.execute("shizuku-cmds", device, readyShizuku)
        assertEquals(0, cmdsEntry.exitCode)
        assertTrue(cmdsEntry.output.contains("dumpsys thermalservice"))
        assertTrue(cmdsEntry.output.contains("cmd package compile -m speed-profile -f"))

        val standbyDumpsys = DiagnosticTerminal.execute("dumpsys battery", device, standbyShizuku)
        assertEquals(1, standbyDumpsys.exitCode)
        assertTrue(standbyDumpsys.output.contains("requires an active Shizuku connection"))
    }

    @Test
    fun `help shizuku and device builtins succeed`() = runTest {
        assertEquals(0, DiagnosticTerminal.execute("help", device, standbyShizuku).exitCode)
        assertEquals(0, DiagnosticTerminal.execute("device", device, standbyShizuku).exitCode)
        assertEquals(1, DiagnosticTerminal.execute("shizuku", device, standbyShizuku).exitCode)
        val readyEntry = DiagnosticTerminal.execute("shizuku", device, readyShizuku)
        assertEquals(0, readyEntry.exitCode)
        assertEquals("SHIZUKU_READY", readyEntry.mode)
        assertTrue(readyEntry.output.contains("READY"))
    }

    @Test
    fun `live-check returns hint when standby and calls inspector when ready`() = runTest {
        val standbyEntry = DiagnosticTerminal.execute("live-check com.android.settings", device, standbyShizuku)
        assertEquals(1, standbyEntry.exitCode)
        assertTrue(standbyEntry.output.contains("unavailable"))

        val fakeDiag = LiveAppDiagnostics(
            packageName = "com.android.settings",
            compilerFilter = "speed-profile",
            compilationReason = "bg-dexopt",
            standbyBucket = "EXEMPTED (5)",
            pssMemoryMb = "84.5 MB",
            rawSummary = "ART Compiler Filter : speed-profile",
            source = "ADB Shell (UID 2000)"
        )
        val liveEntry = DiagnosticTerminal.execute(
            rawCommand = "live-check com.android.settings",
            deviceProfile = device,
            shizukuStatus = readyShizuku,
            liveAppInspector = { Result.success(fakeDiag) }
        )
        assertEquals(0, liveEntry.exitCode)
        assertEquals("SHIZUKU_READY", liveEntry.mode)
        assertTrue(liveEntry.output.contains("speed-profile"))
    }
}
