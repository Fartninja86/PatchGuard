package com.example.data

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.util.Log
import com.example.model.DeviceProfile
import com.example.model.InspectedApp
import com.example.model.RiskLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

private const val TAG = "AppInspector"

private val SENSITIVE_PERMISSIONS = setOf(
    "android.permission.ACCESS_BACKGROUND_LOCATION",
    "android.permission.ACCESS_FINE_LOCATION",
    "android.permission.RECORD_AUDIO",
    "android.permission.CAMERA",
    "android.permission.READ_CONTACTS",
    "android.permission.READ_CALL_LOG",
    "android.permission.READ_SMS",
    "android.permission.RECEIVE_SMS",
    "android.permission.SEND_SMS",
    "android.permission.READ_PHONE_STATE",
    "android.permission.REQUEST_INSTALL_PACKAGES",
    "android.permission.SYSTEM_ALERT_WINDOW",
    "android.permission.BIND_ACCESSIBILITY_SERVICE",
    "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE",
    "android.permission.MANAGE_EXTERNAL_STORAGE",
    "android.permission.READ_EXTERNAL_STORAGE",
    "android.permission.WRITE_EXTERNAL_STORAGE",
    "android.permission.QUERY_ALL_PACKAGES"
)

private val HIGH_RISK_PERMISSIONS = setOf(
    "android.permission.BIND_ACCESSIBILITY_SERVICE",
    "android.permission.REQUEST_INSTALL_PACKAGES",
    "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE",
    "android.permission.MANAGE_EXTERNAL_STORAGE",
    "android.permission.SYSTEM_ALERT_WINDOW",
    "android.permission.READ_SMS",
    "android.permission.RECEIVE_SMS"
)

/**
 * Play-compliant package & APK inspector.
 * Discovers standard launchable apps via targeted <queries> (no QUERY_ALL_PACKAGES)
 * and inspects user-selected local APK files via Storage Access Framework.
 */
object AppInspector {

