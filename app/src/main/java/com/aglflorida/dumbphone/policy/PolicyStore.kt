package com.aglflorida.dumbphone.policy

import android.content.Context

class PolicyStore(context: Context) {
    private val prefs = context.getSharedPreferences("policy", Context.MODE_PRIVATE)

    /** True once the parent has applied the lockdown; policy is reapplied on boot while true. */
    var lockdownEnabled: Boolean
        get() = prefs.getBoolean("lockdownEnabled", false)
        set(value) { prefs.edit().putBoolean("lockdownEnabled", value).commit() }

    /** False until provisioning step 11, so ADB stays open for testing. */
    var blockDebugging: Boolean
        get() = prefs.getBoolean("blockDebugging", false)
        set(value) { prefs.edit().putBoolean("blockDebugging", value).commit() }

    var extraAllowed: Set<String>
        get() = prefs.getStringSet("extraAllowed", emptySet())!!.toSet()
        set(value) { prefs.edit().putStringSet("extraAllowed", value).commit() }

    /** Packages this app has hidden, so they can be restored. */
    var hidden: Set<String>
        get() = prefs.getStringSet("hidden", emptySet())!!.toSet()
        set(value) { prefs.edit().putStringSet("hidden", value).commit() }

    fun clear() { prefs.edit().clear().commit() }
}
