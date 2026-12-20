package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.ImportedApkRepository
import com.example.data.PatchProfileRepository
import com.example.data.local.PatchGuardDatabase
import com.example.model.AiAuditReport
import com.example.model.InspectedApp
import com.example.model.OptimizationAction
import com.example.model.RiskLevel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LocalRepositoriesRobolectricTest {

    private lateinit var db: PatchGuardDatabase
    private lateinit var profileRepo: PatchProfileRepository
    private lateinit var importedApkRepo: ImportedApkRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, PatchGuardDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        profileRepo = PatchProfileRepository(
            dao = db.patchProfileDao(),
            historyDao = db.auditHistoryDao()
        )
        importedApkRepo = ImportedApkRepository(db.importedApkDao())
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `saves profiles records versioned history snapshots and cascades deletes`() = runTest {
        val firstReport = AiAuditReport(
            packageName = "com.example.testapp",
            appName = "Test App",
            overallScore = 76,
            safetyVerdict = "Review",
            stabilityEstimate = "Moderate",
            performanceEstimate = "Good",
            executiveSummary = "Initial audit",
            deviceCompatibilityNote = "arm64 ready",
            riskFlags = listOf("Old targetSdk"),
            actions = listOf(
                OptimizationAction("Tune ART", "ART", "Medium", "Compile profile", true)
            ),
            configSpecJson = """{"v":1}""",
            generatedAtMillis = 1000L
        )
        val secondReport = firstReport.copy(
            overallScore = 90,
            safetyVerdict = "Safe — Tunable",
            executiveSummary = "Updated audit",
            configSpecJson = """{"v":2}""",
            generatedAtMillis = 2000L
        )

        profileRepo.saveReport(firstReport, "1.0", "Pixel 9")
        profileRepo.saveReport(secondReport, "1.1", "Pixel 9")

        val profiles = profileRepo.allProfiles.first()
        assertEquals(1, profiles.size)
        assertEquals(90, profiles.first().overallScore)

        val history = profileRepo.observeHistory("com.example.testapp").first()
        assertEquals(2, history.size)
        assertEquals(90, history[0].report.overallScore)
        assertEquals(76, history[1].report.overallScore)

        val counts = profileRepo.observeHistoryCounts().first()
        assertEquals(2, counts["com.example.testapp"])

        profileRepo.deleteProfile("com.example.testapp")
        assertTrue(profileRepo.allProfiles.first().isEmpty())
        assertTrue(profileRepo.observeHistory("com.example.testapp").first().isEmpty())
    }

    @Test
    fun `persists reloads and deletes imported apk inspection records`() = runTest {
        val apk = InspectedApp(
            packageName = "com.example.sideload",
            appName = "Sideload Tool",
            versionName = "2.4.0",
            versionCode = 240L,
            targetSdk = 35,
            minSdk = 24,
            sizeBytes = 12_500_000L,
            lastUpdatedMillis = 5000L,
            isSystemApp = false,
            isImportedApk = true,
            permissions = listOf("android.permission.INTERNET"),
            sensitivePermissions = emptyList(),
            dexCount = 2,
            nativeAbis = listOf("arm64-v8a"),
            sha256Checksum = "abcdef123456",
            staticSafetyScore = 92,
            riskLevel = RiskLevel.SAFE,
            staticFindings = listOf("Clean manifest"),
            abiCompatible = true,
            installerPackage = "SAF Local Import"
        )

        importedApkRepo.saveImportedApk(apk)
        val loaded = importedApkRepo.allImportedApks.first()
        assertEquals(1, loaded.size)
        assertEquals("Sideload Tool", loaded.first().appName)
        assertEquals("abcdef123456", loaded.first().sha256Checksum)
        assertTrue(loaded.first().isImportedApk)

        importedApkRepo.deleteImportedApk("com.example.sideload")
        assertTrue(importedApkRepo.allImportedApks.first().isEmpty())
    }
}
