package com.ifyou.axonory.drive

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.utils.io.readBuffer
import kotlinx.coroutines.runBlocking
import kotlinx.io.readByteArray
import kotlin.native.HiddenFromObjC

internal const val DEFAULT_DRIVE_HTTP_TIMEOUT_MILLIS = 60_000L

/**
 * Production [DriveHttp] executor. Bounds time and response bytes, encodes query values once,
 * disables redirects and engine retries, and never logs grants or bodies.
 */
@HiddenFromObjC
class KtorDriveHttp(
    timeoutMillis: Long = DEFAULT_DRIVE_HTTP_TIMEOUT_MILLIS,
    private val client: HttpClient = createDriveHttpClient { configureDriveHttpClient(timeoutMillis) },
) : DriveHttp,
    AutoCloseable {
    init {
        require(timeoutMillis > 0)
    }

    override fun execute(request: DriveRequest, bearer: String, maxBytes: Int): DriveResponse? {
        if (maxBytes < 0) return null
        return try {
            runBlocking { exchange(request, bearer, maxBytes) }
        } catch (_: Exception) {
            null
        }
    }

    override fun close() {
        client.close()
    }

    private suspend fun exchange(request: DriveRequest, bearer: String, maxBytes: Int): DriveResponse {
        val response = client.request(encodeDriveUrl(request.url, request.query)) {
            method = if (request.body == null) HttpMethod.Get else HttpMethod.Post
            header(HttpHeaders.Authorization, "Bearer $bearer")
            request.contentType?.let { contentType(ContentType.parse(it)) }
            request.body?.let { setBody(it) }
        }
        return DriveResponse(
            status = response.status.value,
            body = readBounded(response, maxBytes),
            retryAfterMillis = retryAfterMillis(response.headers[HttpHeaders.RetryAfter]),
        )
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

/** Read at most [maxBytes] + 1 bytes so an oversized payload can fail closed without buffering the rest. */
private suspend fun readBounded(response: HttpResponse, maxBytes: Int): ByteArray {
    val declared = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()
    if (declared != null && declared > maxBytes) {
        response.bodyAsChannel().cancel(null)
        return ByteArray(maxBytes + 1)
    }
    val bytes = response.bodyAsChannel().readBuffer(maxBytes.toLong() + 1).readByteArray()
    if (bytes.size > maxBytes) response.bodyAsChannel().cancel(null)
    return bytes
}
