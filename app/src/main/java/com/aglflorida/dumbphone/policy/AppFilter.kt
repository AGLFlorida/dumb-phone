package com.aglflorida.dumbphone.policy

/** Decides which packages to hide. Pure logic, no Android dependencies. */
object AppFilter {
    /** Deny-to-hide guard: hiding any of these breaks calls, MMS, FRP or the system UI. */
    val NEVER_HIDE = setOf(
        "android",
        "com.android.systemui",
        "com.android.phone",
        "com.android.server.telecom",
        "com.android.providers.telephony",
        "com.android.providers.contacts",
        "com.android.mms.service",
        "com.android.stk",
        "com.android.carrierconfig",
        "com.android.carrierdefaultapp",
        "com.google.android.carrier",
        "com.google.android.carrierservices",
        "com.google.android.ims",
        "com.shannon.imsservice",
        "com.google.android.webview",
        "com.android.webview",
        "com.google.android.gms",
        "com.google.android.gsf",
    )

    /** Hidden except during the update window, whatever the allowlist says. */
    const val PLAY_STORE = "com.android.vending"

    /**
     * The Play Store is visible only while [updateWindowOpen].
     * Browsers are hidden even when allowlisted. [NEVER_HIDE] and [self] win over everything.
     */
    fun packagesToHide(
        launchable: Set<String>,
        browsers: Set<String>,
        allowed: Set<String>,
        self: String,
        updateWindowOpen: Boolean,
    ): Set<String> {
        val hide = (launchable - allowed + browsers) - NEVER_HIDE - self
        return if (updateWindowOpen) hide - PLAY_STORE else hide + PLAY_STORE
    }
}
