package com.aglflorida.dumbphone

import android.app.admin.DeviceAdminService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import com.aglflorida.dumbphone.policy.PolicyManager

/**
 * Android keeps this service bound while the app is device owner. That is needed because
 * package and screen-off broadcasts are only delivered to receivers registered at runtime.
 */
class PackageWatcher : DeviceAdminService() {
    private val packages = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // During a session the parent may be installing or unhiding; session end reapplies.
            if (!Lockdown.session.isActive) PolicyManager(context).reapply()
        }
    }

    /** Opens or closes the update window. */
    private val screenOnAndPower = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!Lockdown.session.isActive) PolicyManager(context).reapply()
        }
    }

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = Lockdown.endSession(context)
    }

    override fun onCreate() {
        super.onCreate()
        registerReceiver(
            packages,
            IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REPLACED)
                addDataScheme("package")
            },
        )
        registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
        registerReceiver(
            screenOnAndPower,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_POWER_CONNECTED)
                addAction(Intent.ACTION_POWER_DISCONNECTED)
            },
        )
        // If the process died mid-session, this restores the lockdown.
        if (!Lockdown.session.isActive) PolicyManager(this).reapply()
    }

    override fun onDestroy() {
        unregisterReceiver(packages)
        unregisterReceiver(screenOff)
        unregisterReceiver(screenOnAndPower)
        super.onDestroy()
    }
}
