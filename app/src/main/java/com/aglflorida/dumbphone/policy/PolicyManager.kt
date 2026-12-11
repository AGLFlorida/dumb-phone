package com.aglflorida.dumbphone.policy

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BatteryManager
import android.os.PowerManager
import android.os.UserManager
import android.util.Log
import com.aglflorida.dumbphone.AdminReceiver

/** Applies and removes the lockdown. Every operation is idempotent. */
class PolicyManager(private val context: Context) {
    private val dpm = context.getSystemService(DevicePolicyManager::class.java)
    private val admin = ComponentName(context, AdminReceiver::class.java)
    val store = PolicyStore(context)

    val isDeviceOwner: Boolean get() = dpm.isDeviceOwnerApp(context.packageName)

    /**
     * Apps can update only while the screen is off and the phone is plugged in, when nobody
     * can be using the Play Store.
     */
    private val updateWindowOpen: Boolean
        get() {
            val screenOn = context.getSystemService(PowerManager::class.java).isInteractive
            val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val pluggedIn = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
            return !screenOn && pluggedIn
        }

    fun computeHideList(updateWindowOpen: Boolean = false): Set<String> = AppFilter.packagesToHide(
        launchable = packagesHandling(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)),
        browsers = packagesHandling(
            Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com"))
                .addCategory(Intent.CATEGORY_BROWSABLE)
        ),
        allowed = AllowlistResolver(context).resolve() + store.extraAllowed,
        self = context.packageName,
        updateWindowOpen = updateWindowOpen,
    )

    /** Enters (or re-enters) the locked state. Callers enforce the two-key rule for first entry. */
    fun lock() {
        if (!isDeviceOwner) return
        store.lockdownEnabled = true
        apply()
    }

    /** Reapplies the full policy if the lockdown is enabled. */
    fun reapply() {
        if (isDeviceOwner && store.lockdownEnabled) apply()
    }

    private fun apply() {
        val updating = updateWindowOpen
        val target = computeHideList(updating)
        (store.hidden - target).forEach { setHidden(it, false) }
        // Record before hiding so a crash part-way never leaves an app we can't restore.
        store.hidden = store.hidden + target
        store.hidden = target.filter { setHidden(it, true) }.toSet()
        Restrictions.ALL.forEach {
            val lifted = (it == UserManager.DISALLOW_DEBUGGING_FEATURES && !store.blockDebugging) ||
                (it == UserManager.DISALLOW_INSTALL_APPS && updating)
            if (lifted) {
                dpm.clearUserRestriction(admin, it)
            } else {
                dpm.addUserRestriction(admin, it)
            }
        }
    }

    /** Lifts everything without forgetting that the lockdown is enabled. */
    fun pause() {
        if (!isDeviceOwner) return
        Restrictions.ALL.forEach { dpm.clearUserRestriction(admin, it) }
        store.hidden.forEach { setHidden(it, false) }
    }

    fun allowAdb() {
        if (!isDeviceOwner) return
        Restrictions.LIFTED_FOR_ADB.forEach { dpm.clearUserRestriction(admin, it) }
    }

    fun unhide(packageName: String) {
        if (isDeviceOwner) setHidden(packageName, false)
    }

    @Suppress("DEPRECATION") // No replacement for a device owner removing itself.
    fun release() {
        if (!isDeviceOwner) return
        pause()
        store.clear()
        dpm.clearDeviceOwnerApp(context.packageName)
    }

    /** Returns whether the package ended up in the requested state. */
    private fun setHidden(packageName: String, hidden: Boolean): Boolean {
        // setApplicationHidden returns false when nothing changed, so check the resulting state.
        val ok = runCatching {
            dpm.setApplicationHidden(admin, packageName, hidden)
            dpm.isApplicationHidden(admin, packageName) == hidden
        }.getOrDefault(false)
        if (!ok) Log.w(TAG, "Could not set hidden=$hidden for $packageName")
        return ok
    }

    /** Includes already-hidden packages. */
    private fun packagesHandling(intent: Intent): Set<String> =
        context.packageManager
            .queryIntentActivities(
                intent,
                PackageManager.MATCH_ALL or PackageManager.MATCH_UNINSTALLED_PACKAGES,
            )
            .map { it.activityInfo.packageName }
            .toSet()

    private companion object {
        const val TAG = "PolicyManager"
    }
}
