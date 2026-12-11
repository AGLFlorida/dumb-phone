package com.aglflorida.dumbphone

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.os.UserManager
import android.provider.Telephony
import android.telecom.TelecomManager
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aglflorida.dumbphone.policy.PolicyManager
import com.aglflorida.dumbphone.policy.Restrictions
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Needs the app to be device owner. USB debugging is never blocked, so ADB stays usable. */
@RunWith(AndroidJUnit4::class)
class LockdownDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val policy = PolicyManager(context)
    private val dpm = context.getSystemService(DevicePolicyManager::class.java)
    private val users = context.getSystemService(UserManager::class.java)
    private val admin = ComponentName(context, AdminReceiver::class.java)

    @Before fun requireDeviceOwner() {
        assumeTrue(policy.isDeviceOwner)
        policy.store.blockDebugging = false
    }

    @After fun restore() {
        policy.pause()
        policy.store.clear()
    }

    private fun isHidden(pkg: String) = dpm.isApplicationHidden(admin, pkg)

    private fun restrictions() =
        Restrictions.ALL.filter { dpm.getUserRestrictions(admin).getBoolean(it) }.toSet()

    @Test fun lockAppliesRestrictionsExceptDeferredDebugging() {
        policy.lock()
        assertEquals(Restrictions.ALL.toSet() - UserManager.DISALLOW_DEBUGGING_FEATURES, restrictions())
        assertTrue(users.hasUserRestriction(UserManager.DISALLOW_INSTALL_APPS))
    }

    @Test fun lockHidesBrowsersAndKeepsEssentials() {
        policy.lock()
        val hidden = policy.store.hidden
        Log.i("LockdownDeviceTest", "hidden: ${hidden.sorted()}")
        assertTrue("chrome in $hidden", "com.android.chrome" in hidden)
        assertTrue(isHidden("com.android.chrome"))
        listOfNotNull(
            context.getSystemService(TelecomManager::class.java).defaultDialerPackage,
            Telephony.Sms.getDefaultSmsPackage(context),
            "com.android.settings",
            "com.google.android.gms",
            context.packageName,
        ).forEach { assertFalse("$it should be visible", it in hidden) }
    }

    @Test fun playStoreIsHiddenWhileTheScreenIsOn() {
        policy.lock()
        assertTrue(isHidden("com.android.vending"))
    }

    @Test fun reapplyIsIdempotent() {
        policy.lock()
        val first = policy.store.hidden
        policy.reapply()
        assertEquals(first, policy.store.hidden)
    }

    @Test fun pauseRestoresAndReapplyLocksAgain() {
        policy.lock()
        policy.reapply()
        policy.pause()
        assertEquals(emptySet<String>(), restrictions())
        assertFalse(isHidden("com.android.chrome"))
        policy.reapply()
        assertTrue(isHidden("com.android.chrome"))
    }

    @Test fun allowlistedAppIsUnhiddenOnReapply() {
        policy.lock()
        val app = policy.store.hidden.first { it != "com.android.chrome" }
        policy.store.extraAllowed = setOf(app)
        policy.reapply()
        assertFalse(isHidden(app))
    }
}
