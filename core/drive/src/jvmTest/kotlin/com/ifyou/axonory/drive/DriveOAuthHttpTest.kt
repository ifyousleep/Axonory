package com.ifyou.axonory.drive

import io.ktor.http.HttpStatusCode
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondText
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DriveOAuthHttpTest {
    @Test fun refreshInvalidGrantIsParsedAndBodiesAreNotLogged() {
        var received = ""
        val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
            routing {
                post("/token") {
                    received = call.receiveText()
                    call.respondText(
                        """{"error":"invalid_grant"}""",
                        status = HttpStatusCode.BadRequest,
                    )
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
            KtorOAuthHttp(timeoutMillis = 2_000).use { http ->
                val response = http.postForm("http://127.0.0.1:$port/token", tokenRefreshForm("cid", "refresh-secret"))
                assertNotNull(response)
                assertEquals(400, response.status)
                val parsed = parseTokenResponse(response.body.decodeToString())
                assertIs<DriveTokenParse.Failed>(parsed)
                assertIs<DriveOAuthFailure.InvalidGrant>(parsed.failure)
            }
        } finally {
            System.setOut(originalOut)
            System.setErr(originalErr)
            server.stop(0, 500)
        }
        assertFalse("client_secret" in received)
        val logged = stdout.toString() + stderr.toString()
        assertFalse("refresh-secret" in logged)
        assertFalse("invalid_grant" in logged)
    }

    @Test fun revokePostsTheTokenWithoutAClientSecret() {
        var received = ""
        val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
            routing {
                post("/revoke") {
                    received = call.receiveText()
                    call.respondText("", status = HttpStatusCode.OK)
                }
            }
        }
        server.start(wait = false)
        val port = runBlocking { server.engine.resolvedConnectors().first().port }
        try {
            DriveOAuthClient(
                http = KtorOAuthHttp(timeoutMillis = 2_000),
                revokeEndpoint = "http://127.0.0.1:$port/revoke",
            ).use { client ->
                assertEquals(DriveRevokeResult.REVOKED, client.revoke("refresh-secret"))
            }
        } finally {
            server.stop(0, 500)
        }
        assertTrue("token=refresh-secret" in received)
        assertFalse("client_secret" in received)
    }
}