    suspend fun scanLaunchableApps(
        context: Context,
        deviceProfile: DeviceProfile
    ): List<InspectedApp> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val launchIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)

        val resolveInfos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(
                launchIntent,
                PackageManager.ResolveInfoFlags.of(0L)
            )
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(launchIntent, 0)
        }

        val seenPackages = HashSet<String>()
        val apps = mutableListOf<InspectedApp>()

        for (ri in resolveInfos) {
            val pkgName = ri.activityInfo?.packageName ?: continue
            if (!seenPackages.add(pkgName)) continue

            try {
                val pkgInfo = getPackageInfoCompat(pm, pkgName)
                val appInfo = pkgInfo.applicationInfo ?: continue
                val appLabel = pm.getApplicationLabel(appInfo).toString().ifBlank { pkgName }
                val sourceFile = appInfo.sourceDir?.let(::File)
                val sizeBytes = sourceFile?.takeIf { it.exists() }?.length() ?: 0L
                val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                val installer = getInstallerCompat(pm, pkgName)

                val zipMetrics = sourceFile?.takeIf { it.exists() && it.canRead() }
                    ?.let { inspectZipSummary(it, computeHash = false) }
                    ?: ApkZipMetrics(dexCount = 0, abis = emptyList(), sha256 = "")

                apps += buildInspectedApp(
                    packageName = pkgName,
                    appName = appLabel,
                    pkgInfo = pkgInfo,
                    sizeBytes = sizeBytes,
                    isSystemApp = isSystem,
                    isImportedApk = false,
                    zipMetrics = zipMetrics,
                    installerPackage = installer,
                    deviceProfile = deviceProfile
                )
            } catch (e: Exception) {
                Log.w(TAG, "Skipping package $pkgName during inspection", e)
            }
        }

        apps.sortedWith(
            compareBy<InspectedApp> { it.riskLevel == RiskLevel.SAFE }
                .thenBy { it.staticSafetyScore }
                .thenBy { it.appName.lowercase() }
        )
    }

    suspend fun inspectApkFromUri(
        context: Context,
        uri: Uri,
        deviceProfile: DeviceProfile
    ): Result<InspectedApp> = withContext(Dispatchers.IO) {
        val tempFile = File(context.cacheDir, "inspect_${System.currentTimeMillis()}.apk")
        try {
            val displayName = resolveDisplayName(context, uri) ?: "imported.apk"
            context.contentResolver.openInputStream(uri)?.use { input ->
                tempFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            } ?: return@withContext Result.failure(IllegalStateException("Unable to read selected APK file."))

            if (tempFile.length() == 0L) {
                return@withContext Result.failure(IllegalStateException("Selected file is empty."))
            }

            val pm = context.packageManager
            val archiveInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(
                    tempFile.absolutePath,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(tempFile.absolutePath, PackageManager.GET_PERMISSIONS)
            } ?: return@withContext Result.failure(
                IllegalArgumentException("The selected file is not a valid Android APK archive.")
            )

            archiveInfo.applicationInfo?.apply {
                sourceDir = tempFile.absolutePath
                publicSourceDir = tempFile.absolutePath
            }

            val appName = archiveInfo.applicationInfo?.let {
                try {
                    pm.getApplicationLabel(it).toString()
                } catch (_: Exception) {
                    null
                }
            }?.takeIf { it.isNotBlank() && it != archiveInfo.packageName }
                ?: displayName.removeSuffix(".apk")

            val zipMetrics = inspectZipSummary(tempFile, computeHash = true)
            val inspected = buildInspectedApp(
                packageName = archiveInfo.packageName,
                appName = appName,
                pkgInfo = archiveInfo,
                sizeBytes = tempFile.length(),
                isSystemApp = false,
                isImportedApk = true,
                zipMetrics = zipMetrics,
                installerPackage = "Local SAF Import",
                deviceProfile = deviceProfile
            )
            Result.success(inspected)
        } catch (e: Exception) {
            Log.e(TAG, "APK inspection failed", e)
            Result.failure(e)
        } finally {
            tempFile.delete()
        }
    }

    fun loadAppIcon(context: Context, packageName: String): Drawable? = try {
        context.packageManager.getApplicationIcon(packageName)
    } catch (_: Exception) {
        null
    }

    private fun getPackageInfoCompat(pm: PackageManager, pkgName: String): PackageInfo {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(
                pkgName,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(pkgName, PackageManager.GET_PERMISSIONS)
        }
    }

    private fun getInstallerCompat(pm: PackageManager, pkgName: String): String? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            pm.getInstallSourceInfo(pkgName).installingPackageName
        } else {
            @Suppress("DEPRECATION")
            pm.getInstallerPackageName(pkgName)
        }
    } catch (_: Exception) {
        null
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        } catch (_: Exception) {
            null
        }
    }

    private data class ApkZipMetrics(
        val dexCount: Int,
        val abis: List<String>,
        val sha256: String
    )

    private fun inspectZipSummary(file: File, computeHash: Boolean): ApkZipMetrics {
        var dexCount = 0
        val abis = sortedSetOf<String>()

        try {
            ZipInputStream(FileInputStream(file).buffered()).use { zip ->
                var entry = zip.nextEntry
                var guard = 0
                while (entry != null && guard < 12000) {
                    val name = entry.name
                    if (name.endsWith(".dex") && !name.contains('/')) {
                        dexCount++
                    } else if (name.startsWith("lib/")) {
                        val parts = name.split('/')
                        if (parts.size >= 3 && parts[1].isNotBlank()) {
                            abis.add(parts[1])
                        }
                    }
                    entry = zip.nextEntry
                    guard++
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to read zip entries for ${file.name}", e)
        }

        val sha256 = if (computeHash) {
            try {
                val digest = MessageDigest.getInstance("SHA-256")
                FileInputStream(file).use { input ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        digest.update(buffer, 0, read)
                    }
                }
                digest.digest().joinToString("") { "%02x".format(it) }
            } catch (_: Exception) {
                ""
            }
        } else {
            ""
        }

        return ApkZipMetrics(dexCount = dexCount, abis = abis.toList(), sha256 = sha256)
    }

    private fun buildInspectedApp(
        packageName: String,
        appName: String,
        pkgInfo: PackageInfo,
        sizeBytes: Long,
        isSystemApp: Boolean,
        isImportedApk: Boolean,
        zipMetrics: ApkZipMetrics,
        installerPackage: String?,
        deviceProfile: DeviceProfile
    ): InspectedApp {
        val versionName = pkgInfo.versionName ?: "1.0"
        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pkgInfo.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            pkgInfo.versionCode.toLong()
        }
        val appInfo = pkgInfo.applicationInfo
        val targetSdk = appInfo?.targetSdkVersion ?: deviceProfile.sdkInt
        val minSdk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            appInfo?.minSdkVersion ?: 21
        } else {
            21
        }

        val permissions = pkgInfo.requestedPermissions?.toList().orEmpty()
        val sensitive = permissions.filter { it in SENSITIVE_PERMISSIONS }
        val highRisk = permissions.filter { it in HIGH_RISK_PERMISSIONS }

        val abiCompatible = zipMetrics.abis.isEmpty() ||
            zipMetrics.abis.any { it in deviceProfile.supportedAbis }

        var score = 100
        val findings = mutableListOf<String>()

        if (!abiCompatible) {
            score -= 35
            findings += "No matching native library ABI for ${deviceProfile.primaryAbi} (found: ${zipMetrics.abis.joinToString()})"
        }
        if (targetSdk < deviceProfile.sdkInt - 3) {
            score -= 18
            findings += "Targets older Android API $targetSdk (device runs API ${deviceProfile.sdkInt})"
        } else if (targetSdk < 33) {
            score -= 10
            findings += "Targets API $targetSdk — misses newer runtime permission & battery optimizations"
        }
        if (highRisk.isNotEmpty()) {
            val penalty = (highRisk.size * 10).coerceAtMost(28)
            score -= penalty
            findings += "Requests ${highRisk.size} high-impact permission(s): ${highRisk.joinToString { it.substringAfterLast('.') }}"
        } else if (sensitive.size >= 4) {
            score -= 8
            findings += "Requests ${sensitive.size} sensitive permissions worth reviewing"
        }
        if (zipMetrics.dexCount >= 6) {
            score -= 6
            findings += "Large multidex footprint (${zipMetrics.dexCount} DEX files) — cold-start caching recommended"
        }
        if (sizeBytes > 180L * 1024L * 1024L) {
            score -= 5
            findings += "Heavy APK footprint (${String.format("%.0f", sizeBytes / (1024f * 1024f))} MB)"
        }
        if (installerPackage.isNullOrBlank() && !isSystemApp && !isImportedApk) {
            score -= 10
            findings += "No verified store installer recorded"
        }

        val finalScore = score.coerceIn(15, 100)
        val riskLevel = when {
            finalScore >= 80 -> RiskLevel.SAFE
            finalScore >= 60 -> RiskLevel.CAUTION
            else -> RiskLevel.HIGH
        }

        return InspectedApp(
            packageName = packageName,
            appName = appName,
            versionName = versionName,
            versionCode = versionCode,
            targetSdk = targetSdk,
            minSdk = minSdk,
            sizeBytes = sizeBytes,
            lastUpdatedMillis = pkgInfo.lastUpdateTime,
            isSystemApp = isSystemApp,
            isImportedApk = isImportedApk,
            permissions = permissions,
            sensitivePermissions = sensitive,
            dexCount = zipMetrics.dexCount,
            nativeAbis = zipMetrics.abis,
            sha256Checksum = zipMetrics.sha256,
            staticSafetyScore = finalScore,
            riskLevel = riskLevel,
            staticFindings = findings,
            abiCompatible = abiCompatible,
            installerPackage = installerPackage
        )
    }
}
