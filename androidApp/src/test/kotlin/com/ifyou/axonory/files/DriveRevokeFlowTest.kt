package com.ifyou.axonory.files

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DriveRevokeFlowTest {
    @Test fun successfulRevokeClearsTheSessionAndReportsRevoked() = runBlocking {
        val outcome = runDriveRevoke { true }
        assertTrue(outcome.confirmed)
        assertEquals("revoked", outcome.status)
        assertFalse(outcome.signedIn)
        assertFalse(outcome.canRetry)
    }

    @Test fun failedRevokeTaskDoesNotClaimSuccessAndOffersRetry() = runBlocking {
        val outcome = runDriveRevoke { false }
        assertFalse(outcome.confirmed)
        assertEquals("revoke_unconfirmed", outcome.status)
        assertFalse(outcome.signedIn)
        assertTrue(outcome.canRetry)
    }

    @Test fun revokeExceptionDoesNotClaimSuccessAndOffersRetry() = runBlocking {
        val outcome = runDriveRevoke { error("play services failed") }
        assertFalse(outcome.confirmed)
        assertEquals("revoke_unconfirmed", outcome.status)
        assertFalse(outcome.signedIn)
        assertTrue(outcome.canRetry)
    }
}
