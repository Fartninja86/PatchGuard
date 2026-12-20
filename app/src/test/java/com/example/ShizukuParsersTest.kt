package com.example

import com.example.data.ShizukuDiagnosticParsers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShizukuParsersTest {

    @Test
    fun `validates package names strictly`() {
        assertTrue(ShizukuDiagnosticParsers.isValidPackageName("com.example.patchguard"))
        assertTrue(ShizukuDiagnosticParsers.isValidPackageName("com.android.settings"))
        assertFalse(ShizukuDiagnosticParsers.isValidPackageName("com.foo;rm -rf /"))
        assertFalse(ShizukuDiagnosticParsers.isValidPackageName("ab"))
        assertFalse(ShizukuDiagnosticParsers.isValidPackageName(""))
    }

    @Test
    fun `allows only read-only shizuku subcommands`() {
        assertTrue(ShizukuDiagnosticParsers.isAllowedReadOnlyCommand(listOf("dumpsys", "package", "com.foo")))
        assertTrue(ShizukuDiagnosticParsers.isAllowedReadOnlyCommand(listOf("dumpsys", "meminfo", "com.foo")))
        assertTrue(ShizukuDiagnosticParsers.isAllowedReadOnlyCommand(listOf("dumpsys", "battery")))
        assertTrue(ShizukuDiagnosticParsers.isAllowedReadOnlyCommand(listOf("dumpsys", "thermalservice")))
        assertTrue(ShizukuDiagnosticParsers.isAllowedReadOnlyCommand(listOf("dumpsys", "deviceidle")))
        assertTrue(ShizukuDiagnosticParsers.isAllowedReadOnlyCommand(listOf("am", "get-standby-bucket", "com.foo")))
        assertTrue(ShizukuDiagnosticParsers.isAllowedReadOnlyCommand(listOf("pm", "path", "com.foo")))

        assertFalse(ShizukuDiagnosticParsers.isAllowedReadOnlyCommand(listOf("dumpsys", "package", "com.foo;id")))
        assertFalse(ShizukuDiagnosticParsers.isAllowedReadOnlyCommand(listOf("pm", "uninstall", "com.foo")))
        assertFalse(ShizukuDiagnosticParsers.isAllowedReadOnlyCommand(listOf("am", "force-stop", "com.foo")))
        assertFalse(ShizukuDiagnosticParsers.isAllowedReadOnlyCommand(listOf("dumpsys", "unknown_svc")))
        assertFalse(ShizukuDiagnosticParsers.isAllowedReadOnlyCommand(listOf("rm", "-rf", "/")))
    }

    @Test
    fun `parses dexopt filter and reason accurately`() {
        val sample = """
            Package [com.example.app] (12345):
              arm64: [status=speed-profile] [reason=bg-dexopt] [primary-abi]
            Package [com.other.app] (67890):
              arm64: [status=verify] [reason=install]
        """.trimIndent()
        val (filter, reason) = ShizukuDiagnosticParsers.parseDexoptFilter(sample, "com.example.app")
        assertEquals("speed-profile", filter)
        assertEquals("bg-dexopt", reason)
    }

    @Test
    fun `parses standby buckets`() {
        assertEquals("EXEMPTED (5)", ShizukuDiagnosticParsers.parseStandbyBucket("5"))
        assertEquals("ACTIVE (10)", ShizukuDiagnosticParsers.parseStandbyBucket("10\n"))
        assertEquals("WORKING_SET (20)", ShizukuDiagnosticParsers.parseStandbyBucket("20"))
        assertEquals("RARE (40)", ShizukuDiagnosticParsers.parseStandbyBucket("40"))
        assertEquals("RESTRICTED (45)", ShizukuDiagnosticParsers.parseStandbyBucket("45"))
    }

    @Test
    fun `parses total pss memory in megabytes`() {
        val sample = """
            App Summary
               TOTAL PSS:    102400            TOTAL RSS:   145000
        """.trimIndent()
        assertEquals("100.0 MB", ShizukuDiagnosticParsers.parsePssMemoryMb(sample))
        assertEquals("Not running", ShizukuDiagnosticParsers.parsePssMemoryMb("No process found"))
    }
}
