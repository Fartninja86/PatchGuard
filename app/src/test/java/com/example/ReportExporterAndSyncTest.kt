package com.example

import com.example.data.ReportExporter
import com.example.model.AiAuditReport
import com.example.model.AuditSnapshot
import com.example.model.DeviceProfile
import com.example.model.LocalProfileRecord
import com.example.model.OptimizationAction
import com.example.model.ProfileSyncStatus
import com.example.ui.computeProfileItems
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportExporterAndSyncTest {

    private val device = DeviceProfile(
        manufacturer = "Samsung",
        model = "S25",
        androidVersion = "15",
        sdkInt = 35,
        primaryAbi = "arm64-v8a",
        supportedAbis = listOf("arm64-v8a"),
        totalRamMb = 12288L,
        availableRamMb = 5000L,
        totalStorageGb = 256f,
        freeStorageGb = 120f,
        refreshRateHz = 120,
        densityDpi = 450,
        securityPatch = "2026-12-01"
    )

    private val sampleReport = AiAuditReport(
        packageName = "com.example.demo",
        appName = "Demo App!",
        overallScore = 88,
        safetyVerdict = "Safe — Tunable",
        stabilityEstimate = "High stability",
        performanceEstimate = "Moderate startup gain",
        executiveSummary = "Good overall safety profile.",
        deviceCompatibilityNote = "Fully arm64-v8a compatible.",
        riskFlags = listOf("Targets API 34"),
        actions = listOf(
            OptimizationAction(
                title = "Pre-compile hot paths",
                category = "ART",
                impact = "Medium",
                description = "Use speed-profile compilation.",
                isSafeAutomatic = true
            )
        ),
        configSpecJson = """{"mode":"speed-profile"}""",
        generatedAtMillis = 20_000L
    )

    @Test
    fun `formats json markdown with diff and shell script exports`() {
        val jsonReq = ReportExporter.formatJsonSpec(sampleReport.appName, sampleReport.configSpecJson)
        assertEquals("patchguard_demo_app_spec.json", jsonReq.fileName)
        assertEquals("application/json", jsonReq.mimeType)

        val previous = AuditSnapshot(
            id = 1L,
            report = sampleReport.copy(overallScore = 80, generatedAtMillis = 10_000L),
            versionName = "1.0",
            deviceSummary = "Samsung S25",
            createdAtMillis = 10_000L
        )
        val mdReq = ReportExporter.formatMarkdownReport(sampleReport, "1.2", device, previous)
        assertEquals("patchguard_demo_app_report.md", mdReq.fileName)
        assertEquals("text/markdown", mdReq.mimeType)
        assertTrue(mdReq.content.contains("+8 pts"))
        assertTrue(mdReq.content.contains("Pre-compile hot paths"))

        val shReq = ReportExporter.formatShellScript(sampleReport.appName, sampleReport.packageName, device, sampleReport)
        assertEquals("patchguard_demo_app_tuning.sh", shReq.fileName)
        assertEquals("text/x-shellscript", shReq.mimeType)
        assertTrue(shReq.content.startsWith("#!/system/bin/sh"))
        assertTrue(shReq.content.contains("AI Audit Context"))
    }

    @Test
    fun `computeProfileItems gates sync status accurately between local and signed-in modes`() {
        val local = listOf(
            LocalProfileRecord(sampleReport, "1.2", "Samsung S25"),
            LocalProfileRecord(
                sampleReport.copy(packageName = "com.example.localonly", appName = "Local Only", generatedAtMillis = 15_000L),
                "2.0",
                "Samsung S25"
            )
        )
        val cloud = listOf(
            sampleReport.copy(packageName = "com.example.demo", generatedAtMillis = 20_000L),
            sampleReport.copy(packageName = "com.example.cloudonly", appName = "Cloud Only", generatedAtMillis = 5_000L)
        )
        val counts = mapOf("com.example.demo" to 3)

        val signedOutItems = computeProfileItems(local, emptyList(), counts, isCloudSignedIn = false)
        assertEquals(2, signedOutItems.size)
        assertTrue(signedOutItems.all { it.syncStatus == ProfileSyncStatus.LOCAL_ONLY })

        val signedInItems = computeProfileItems(local, cloud, counts, isCloudSignedIn = true)
        assertEquals(3, signedInItems.size)
        val byPkg = signedInItems.associateBy { it.report.packageName }
        assertEquals(ProfileSyncStatus.SYNCED, byPkg["com.example.demo"]?.syncStatus)
        assertEquals(3, byPkg["com.example.demo"]?.historyCount)
        assertEquals(ProfileSyncStatus.LOCAL_ONLY, byPkg["com.example.localonly"]?.syncStatus)
        assertEquals(ProfileSyncStatus.SYNCED, byPkg["com.example.cloudonly"]?.syncStatus)
    }

    @Test
    fun `newer local report is marked LOCAL_ONLY until uploaded`() {
        val local = listOf(
            LocalProfileRecord(sampleReport.copy(generatedAtMillis = 50_000L), "1.3", "Samsung S25")
        )
        val cloud = listOf(
            sampleReport.copy(generatedAtMillis = 20_000L, overallScore = 72)
        )
        val items = computeProfileItems(local, cloud, emptyMap(), isCloudSignedIn = true)
        assertEquals(1, items.size)
        assertEquals(ProfileSyncStatus.LOCAL_ONLY, items.first().syncStatus)
        assertEquals(88, items.first().report.overallScore)
    }
}
