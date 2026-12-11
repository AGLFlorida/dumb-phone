package com.aglflorida.dumbphone

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import com.aglflorida.dumbphone.policy.PolicyManager

class AdminReceiver : DeviceAdminReceiver() {
    /** A no-op until the parent has enrolled keys and applied the lockdown. */
    override fun onEnabled(context: Context, intent: Intent) = PolicyManager(context).reapply()
}
