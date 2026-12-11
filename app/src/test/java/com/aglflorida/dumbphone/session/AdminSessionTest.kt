package com.aglflorida.dumbphone.session

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdminSessionTest {
    private var now = 1_000L
    private val session = AdminSession { now }

    @Test fun inactiveUntilOpened() = assertFalse(session.isActive)

    @Test fun expiresAfterTenMinutes() {
        session.open()
        now += 10 * 60 * 1000 - 1
        assertTrue(session.isActive)
        now += 1
        assertFalse(session.isActive)
    }

    @Test fun endClosesImmediately() {
        session.open()
        session.end()
        assertFalse(session.isActive)
    }
}
