package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "imported_apks")
data class ImportedApkEntity(
    @PrimaryKey val packageName: String,
    val appName: String,
    val versionName: String,
    val versionCode: Long,
    val targetSdk: Int,
    val minSdk: Int,
    val sizeBytes: Long,
    val lastUpdatedMillis: Long,
    val permissionsJson: String,
    val sensitivePermissionsJson: String,
    val dexCount: Int,
    val nativeAbisJson: String,
    val sha256Checksum: String,
    val staticSafetyScore: Int,
    val riskLevel: String,
    val staticFindingsJson: String,
    val abiCompatible: Boolean,
    val installerPackage: String?,
    val importedAtMillis: Long = System.currentTimeMillis()
)
