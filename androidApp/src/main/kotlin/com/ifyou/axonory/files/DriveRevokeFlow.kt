package com.ifyou.axonory.files

internal fun interface DriveGrantRevoker {
    /** Return true only when Play Services confirms the grant was revoked. */
    suspend fun revoke(): Boolean
}

internal class DriveRevokeOutcome(val confirmed: Boolean, val status: String, val signedIn: Boolean, val canRetry: Boolean)

/** Clears the local session after a revoke attempt. Success is reported only when [revoker] confirms it. */
internal suspend fun runDriveRevoke(revoker: DriveGrantRevoker): DriveRevokeOutcome {
    val confirmed = try {
        revoker.revoke()
    } catch (_: Exception) {
        false
    }
    return DriveRevokeOutcome(
        confirmed = confirmed,
        status = if (confirmed) "revoked" else "revoke_unconfirmed",
        signedIn = false,
        canRetry = !confirmed,
    )
}
