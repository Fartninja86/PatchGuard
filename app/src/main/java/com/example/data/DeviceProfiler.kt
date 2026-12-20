package com.example.data

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.view.WindowManager
import com.example.model.DeviceProfile
import kotlin.math.roundToInt

/**
 * Collects real on-device hardware, OS, ABI, memory, storage, and display telemetry
 * so AI optimization and compatibility checks are tailored to this exact device.
 */
object DeviceProfiler {

    fun collect(context: Context): DeviceProfile {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memoryInfo = ActivityManager.MemoryInfo()
        activityManager?.getMemoryInfo(memoryInfo)

        val totalRamMb = (memoryInfo.totalMem / (1024L * 1024L)).coerceAtLeast(1L)
        val availRamMb = (memoryInfo.availMem / (1024L * 1024L)).coerceAtLeast(0L)

        val statFs = try {
            StatFs(Environment.getDataDirectory().path)
        } catch (_: Exception) {
            null
        }
        val totalStorageGb = statFs?.let {
            (it.blockCountLong * it.blockSizeLong) / (1024f * 1024f * 1024f)
        } ?: 0f
        val freeStorageGb = statFs?.let {
            (it.availableBlocksLong * it.blockSizeLong) / (1024f * 1024f * 1024f)
        } ?: 0f

        val refreshRateHz = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                context.display?.refreshRate?.roundToInt() ?: 60
            } else {
                @Suppress("DEPRECATION")
                val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
                @Suppress("DEPRECATION")
                wm?.defaultDisplay?.refreshRate?.roundToInt() ?: 60
            }
        } catch (_: Exception) {
            60
        }

        val supportedAbis = Build.SUPPORTED_ABIS?.toList().orEmpty()
        val primaryAbi = supportedAbis.firstOrNull() ?: "unknown"
        val securityPatch = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Build.VERSION.SECURITY_PATCH
        } else {
            "N/A"
        }

        return DeviceProfile(
            manufacturer = Build.MANUFACTURER.replaceFirstChar { it.uppercase() },
            model = Build.MODEL,
            androidVersion = Build.VERSION.RELEASE,
            sdkInt = Build.VERSION.SDK_INT,
            primaryAbi = primaryAbi,
            supportedAbis = supportedAbis,
            totalRamMb = totalRamMb,
            availableRamMb = availRamMb,
            totalStorageGb = totalStorageGb,
            freeStorageGb = freeStorageGb,
            refreshRateHz = refreshRateHz,
            densityDpi = context.resources.displayMetrics.densityDpi,
            securityPatch = securityPatch
        )
    }
}
