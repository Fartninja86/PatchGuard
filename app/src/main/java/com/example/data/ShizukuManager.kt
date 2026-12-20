package com.example.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import rikka.shizuku.Shizuku

private const val TAG = "ShizukuManager"
private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
private const val SHIZUKU_PERMISSION_REQUEST_CODE = 4201

data class ShizukuStatus(
    val isInstalled: Boolean = false,
    val isBinderAlive: Boolean = false,
    val isPermissionGranted: Boolean = false,
    val apiVersion: Int = -1,
    val uid: Int = -1,
    val statusMessage: String = "Checking Shizuku status…"
) {
    val privilegeMode: String
        get() = when {
            !isBinderAlive -> "Standby"
            uid == 0 -> "Root Mode (UID 0)"
            uid == 2000 -> "ADB Shell (UID 2000)"
            uid > 0 -> "UID $uid"
            else -> "Binder Active"
        }
}

/**
 * Lifecycle-aware Shizuku binder status & permission manager.
 * Provides safe, transparent status checks and permission requests without running
 * unapproved or destructive binary-tampering operations.
 */
class ShizukuManager(private val context: Context) {

    private val _status = MutableStateFlow(ShizukuStatus())
    val status: StateFlow<ShizukuStatus> = _status.asStateFlow()

    private var listenersRegistered = false

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        refresh()
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        refresh()
    }

    private val permissionListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == SHIZUKU_PERMISSION_REQUEST_CODE) {
                Log.d(TAG, "Shizuku permission result: $grantResult")
                refresh()
            }
        }

    fun startListening() {
        if (!listenersRegistered) {
            runCatching {
                Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
                Shizuku.addBinderDeadListener(binderDeadListener)
                Shizuku.addRequestPermissionResultListener(permissionListener)
                listenersRegistered = true
            }.onFailure {
                Log.w(TAG, "Unable to attach Shizuku listeners", it)
            }
        }
        refresh()
    }

    fun stopListening() {
        if (listenersRegistered) {
            runCatching {
                Shizuku.removeBinderReceivedListener(binderReceivedListener)
                Shizuku.removeBinderDeadListener(binderDeadListener)
                Shizuku.removeRequestPermissionResultListener(permissionListener)
            }
            listenersRegistered = false
        }
    }

    fun refresh() {
        val installed = try {
            context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        } catch (_: Exception) {
            false
        }

        val binderAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!binderAlive) {
            _status.value = ShizukuStatus(
                isInstalled = installed,
                isBinderAlive = false,
                isPermissionGranted = false,
                apiVersion = -1,
                uid = -1,
                statusMessage = if (installed) {
                    "Shizuku is installed, but its service is not running. Start it via Wireless Debugging or ADB."
                } else {
                    "Shizuku app is not installed. Optional — you can still use local terminal diagnostics and ADB scripts."
                }
            )
            return
        }

        val version = runCatching { Shizuku.getVersion() }.getOrDefault(-1)
        val uid = runCatching { Shizuku.getUid() }.getOrDefault(-1)
        val granted = runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

        val message = if (granted) {
            "Connected to Shizuku v$version (${if (uid == 0) "Root" else "ADB Shell"})."
        } else {
            "Shizuku service is running (v$version). Grant permission to read privileged diagnostics."
        }

        _status.value = ShizukuStatus(
            isInstalled = true,
            isBinderAlive = true,
            isPermissionGranted = granted,
            apiVersion = version,
            uid = uid,
            statusMessage = message
        )
    }

    fun requestPermission(): Boolean {
        return try {
            if (!Shizuku.pingBinder()) {
                refresh()
                false
            } else if (Shizuku.isPreV11()) {
                false
            } else if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                refresh()
                true
            } else {
                Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
                true
            }
        } catch (e: Exception) {
            Log.e(TAG, "Shizuku permission request failed", e)
            false
        }
    }

    fun openShizukuApp() {
        val launch = context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(launch) }
        } else {
            openShizukuGuide()
        }
    }

    fun openShizukuGuide() {
        val intent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://shizuku.rikka.app/guide/setup/")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }
}
