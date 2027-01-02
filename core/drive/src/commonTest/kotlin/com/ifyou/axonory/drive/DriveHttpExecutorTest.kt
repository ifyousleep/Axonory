package com.ifyou.axonory.drive

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.header
import io.ktor.server.request.receive
import io.ktor.server.request.uri
import io.ktor.server.response.header
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondBytesWriter
import io.ktor.server.response.respondRedirect
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.TimeSource

class DriveHttpExecutorTest {
    private var hits = 0
    private var targetHits = 0
    private var lastUri = ""
    private var lastAuth = ""
    private var lastMethod = ""
    private var lastBody = ByteArray(0)
    private var lastType = ""
    private lateinit var http: KtorDriveHttp

    /** Completed by the server once a slow handler runs, or once the first bytes of a stalled body are sent. */
    private val responding = CompletableDeferred<Unit>()
    private lateinit var origin: String
    private val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
        routing {
            get("/echo") {
                hits++
                lastUri = call.request.uri
                lastAuth = call.request.header(HttpHeaders.Authorization).orEmpty()
                lastMethod = call.request.local.method.value
                call.respondText("ok")
            }
            post("/echo") {
                hits++
                lastUri = call.request.uri
                lastAuth = call.request.header(HttpHeaders.Authorization).orEmpty()
                lastMethod = call.request.local.method.value
                lastType = call.request.header(HttpHeaders.ContentType).orEmpty()
                lastBody = call.receive()
                call.respondBytes(lastBody, ContentType.Application.OctetStream, HttpStatusCode.Created)
            }
            get("/redirect") {
                hits++
                call.respondRedirect("/target")
            }
            get("/target") {
                targetHits++
                call.respondText("followed")
            }
            get("/unavailable") {
                hits++
                call.response.header(HttpHeaders.RetryAfter, "7")
                call.respondText("no", status = HttpStatusCode.ServiceUnavailable)
            }
            get("/dated") {
                hits++
                call.response.header(HttpHeaders.RetryAfter, "Fri, 01 Jan 2099 00:00:00 GMT")
                call.respondText("wait", status = HttpStatusCode.TooManyRequests)
            }
            get("/slow") {
                hits++
                responding.complete(Unit)
                delay(10_000)
                call.respondText("late")
            }
            get("/stalled") {
                hits++
                call.respondBytesWriter(ContentType.Application.OctetStream) {
                    writeFully(ByteArray(16))
                    flush()
                    responding.complete(Unit)
                    delay(10_000)
                }
            }
            get("/bytes") {
                hits++
                val size = call.request.queryParameters["n"]?.toInt() ?: 0
                call.respondBytes(ByteArray(size) { 7 })
            }
            get("/chunked") {
                hits++
                call.respondBytesWriter(ContentType.Application.OctetStream) {
                    val chunk = ByteArray(32 * 1024) { 9 }
                    try {
                        repeat(50 * 1024 * 1024 / chunk.size) {
                            writeFully(chunk)
                            flush()
                        }
                    } catch (_: Exception) {
                        // The client cancelled after the byte cap.
                    }
                }
            }
        }
    }

    @BeforeTest fun start() {
        hits = 0
        targetHits = 0
        lastUri = ""
        lastAuth = ""
        lastMethod = ""
        lastBody = ByteArray(0)
        lastType = ""
        server.start(wait = false)
        val port = runBlocking { server.engine.resolvedConnectors().first().port }
        origin = "http://127.0.0.1:$port"
        // The first request also pays for starting Ktor and its engine, which took over a second on a busy
        // CI runner. Only the tests of the timeout itself use a short one.
        http = KtorDriveHttp()
    }

    @AfterTest fun stop() {
        http.close()
        server.stop(gracePeriodMillis = 0, timeoutMillis = 500)
    }

    private fun get(path: String, query: Map<String, String> = emptyMap(), maxBytes: Int = 256 * 1024) =
        http.execute(DriveRequest("$origin$path", query), "grant-token", maxBytes)

    /** Null after the timeout alone proves little: a request that never arrived looks the same. */
    private fun assertTimesOutWhileTheServerResponds(path: String) {
        // Starts Ktor and its engine, so that the short timeout measures only the request.
        assertEquals(200, get("/echo")?.status)
        KtorDriveHttp(timeoutMillis = 2_000).use { impatient ->
            val started = TimeSource.Monotonic.markNow()
            val response = impatient.execute(DriveRequest("$origin$path", emptyMap()), "grant-token", 1024)
            val elapsed = started.elapsedNow().inWholeMilliseconds
            assertTrue(responding.isCompleted, "The server did not start to respond")
            assertNull(response)
            assertTrue(elapsed in 1_500..8_000, "Gave up after $elapsed ms")
            // The first request and the slow one. A timeout is not retried.
            assertEquals(2, hits)
        }
    }

    @Test fun encodesQueryOnceAndSendsBearerWithoutFollowingRedirects() {
        val response = get("/echo", mapOf("q" to "name = 'a b'", "pageToken" to "c/+=1"))
        assertEquals(200, response?.status)
        assertEquals("ok", response?.body?.decodeToString())
        assertEquals("/echo?q=name%20%3D%20%27a%20b%27&pageToken=c%2F%2B%3D1", lastUri)
        assertEquals("Bearer grant-token", lastAuth)
        assertEquals("GET", lastMethod)

        val redirected = get("/redirect")
        assertEquals(302, redirected?.status)
        assertEquals(0, targetHits)
        assertEquals(2, hits)
    }

    @Test fun postsTheBodyAndDoesNotRetryUnavailableResponses() {
        val payload = byteArrayOf(1, 2, 3, 4)
        val created = http.execute(
            DriveRequest("$origin/echo", mapOf("uploadType" to "multipart"), payload, "multipart/related; boundary=abc"),
            "grant-token",
            1024,
        )
        assertEquals(201, created?.status)
        assertContentEquals(payload, created?.body)
        assertContentEquals(payload, lastBody)
        assertTrue(lastType.startsWith("multipart/related"))
        assertEquals("/echo?uploadType=multipart", lastUri)
        assertEquals("POST", lastMethod)

        hits = 0
        val unavailable = get("/unavailable")
        assertEquals(503, unavailable?.status)
        assertEquals(7_000, unavailable?.retryAfterMillis)
        assertEquals(1, hits)
    }

    @Test fun translatesHttpDateRetryAfterAndBoundsTimeAndBytes() {
        val dated = get("/dated")
        assertEquals(429, dated?.status)
        assertTrue((dated?.retryAfterMillis ?: 0) > 0)

        val metadata = get("/bytes", mapOf("n" to (256 * 1024 + 8).toString()), maxBytes = 256 * 1024)
        assertNotNull(metadata)
        assertTrue(metadata.body.size > 256 * 1024)

        val oversized = get("/bytes", mapOf("n" to (5 * 1024 * 1024 + 16).toString()), maxBytes = 5 * 1024 * 1024)
        assertNotNull(oversized)
        assertTrue(oversized.body.size > 5 * 1024 * 1024)
        assertTrue(oversized.body.size <= 5 * 1024 * 1024 + 1)
    }

    @Test fun requestTimeoutAbortsASlowResponse() = assertTimesOutWhileTheServerResponds("/slow")

    @Test fun timeoutInTheMiddleOfABodyIsAnIoFailureAndNeverThrows() = assertTimesOutWhileTheServerResponds("/stalled")

    @Test fun chunkedResponseWithoutContentLengthStopsAtTheByteCap() {
        val started = TimeSource.Monotonic.markNow()
        val response = get("/chunked", maxBytes = 256 * 1024)
        assertNotNull(response)
        assertTrue(response.body.size > 256 * 1024)
        assertTrue(response.body.size <= 256 * 1024 + 1)
        assertTrue(started.elapsedNow().inWholeMilliseconds < 2_000)
    }
}
