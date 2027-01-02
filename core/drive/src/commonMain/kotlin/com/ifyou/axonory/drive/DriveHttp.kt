package com.ifyou.axonory.drive

import com.ifyou.axonory.sync.SyncBinding
import com.ifyou.axonory.sync.SyncCancellation
import com.ifyou.axonory.sync.SyncFailure
import com.ifyou.axonory.sync.TransportException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.random.Random

const val APP_DATA_SCOPE = "https://www.googleapis.com/auth/drive.appdata"

class DriveGrant(val project: String, val account: String, val scope: String, val token: String)

fun interface DriveAuthorization {
    /**
     * Return a verified grant for this app or null on revocation. Throw [TransportException] when the
     * grant could not be checked, for example offline. Never log the token.
     */
    fun grant(refresh: Boolean): DriveGrant?
}

class DriveRequest(
    val url: String,
    val query: Map<String, String>,
    val body: ByteArray? = null,
    val contentType: String? = null,
    method: String? = null,
) {
    val method = method ?: if (body == null) "GET" else "POST"
}

class DriveResponse(val status: Int, val body: ByteArray, val retryAfterMillis: Long = 0)

fun interface DriveHttp {
    /**
     * Encode query components once, set Authorization: Bearer, enforce timeout and byte limit,
     * disable redirects and automatic retries. Null means I/O failure, including a lost reply.
     */
    fun execute(request: DriveRequest, bearer: String, maxBytes: Int): DriveResponse?

    /**
     * Same as [execute] with cooperative cancellation. The default ignores [cancellation].
     * Callers must invoke this from an IO worker, never from the UI thread.
     */
    fun execute(request: DriveRequest, bearer: String, maxBytes: Int, cancellation: SyncCancellation): DriveResponse? =
        execute(request, bearer, maxBytes)
}

internal fun fail(reason: SyncFailure): Nothing = throw TransportException(reason)
internal fun invalid(): Nothing = fail(SyncFailure.INVALID_DATA)

internal fun ByteArray.json(): JsonObject = try {
    Json.parseToJsonElement(decodeToString(throwOnInvalidSequence = true)) as? JsonObject ?: invalid()
} catch (_: IllegalArgumentException) {
    invalid()
} catch (_: CharacterCodingException) {
    invalid()
}

internal fun JsonObject.string(key: String): String? {
    val value = get(key) ?: return null
    return (value as? JsonPrimitive)?.takeIf { it.isString && it.content.isNotBlank() }?.content ?: invalid()
}

internal fun JsonObject.flag(key: String): Boolean = when (get(key)) {
    JsonPrimitive(true) -> true
    JsonPrimitive(false), null -> false
    else -> invalid()
}

internal class DriveSession(
    private val binding: SyncBinding,
    private val http: DriveHttp,
    private val authorization: DriveAuthorization,
    private val wait: DriveWait,
) {
    fun verifyGrant(cancellation: SyncCancellation = SyncCancellation { false }) {
        checkCancelled(cancellation)
        bearer(false)
    }

    private fun checkCancelled(cancellation: SyncCancellation) {
        if (cancellation.isCancelled()) fail(SyncFailure.CANCELLED)
    }

    private fun bearer(refresh: Boolean): String {
        val grant = authorization.grant(refresh) ?: fail(SyncFailure.AUTHORIZATION)
        if (grant.project != binding.provider || grant.account != binding.account) fail(SyncFailure.RESET)
        if (grant.scope != APP_DATA_SCOPE || grant.token.isBlank()) fail(SyncFailure.AUTHORIZATION)
        return grant.token
    }

    fun send(
        request: DriveRequest,
        maxBytes: Int = 256 * 1024,
        create: Boolean = false,
        cancellation: SyncCancellation = SyncCancellation { false },
    ): ByteArray = exchange(request, maxBytes, create, cancellation) ?: fail(SyncFailure.RESET)

    /** Null only when Drive answers 404 for the object. Every other failure is thrown, including HTTP 400 and 410. */
    fun sendUnlessMissing(request: DriveRequest, maxBytes: Int = 256 * 1024): ByteArray? =
        exchange(request, maxBytes, create = false, SyncCancellation { false })

    private fun exchange(request: DriveRequest, maxBytes: Int, create: Boolean, cancellation: SyncCancellation): ByteArray? {
        var refreshed = false
        var attempt = 0
        checkCancelled(cancellation)
        var token = bearer(false)
        while (true) {
            checkCancelled(cancellation)
            val response = http.execute(request, token, maxBytes, cancellation)
            if (!create) checkCancelled(cancellation)
            if (response != null && response.body.size > maxBytes) fail(SyncFailure.LIMIT)
            val status = response?.status
            when {
                status == 200 || status == 201 || status == 204 -> return response.body

                status == 401 && !refreshed -> {
                    token = bearer(true)
                    refreshed = true
                }

                status == 404 -> return null

                create && status == 409 -> fail(SyncFailure.UNKNOWN_PUBLICATION)

                else -> {
                    val failure = classifyDriveFailure(response)
                    if (failure != SyncFailure.TRANSIENT) fail(failure)
                    if (create && status != 429 && status != 403) fail(SyncFailure.UNKNOWN_PUBLICATION)
                    pauseBeforeRetry(attempt++, failure, response, cancellation)
                    token = bearer(false)
                }
            }
        }
    }

    /** Fails instead when the attempts are used up or Google asks for a longer pause than is reasonable. */
    private fun pauseBeforeRetry(attempt: Int, failure: SyncFailure, response: DriveResponse?, cancellation: SyncCancellation) {
        val delay = maxOf(response?.retryAfterMillis ?: 0L, (500L shl attempt) + Random.nextLong(500))
        if (attempt >= 2 || delay > 30_000) fail(failure)
        checkCancelled(cancellation)
        wait.pause(delay, cancellation)
        checkCancelled(cancellation)
    }
}

internal fun classifyDriveFailure(response: DriveResponse?): SyncFailure = when (response?.status) {
    507 -> SyncFailure.QUOTA
    null, 408, 429, in 500..599 -> SyncFailure.TRANSIENT
    401 -> SyncFailure.AUTHORIZATION
    403 -> forbidden(response.body)
    400, 404, 410 -> SyncFailure.RESET
    else -> SyncFailure.INVALID_DATA
}

private fun forbidden(bytes: ByteArray): SyncFailure {
    val error = try {
        bytes.json()["error"] as? JsonObject
    } catch (_: TransportException) {
        null
    }
    val errors = error?.get("errors") as? JsonArray
    val reasons = errors.orEmpty().map { ((it as? JsonObject)?.get("reason") as? JsonPrimitive)?.content }
    return when {
        "storageQuotaExceeded" in reasons || "dailyLimitExceeded" in reasons -> SyncFailure.QUOTA
        "rateLimitExceeded" in reasons || "userRateLimitExceeded" in reasons -> SyncFailure.TRANSIENT
        else -> SyncFailure.ACCESS
    }
}

/** Waits out a retry delay. [pause] returns early once cancelled; the caller checks the cancellation itself. */
fun interface DriveWait {
    fun pause(millis: Long, cancellation: SyncCancellation)
}

/** Blocks the calling IO worker, like the requests themselves, and notices a cancellation within one poll. */
internal val blockingWait = DriveWait { millis, cancellation ->
    runBlocking {
        var left = millis
        while (left > 0 && !cancellation.isCancelled()) {
            val step = minOf(left, DRIVE_HTTP_CANCEL_POLL_MILLIS)
            delay(step)
            left -= step
        }
    }
}
