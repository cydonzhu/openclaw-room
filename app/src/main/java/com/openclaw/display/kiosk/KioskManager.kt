package com.openclaw.display.kiosk

import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context

/**
 * Manages optional Device Owner Kiosk policies (LockTask mode & status bar lock).
 * All operations degrade safely to no-ops when the app is not provisioned as Device Owner.
 */
class KioskManager(context: Context) {
    private val appContext = context.applicationContext
    private val dpm = appContext.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
    private val admin = ComponentName(appContext, RoomDeviceAdminReceiver::class.java)

    fun isDeviceOwner(): Boolean = runCatching {
        dpm?.isDeviceOwnerApp(appContext.packageName) == true
    }.getOrDefault(false)

    fun enableKiosk(activity: Activity? = null): Boolean {
        val manager = dpm ?: return false
        if (!isDeviceOwner()) return false
        return runCatching {
            val allowlist = arrayOf(appContext.packageName, "com.android.settings")
            manager.setLockTaskPackages(admin, allowlist)
            manager.setStatusBarDisabled(admin, true)
            manager.setKeyguardDisabled(admin, true)
            activity?.startLockTask()
            true
        }.getOrDefault(false)
    }

    fun disableKiosk(activity: Activity? = null): Boolean {
        val manager = dpm ?: return false
        if (!isDeviceOwner()) return false
        return runCatching {
            activity?.let { runCatching { it.stopLockTask() } }
            manager.setStatusBarDisabled(admin, false)
            manager.setKeyguardDisabled(admin, false)
            true
        }.getOrDefault(false)
    }

    fun removeDeviceOwner(activity: Activity? = null): Boolean {
        val manager = dpm ?: return false
        if (!isDeviceOwner()) return false
        disableKiosk(activity)
        return runCatching {
            @Suppress("DEPRECATION")
            manager.clearDeviceOwnerApp(appContext.packageName)
            true
        }.getOrDefault(false)
    }
}
