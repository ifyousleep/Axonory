package com.ifyou.axonory.drive

import io.ktor.http.HttpStatusCode
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.receive
import io.ktor.server.response.respondText
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class DriveHttpLoggingTest {
    @Test fun executeDoesNotLogTheGrantOrWireBytes() {
        val token = "secret-grant-token-xyz"
        val body = "wire-body-secret-bytes".encodeToByteArray()
        val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
            routing {
                post("/upload") {
                    call.receive<ByteArray>()
                    call.respondText("ok", status = HttpStatusCode.OK)
                }
            }
        }
        server.start(wait = false)
        val port = runBlocking { server.engine.resolvedConnectors().first().port }
        val stdout = ByteArrayOutputStream()
        val stderr = ByteArrayOutputStream()
        val originalOut = System.out
        val originalErr = System.err
        try {
            System.setOut(PrintStream(stdout, true))
            System.setErr(PrintStream(stderr, true))
            KtorDriveHttp(timeoutMillis = 2_000).use { http ->
                val response = http.execute(
                    DriveRequest("http://127.0.0.1:$port/upload", emptyMap(), body, "application/octet-stream"),
                    token,
                    1024,
                )
                assertEquals(200, response?.status)
            }
        } finally {
            System.setOut(originalOut)
            System.setErr(originalErr)
            server.stop(0, 500)
        }
        val logged = stdout.toString() + stderr.toString()
        assertFalse(token in logged)
        assertFalse("wire-body-secret-bytes" in logged)
        assertFalse("Authorization" in logged)
    }
}
