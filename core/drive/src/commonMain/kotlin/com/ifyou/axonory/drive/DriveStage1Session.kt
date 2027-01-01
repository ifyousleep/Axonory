package com.ifyou.axonory.drive

import com.ifyou.axonory.sync.SyncBinding

fun verifiedDriveAccount(clientId: String, accessToken: String): String {
    val http = KtorDriveHttp()
    return try {
        DriveTokenAuthorization(
            AXONORY_GOOGLE_PROJECT,
            clientId,
            DriveAccessTokenSource { accessToken },
            http,
        ).grant(false)?.account.orEmpty()
    } finally {
        http.close()
    }
}

fun driveStage1RoundTrip(clientId: String, account: String, accessToken: String, note: String): String {
    val http = KtorDriveHttp()
    return try {
        driveStage1RoundTrip(http, clientId, account, DriveAccessTokenSource { refresh -> if (refresh) null else accessToken }, note)
    } finally {
        http.close()
    }
}

fun driveStage1RoundTrip(http: DriveHttp, clientId: String, account: String, tokens: DriveAccessTokenSource, note: String): String {
    val auth = DriveTokenAuthorization(AXONORY_GOOGLE_PROJECT, clientId, tokens, http)
    val binding = SyncBinding(AXONORY_GOOGLE_PROJECT, account, "stage1test", "plain")
    val result = DriveNoteRoundTrip(binding, http, auth).run(note.encodeToByteArray())
    return when (result.status) {
        DriveRoundTripStatus.OK -> "ok"
        DriveRoundTripStatus.AUTHORIZATION -> "authorization"
        DriveRoundTripStatus.FAILED -> result.detail.ifBlank { "failed" }
    }
}

/** Owns the HTTP client used by a platform sign-in session. */
class DriveHttpSession : AutoCloseable {
    private val http = KtorDriveHttp()

    fun account(clientId: String, accessToken: String): String = DriveTokenAuthorization(
        AXONORY_GOOGLE_PROJECT,
        clientId,
        DriveAccessTokenSource { accessToken },
        http,
    ).grant(false)?.account.orEmpty()

    fun roundTrip(clientId: String, account: String, tokens: DriveAccessTokenSource, note: String): String =
        driveStage1RoundTrip(http, clientId, account, tokens, note)

    override fun close() {
        http.close()
    }
}
