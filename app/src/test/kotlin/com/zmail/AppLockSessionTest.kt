package com.zmail

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLockSessionTest {
    @Test fun aNewProcessNeverRestoresAPreviousUnlock() {
        val previous = AppLockSession()
        assertTrue(previous.locked)
        previous.unlock()
        previous.foreground(100, 60)
        assertFalse(previous.locked)
        assertTrue(AppLockSession().locked)
    }

    @Test fun immediateModeLocksBeforeTheNextForegroundIntent() {
        val session = AppLockSession()
        session.unlock()
        session.background(0, 0)
        assertTrue(session.locked)
        session.foreground(0, 0)
        assertTrue(session.locked)
    }

    @Test fun timeoutUsesFirstStopAndAnInclusiveMonotonicDeadline() {
        val session = AppLockSession()
        session.unlock()
        session.background(0, 60)
        session.foreground(59_999, 60)
        assertFalse(session.locked)
        session.background(60_000, 60)
        session.background(90_000, 60)
        session.foreground(120_000, 60)
        assertTrue(session.locked)
        session.unlock()
        session.background(1000, 60)
        session.foreground(750, 60)
        assertTrue(session.locked)
    }
}
