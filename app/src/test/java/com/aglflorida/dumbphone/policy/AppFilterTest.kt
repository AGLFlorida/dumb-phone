package com.aglflorida.dumbphone.policy

import org.junit.Assert.assertEquals
import org.junit.Test

class AppFilterTest {
    private fun hide(
        launchable: Set<String> = emptySet(),
        browsers: Set<String> = emptySet(),
        allowed: Set<String> = emptySet(),
        updating: Boolean = false,
    ) = AppFilter.packagesToHide(launchable, browsers, allowed, "me", updating) -
        if (updating) emptySet() else setOf(AppFilter.PLAY_STORE)

    @Test fun hidesLaunchableAppsOutsideAllowlist() {
        assertEquals(setOf("game"), hide(launchable = setOf("game", "dialer"), allowed = setOf("dialer")))
    }

    @Test fun hidesBrowsersEvenWhenAllowlisted() {
        assertEquals(setOf("chrome"), hide(browsers = setOf("chrome"), allowed = setOf("chrome")))
    }

    @Test fun playStoreIsHiddenEvenIfAllowlisted() {
        val store = setOf(AppFilter.PLAY_STORE)
        assertEquals(store, AppFilter.packagesToHide(store, emptySet(), store, "me", false))
    }

    @Test fun playStoreIsVisibleDuringUpdateWindow() {
        assertEquals(emptySet<String>(), hide(launchable = setOf(AppFilter.PLAY_STORE), updating = true))
    }

    @Test fun neverHidesProtectedPackagesOrItself() {
        val protected = setOf("com.google.android.gms", "com.android.systemui", "me")
        assertEquals(emptySet<String>(), hide(launchable = protected, browsers = protected))
    }
}
