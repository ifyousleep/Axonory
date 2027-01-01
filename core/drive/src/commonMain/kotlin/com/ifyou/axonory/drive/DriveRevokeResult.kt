package com.ifyou.axonory.drive

enum class DriveRevokeResult { REVOKED, FAILED }

/** Classify a Google revoke response. Only HTTP 200 counts as revoked. 400 invalid_token is not proof the grant is gone. */
fun classifyRevokeResponse(response: DriveResponse?): DriveRevokeResult {
    if (response == null) return DriveRevokeResult.FAILED
    if (response.status in 200..299) return DriveRevokeResult.REVOKED
    return DriveRevokeResult.FAILED
}

fun DriveRevokeResult.statusCode(): String = when (this) {
    DriveRevokeResult.REVOKED -> "revoked"
    DriveRevokeResult.FAILED -> "revoke_unconfirmed"
}

fun DriveRevokeResult.confirmed(): Boolean = this == DriveRevokeResult.REVOKED
