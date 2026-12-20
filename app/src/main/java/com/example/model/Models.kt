package com.example.model

enum class AppTab(val label: String) {
    OVERVIEW("Overview"),
    APPS("Apps"),
    TERMINAL("Terminal"),
    ADVISOR("AI"),
    PROFILES("Profiles")
}

enum class RiskLevel(val label: String) {
    SAFE("Safe"),
    CAUTION("Review"),
    HIGH("High Risk")
}

enum class AppFilter(val label: String) {
    ALL("All"),
    REVIEW("Needs Review"),
    OPTIMAL("Optimal"),
    IMPORTED("Imported APKs")
}

data class DeviceProfile(
    val manufacturer: String,
    val model: String,
    val androidVersion: String,
    val sdkInt: Int,
    val primaryAbi: String,
    val supportedAbis: List<String>,
    val totalRamMb: Long,
    val availableRamMb: Long,
    val totalStorageGb: Float,
    val freeStorageGb: Float,
    val refreshRateHz: Int,
    val densityDpi: Int,
    val securityPatch: String
) {
    val displayName: String
        get() = "$manufacturer $model".trim().ifBlank { "Android Device" }

    val ramSummary: String
        get() = String.format("%.1f / %.1f GB", availableRamMb / 1024f, totalRamMb / 1024f)

    val storageSummary: String
        get() = String.format("%.1f GB free", freeStorageGb)

    fun toPromptSummary(): String = buildString {
        appendLine("Device: $displayName")
        appendLine("OS: Android $androidVersion (API $sdkInt)")
        appendLine("Security Patch: $securityPatch")
        appendLine("ABI: $primaryAbi (supported: ${supportedAbis.joinToString()})")
        appendLine("RAM: $availableRamMb MB available / $totalRamMb MB total")
        appendLine("Storage: ${String.format("%.1f", freeStorageGb)} GB free / ${String.format("%.1f", totalStorageGb)} GB total")
        appendLine("Display: ${refreshRateHz}Hz, ${densityDpi}dpi")
    }
}

data class InspectedApp(
    val packageName: String,
    val appName: String,
    val versionName: String,
    val versionCode: Long,
    val targetSdk: Int,
    val minSdk: Int,
    val sizeBytes: Long,
    val lastUpdatedMillis: Long,
    val isSystemApp: Boolean,
    val isImportedApk: Boolean,
    val permissions: List<String>,
    val sensitivePermissions: List<String>,
    val dexCount: Int,
    val nativeAbis: List<String>,
    val sha256Checksum: String,
    val staticSafetyScore: Int,
    val riskLevel: RiskLevel,
    val staticFindings: List<String>,
    val abiCompatible: Boolean,
    val installerPackage: String?
) {
    val sizeMb: Float
        get() = sizeBytes / (1024f * 1024f)

    val formattedSize: String
        get() = if (sizeBytes <= 0L) "Unknown" else String.format("%.1f MB", sizeMb)

    fun toPromptSummary(): String = buildString {
        appendLine("App Name: $appName")
        appendLine("Package: $packageName")
        appendLine("Source: ${if (isImportedApk) "Imported local APK" else if (isSystemApp) "Pre-installed app" else "User-installed app"}")
        appendLine("Version: $versionName (code $versionCode)")
        appendLine("SDK: minSdk=$minSdk, targetSdk=$targetSdk")
        appendLine("Size: $formattedSize | DEX files: $dexCount | ABIs: ${nativeAbis.ifEmpty { listOf("Pure JVM / universal") }.joinToString()}")
        appendLine("ABI Compatible: $abiCompatible")
        appendLine("Static Safety Score: $staticSafetyScore/100 (${riskLevel.label})")
        appendLine("Total Permissions: ${permissions.size}")
        if (sensitivePermissions.isNotEmpty()) {
            appendLine("Sensitive Permissions: ${sensitivePermissions.joinToString { it.substringAfterLast('.') }}")
        }
        if (staticFindings.isNotEmpty()) {
            appendLine("Static Findings: ${staticFindings.joinToString("; ")}")
        }
        if (sha256Checksum.isNotBlank()) {
            appendLine("SHA-256: $sha256Checksum")
        }
        if (!installerPackage.isNullOrBlank()) {
            appendLine("Installer: $installerPackage")
        }
    }
}

data class OptimizationAction(
    val title: String,
    val category: String,
    val impact: String,
    val description: String,
    val isSafeAutomatic: Boolean
)

data class AiAuditReport(
    val packageName: String,
    val appName: String,
    val overallScore: Int,
    val safetyVerdict: String,
    val stabilityEstimate: String,
    val performanceEstimate: String,
    val executiveSummary: String,
    val deviceCompatibilityNote: String,
    val riskFlags: List<String>,
    val actions: List<OptimizationAction>,
    val configSpecJson: String,
    val generatedAtMillis: Long = System.currentTimeMillis()
)

data class ChatMessage(
    val id: String,
    val isUser: Boolean,
    val text: String,
    val isStreaming: Boolean = false,
    val timestampMillis: Long = System.currentTimeMillis()
)

sealed interface AuditUiState {
    data object Idle : AuditUiState
    data object Loading : AuditUiState
    data class Streaming(val statusText: String) : AuditUiState
    data class Success(val report: AiAuditReport) : AuditUiState
    data class Error(val message: String) : AuditUiState
}

enum class ProfileSyncStatus(val label: String) {
    LOCAL_ONLY("LOCAL"),
    SYNCED("SYNCED")
}

data class LocalProfileRecord(
    val report: AiAuditReport,
    val versionName: String,
    val deviceSummary: String
)

data class ProfileListItem(
    val report: AiAuditReport,
    val syncStatus: ProfileSyncStatus,
    val versionName: String,
    val historyCount: Int
)

data class AuditSnapshot(
    val id: Long,
    val report: AiAuditReport,
    val versionName: String,
    val deviceSummary: String,
    val createdAtMillis: Long
)

data class BatchAuditState(
    val isRunning: Boolean = false,
    val totalCount: Int = 0,
    val completedCount: Int = 0,
    val failedCount: Int = 0,
    val currentAppName: String = "",
    val lastError: String? = null
) {
    val progressFraction: Float
        get() = if (totalCount <= 0) 0f else (completedCount + failedCount).toFloat() / totalCount.toFloat()
}

data class ExportRequest(
    val fileName: String,
    val content: String,
    val mimeType: String
)

sealed interface LiveDiagUiState {
    data object Idle : LiveDiagUiState
    data object Loading : LiveDiagUiState
    data class Success(val diagnostics: com.example.data.LiveAppDiagnostics) : LiveDiagUiState
    data class Error(val message: String) : LiveDiagUiState
}
