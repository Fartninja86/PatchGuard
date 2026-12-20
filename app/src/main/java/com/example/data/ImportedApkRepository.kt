package com.example.data

import com.example.data.local.ImportedApkDao
import com.example.data.local.ImportedApkEntity
import com.example.model.InspectedApp
import com.example.model.RiskLevel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray

class ImportedApkRepository(private val dao: ImportedApkDao) {

    val allImportedApks: Flow<List<InspectedApp>> = dao.getAllImportedApks().map { entities ->
        entities.map { it.toDomain() }
    }

    suspend fun saveImportedApk(app: InspectedApp) {
        dao.upsertImportedApk(app.toEntity())
    }

    suspend fun deleteImportedApk(packageName: String) {
        dao.deleteByPackage(packageName)
    }

    private fun InspectedApp.toEntity(): ImportedApkEntity = ImportedApkEntity(
        packageName = packageName,
        appName = appName,
        versionName = versionName,
        versionCode = versionCode,
        targetSdk = targetSdk,
        minSdk = minSdk,
        sizeBytes = sizeBytes,
        lastUpdatedMillis = lastUpdatedMillis,
        permissionsJson = permissions.toJsonString(),
        sensitivePermissionsJson = sensitivePermissions.toJsonString(),
        dexCount = dexCount,
        nativeAbisJson = nativeAbis.toJsonString(),
        sha256Checksum = sha256Checksum,
        staticSafetyScore = staticSafetyScore,
        riskLevel = riskLevel.name,
        staticFindingsJson = staticFindings.toJsonString(),
        abiCompatible = abiCompatible,
        installerPackage = installerPackage,
        importedAtMillis = System.currentTimeMillis()
    )

    private fun ImportedApkEntity.toDomain(): InspectedApp = InspectedApp(
        packageName = packageName,
        appName = appName,
        versionName = versionName,
        versionCode = versionCode,
        targetSdk = targetSdk,
        minSdk = minSdk,
        sizeBytes = sizeBytes,
        lastUpdatedMillis = lastUpdatedMillis,
        isSystemApp = false,
        isImportedApk = true,
        permissions = permissionsJson.toStringList(),
        sensitivePermissions = sensitivePermissionsJson.toStringList(),
        dexCount = dexCount,
        nativeAbis = nativeAbisJson.toStringList(),
        sha256Checksum = sha256Checksum,
        staticSafetyScore = staticSafetyScore,
        riskLevel = runCatching { RiskLevel.valueOf(riskLevel) }.getOrDefault(RiskLevel.CAUTION),
        staticFindings = staticFindingsJson.toStringList(),
        abiCompatible = abiCompatible,
        installerPackage = installerPackage
    )

    private fun List<String>.toJsonString(): String = JSONArray().apply {
        forEach { put(it) }
    }.toString()

    private fun String.toStringList(): List<String> = try {
        val arr = JSONArray(this)
        (0 until arr.length()).map { arr.getString(it) }
    } catch (_: Exception) {
        emptyList()
    }
}
