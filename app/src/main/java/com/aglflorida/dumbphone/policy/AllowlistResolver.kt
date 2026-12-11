package com.aglflorida.dumbphone.policy

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager

/** Resolves the allowlist by role, so it follows whatever the phone ships with. */
class AllowlistResolver(private val context: Context) {
    fun resolve(): Set<String> = buildSet {
        add(context.packageName)
        context.getSystemService(TelecomManager::class.java)?.defaultDialerPackage?.let(::add)
        Telephony.Sms.getDefaultSmsPackage(context)?.let(::add)
        listOf(
            appCategory(Intent.CATEGORY_APP_CONTACTS),
            appCategory(Intent.CATEGORY_APP_GALLERY),
            appCategory(Intent.CATEGORY_APP_CALCULATOR),
            Intent(Settings.ACTION_SETTINGS),
            Intent(AlarmClock.ACTION_SHOW_ALARMS),
            Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA),
            Intent("android.telephony.action.EMERGENCY_ASSISTANCE"),
        ).forEach { addAll(systemHandlers(it)) }
        addAll(NAMED)
    }

    private fun appCategory(category: String) = Intent(Intent.ACTION_MAIN).addCategory(category)

    /** Preinstalled handlers only, so a later-installed app can't claim a role by declaring an intent. */
    private fun systemHandlers(intent: Intent): List<String> =
        context.packageManager
            .queryIntentActivities(
                intent,
                PackageManager.MATCH_SYSTEM_ONLY or PackageManager.MATCH_UNINSTALLED_PACKAGES,
            )
            .map { it.activityInfo.packageName }

    private companion object {
        val NAMED = setOf(
            "com.venmo",
            // Gmail.
            "com.google.android.gm",
            // Find Hub (find my phone).
            "com.google.android.apps.adm",
            // Family Link, and its companion on a supervised child's phone.
            "com.google.android.apps.kids.familylink",
            "com.google.android.apps.kids.familylinkhelper",
            // Pixel Personal Safety (emergency information).
            "com.google.android.apps.safetyhub",
        )
    }
}
