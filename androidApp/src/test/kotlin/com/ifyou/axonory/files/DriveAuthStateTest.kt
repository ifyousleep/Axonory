package com.ifyou.axonory.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DriveAuthStateTest {
    private val running = DriveAuthState(available = true, signedIn = true, busy = true)

    @Test fun aLostGrantOffersToSignInAgain() {
        for (status in listOf("authorization", "signed_out")) {
            val state = running.finished(status)
            assertFalse(state.signedIn)
            assertFalse(state.busy)
            assertEquals(status, state.status)
            assertTrue("nobody signed out, so the account stays remembered", state.remembered)
        }
    }

    @Test fun aNetworkFailureKeepsTheSession() {
        for (status in listOf("TRANSIENT", "failed", "ok", "busy", "draft_failed")) {
            val state = running.finished(status)
            assertTrue(state.signedIn)
            assertFalse(state.busy)
        }
        val cancelled = running.finished("cancelled")
        assertTrue(cancelled.signedIn)
        assertFalse(cancelled.busy)
        assertEquals("", cancelled.status)
    }
}
