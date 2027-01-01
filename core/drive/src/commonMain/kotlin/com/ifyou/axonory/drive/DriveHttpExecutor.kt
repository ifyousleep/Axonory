package com.ifyou.axonory.drive

import com.ifyou.axonory.sync.SyncCancellation
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.utils.io.readBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.io.readByteArray
import kotlin.native.HiddenFromObjC

internal const val DEFAULT_DRIVE_HTTP_TIMEOUT_MILLIS = 30_000L
internal const val DRIVE_HTTP_CANCEL_POLL_MILLIS = 50L

/**
 * Production [DriveHttp] executor. Bounds time and response bytes, encodes query values once,
 * disables redirects and engine retries, and never logs grants or bodies.
 *
 * [execute] blocks the calling thread until the response, timeout, or cancellation. Call it from
 * the serialized IO worker, never from the UI thread.
 */
@HiddenFromObjC
class KtorDriveHttp(
    timeoutMillis: Long = DEFAULT_DRIVE_HTTP_TIMEOUT_MILLIS,
    private val client: HttpClient = createDriveHttpClient(timeoutMillis) { configureDriveHttpClient(timeoutMillis) },
) : DriveHttp,
    AutoCloseable {
    init {
        require(timeoutMillis > 0)
    }

    override fun execute(request: DriveRequest, bearer: String, maxBytes: Int): DriveResponse? =
        execute(request, bearer, maxBytes, SyncCancellation { false })

    override fun execute(request: DriveRequest, bearer: String, maxBytes: Int, cancellation: SyncCancellation): DriveResponse? {
        if (maxBytes < 0 || cancellation.isCancelled()) return null
        return try {
            runBlocking { exchange(request, bearer, maxBytes, cancellation) }
        } catch (cancelled: CancellationException) {
            if (cancellation.isCancelled()) null else throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    override fun close() {
        client.close()
    }

    private suspend fun exchange(request: DriveRequest, bearer: String, maxBytes: Int, cancellation: SyncCancellation): DriveResponse? =
        coroutineScope {
            val watchdog = launch {
                while (isActive) {
                    if (cancellation.isCancelled()) {
                        this@coroutineScope.cancel()
                        break
                    }
                    delay(DRIVE_HTTP_CANCEL_POLL_MILLIS)
                }
            }
            try {
                client.prepareRequest(encodeDriveUrl(request.url, request.query)) {
                    method = HttpMethod.parse(request.method)
                    header(HttpHeaders.Authorization, "Bearer $bearer")
                    request.contentType?.let { contentType(ContentType.parse(it)) }
                    request.body?.let { setBody(it) }
                }.execute { response ->
                    DriveResponse(
                        status = response.status.value,
                        body = readBounded(response, maxBytes),
                        retryAfterMillis = retryAfterMillis(response.headers[HttpHeaders.RetryAfter]),
                    )
                }
            } finally {
                watchdog.cancel()
            }
        }
}

internal fun HttpClientConfig<*>.configureDriveHttpClient(timeoutMillis: Long) {
    expectSuccess = false
    followRedirects = false
    install(HttpTimeout) {
        requestTimeoutMillis = timeoutMillis
        connectTimeoutMillis = timeoutMillis
        socketTimeoutMillis = timeoutMillis
    }
}

/** Stream at most [maxBytes] + 1 bytes and cancel the rest so a large body is never fully buffered. */
private suspend fun readBounded(response: HttpResponse, maxBytes: Int): ByteArray {
    val channel = response.bodyAsChannel()
    val declared = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()
    if (declared != null && declared > maxBytes) {
        channel.cancel(null)
        return ByteArray(maxBytes + 1)
    }
    val bytes = channel.readBuffer(maxBytes.toLong() + 1).readByteArray()
    if (bytes.size > maxBytes) channel.cancel(null)
    return bytes
}
