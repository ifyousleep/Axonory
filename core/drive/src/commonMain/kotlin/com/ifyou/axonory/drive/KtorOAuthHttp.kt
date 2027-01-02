package com.ifyou.axonory.drive

import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.utils.io.readBuffer
import kotlinx.coroutines.runBlocking
import kotlinx.io.readByteArray
import kotlin.native.HiddenFromObjC

/** Token-endpoint POST. Never logs bodies, codes or tokens. */
@HiddenFromObjC
class KtorOAuthHttp(
    timeoutMillis: Long = DEFAULT_DRIVE_HTTP_TIMEOUT_MILLIS,
    private val client: HttpClient = createDriveHttpClient(timeoutMillis) { configureDriveHttpClient(timeoutMillis) },
) : AutoCloseable {
    fun postForm(url: String, form: String, maxBytes: Int = MAX_METADATA_BYTES): DriveResponse? = try {
        runBlocking {
            client.prepareRequest(url) {
                method = HttpMethod.Post
                contentType(ContentType.Application.FormUrlEncoded)
                header(HttpHeaders.Accept, "application/json")
                setBody(form)
            }.execute { response ->
                val channel = response.bodyAsChannel()
                val bytes = channel.readBuffer(maxBytes.toLong() + 1).readByteArray()
                DriveResponse(response.status.value, if (bytes.size > maxBytes) bytes.copyOf(maxBytes) else bytes)
            }
        }
    } catch (_: Exception) {
        null
    }

    override fun close() {
        client.close()
    }
}
