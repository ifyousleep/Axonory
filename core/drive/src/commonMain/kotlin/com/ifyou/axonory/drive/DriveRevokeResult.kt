package com.ifyou.axonory.drive

enum class DriveRevokeResult { REVOKED, ALREADY_REVOKED, FAILED }

/** Classify a Google revoke response. 200 is success. 400 invalid_token means the grant is already gone. */
fun classifyRevokeResponse(response: DriveResponse?): DriveRevokeResult {
    if (response == null) return DriveRevokeResult.FAILED
    if (response.status in 200..299) return DriveRevokeResult.REVOKED
    val body = response.body.decodeToString()
    if (response.status == 400 && "invalid_token" in body) return DriveRevokeResult.ALREADY_REVOKED
    return DriveRevokeResult.FAILED
}

fun DriveRevokeResult.statusCode(): String = when (this) {
    DriveRevokeResult.REVOKED -> "revoked"
    DriveRevokeResult.ALREADY_REVOKED -> "already_revoked"
    DriveRevokeResult.FAILED -> "revoke_unconfirmed"
}

fun DriveRevokeResult.confirmed(): Boolean = this != DriveRevokeResult.FAILED
