package com.ifyou.axonory.files

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DriveLeaveTest {
    @Test fun signOutIsLocalOnly() {
        assertTrue(DriveLeave.SIGN_OUT.clearsLocal)
        assertFalse(DriveLeave.SIGN_OUT.revokesRemote)
    }

    @Test fun revokeClearsRemoteAndLocal() {
        assertTrue(DriveLeave.REVOKE.clearsLocal)
        assertTrue(DriveLeave.REVOKE.revokesRemote)
    }
}

internal enum class DriveLeave(val clearsLocal: Boolean, val revokesRemote: Boolean) {
    SIGN_OUT(clearsLocal = true, revokesRemote = false),
    REVOKE(clearsLocal = true, revokesRemote = true),
}
