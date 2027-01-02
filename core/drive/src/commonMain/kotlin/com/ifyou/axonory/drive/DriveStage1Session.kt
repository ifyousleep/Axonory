package com.ifyou.axonory.drive

import com.ifyou.axonory.sync.SyncBinding
import com.ifyou.axonory.sync.SyncFailure
import com.ifyou.axonory.sync.TransportException
import kotlin.native.HiddenFromObjC

/** Starts the result of [checkDriveAccount] for a verified grant. */
const val DRIVE_ACCOUNT_PREFIX = "account:"

/** See [checkDriveAccount] with a session. Swift calls this, so nothing may be thrown. */
fun checkDriveAccount(clientId: String, accessToken: String): String {
    val http = KtorDriveHttp()
    return try {
        checkDriveAccount(http, clientId, accessToken)
    } finally {
        http.close()
    }
}

/**
 * `account:<id>` for a verified grant, `authorization` when Google refuses the token, its scope or the
 * access, and the name of the failure when the grant could not be checked.
 */
internal fun checkDriveAccount(http: DriveHttp, clientId: String, accessToken: String): String = try {
    val grant = DriveTokenAuthorization(AXONORY_GOOGLE_PROJECT, clientId, DriveAccessTokenSource { accessToken }, http).grant(false)
    if (grant == null) "authorization" else DRIVE_ACCOUNT_PREFIX + grant.account
} catch (error: TransportException) {
    if (error.failure == SyncFailure.ACCESS) "authorization" else error.failure.name
}

fun driveStage1RoundTrip(clientId: String, account: String, accessToken: String, note: String): String {
    val http = KtorDriveHttp()
    return try {
        driveStage1RoundTrip(http, clientId, account, DriveAccessTokenSource { accessToken }, note)
    } finally {
        http.close()
    }
}

fun driveStage1RoundTrip(http: DriveHttp, clientId: String, account: String, tokens: DriveAccessTokenSource, note: String): String {
    val auth = DriveTokenAuthorization(AXONORY_GOOGLE_PROJECT, clientId, tokens, http)
    val binding = SyncBinding(AXONORY_GOOGLE_PROJECT, account, "stage1test", "plain")
    return stage1ResultText(DriveNoteRoundTrip(binding, http, auth).run(note.encodeToByteArray()), ok = "ok")
}

fun driveStage1Leave(clientId: String, account: String, accessToken: String, platform: String, timestamp: Long): String {
    val http = KtorDriveHttp()
    return try {
        driveStage1Leave(http, clientId, account, DriveAccessTokenSource { accessToken }, platform, timestamp)
    } finally {
        http.close()
    }
}

fun driveStage1ReadOther(clientId: String, account: String, accessToken: String, platform: String): String {
    val http = KtorDriveHttp()
    return try {
        driveStage1ReadOther(http, clientId, account, DriveAccessTokenSource { accessToken }, platform)
    } finally {
        http.close()
    }
}

fun driveStage1DeleteAll(clientId: String, account: String, accessToken: String): String {
    val http = KtorDriveHttp()
    return try {
        driveStage1DeleteAll(http, clientId, account, DriveAccessTokenSource { accessToken })
    } finally {
        http.close()
    }
}

internal fun driveStage1Leave(
    http: DriveHttp,
    clientId: String,
    account: String,
    tokens: DriveAccessTokenSource,
    platform: String,
    timestamp: Long,
): String = stage1ResultText(crossDevice(http, clientId, account, tokens).leave(platform, timestamp), okPrefix = "left:")

internal fun driveStage1ReadOther(
    http: DriveHttp,
    clientId: String,
    account: String,
    tokens: DriveAccessTokenSource,
    platform: String,
): String = stage1ResultText(crossDevice(http, clientId, account, tokens).readFromOther(platform), okPrefix = "read:")

internal fun driveStage1DeleteAll(http: DriveHttp, clientId: String, account: String, tokens: DriveAccessTokenSource): String =
    stage1ResultText(crossDevice(http, clientId, account, tokens).deleteAll(), okPrefix = "deleted:")

private fun crossDevice(http: DriveHttp, clientId: String, account: String, tokens: DriveAccessTokenSource): DriveCrossDeviceNotes {
    val auth = DriveTokenAuthorization(AXONORY_GOOGLE_PROJECT, clientId, tokens, http)
    return DriveCrossDeviceNotes(SyncBinding(AXONORY_GOOGLE_PROJECT, account, "stage1test", "plain"), http, auth)
}

internal fun stage1ResultText(result: DriveRoundTripResult, ok: String? = null, okPrefix: String = ""): String = when (result.status) {
    DriveRoundTripStatus.OK -> ok ?: (okPrefix + result.detail)
    DriveRoundTripStatus.AUTHORIZATION -> "authorization"
    DriveRoundTripStatus.FAILED -> result.detail.ifBlank { "failed" }
}

/** Owns the HTTP client used by a platform sign-in session. */
class DriveHttpSession : AutoCloseable {
    private val http = KtorDriveHttp()

    /** See [checkDriveAccount]. */
    fun checkAccount(clientId: String, accessToken: String): String = checkDriveAccount(http, clientId, accessToken)

    fun roundTrip(clientId: String, account: String, tokens: DriveAccessTokenSource, note: String): String =
        driveStage1RoundTrip(http, clientId, account, tokens, note)

    fun leave(clientId: String, account: String, tokens: DriveAccessTokenSource, platform: String, timestamp: Long): String =
        driveStage1Leave(http, clientId, account, tokens, platform, timestamp)

    fun readOther(clientId: String, account: String, tokens: DriveAccessTokenSource, platform: String): String =
        driveStage1ReadOther(http, clientId, account, tokens, platform)

    fun deleteAll(clientId: String, account: String, tokens: DriveAccessTokenSource): String =
        driveStage1DeleteAll(http, clientId, account, tokens)

    /** Shared HTTP client for platform callers running Stage 1 operations. */
    @HiddenFromObjC
    fun httpClient(): DriveHttp = http

    override fun close() {
        http.close()
    }
}
