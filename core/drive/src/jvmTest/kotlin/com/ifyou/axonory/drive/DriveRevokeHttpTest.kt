package com.ifyou.axonory.drive

import io.ktor.http.HttpStatusCode
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.response.respondText
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DriveRevokeHttpTest {
    @Test fun revokeSuccessClearsTheSessionAndReportsRevoked() {
        val session = revokeAgainst(HttpStatusCode.OK, "")
        assertEquals(DriveRevokeResult.REVOKED, session.result)
        assertEquals("revoked", session.status)
        assertFalse(session.signedIn)
        assertFalse(session.canRetry)
    }

    @Test fun invalidTokenIsNotProofOfRevocationAndKeepsRetry() {
        val session = revokeAgainst(HttpStatusCode.BadRequest, """{"error":"invalid_token"}""")
        assertEquals(DriveRevokeResult.FAILED, session.result)
        assertEquals("revoke_unconfirmed", session.status)
        assertFalse(session.signedIn)
        assertTrue(session.canRetry)
    }

    @Test fun serverErrorDoesNotClaimSuccessAndKeepsRetry() {
        val session = revokeAgainst(HttpStatusCode.ServiceUnavailable, "unavailable")
        assertEquals(DriveRevokeResult.FAILED, session.result)
        assertEquals("revoke_unconfirmed", session.status)
        assertFalse(session.signedIn)
        assertTrue(session.canRetry)
    }

    @Test fun connectionFailureDoesNotClaimSuccessAndKeepsRetry() {
        val session = applyRevoke(
            DriveOAuthClient(
                http = KtorOAuthHttp(timeoutMillis = 500),
                revokeEndpoint = "http://127.0.0.1:1/revoke",
            ).use { it.revoke("refresh-secret") },
        )
        assertEquals(DriveRevokeResult.FAILED, session.result)
        assertEquals("revoke_unconfirmed", session.status)
        assertFalse(session.signedIn)
        assertTrue(session.canRetry)
    }

    @Test fun timeoutDoesNotClaimSuccessAndKeepsRetry() {
        // Starts Ktor and its engine, so that the short timeout measures only the request.
        revokeAgainst(HttpStatusCode.OK, "")
        val received = AtomicBoolean(false)
        val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
            routing {
                post("/revoke") {
                    received.set(true)
                    delay(10_000)
                    call.respondText("", status = HttpStatusCode.OK)
                }
            }
        }
        server.start(wait = false)
        val port = runBlocking { server.engine.resolvedConnectors().first().port }
        try {
            val session = applyRevoke(
                DriveOAuthClient(
                    http = KtorOAuthHttp(timeoutMillis = 2_000),
                    revokeEndpoint = "http://127.0.0.1:$port/revoke",
                ).use { it.revoke("refresh-secret") },
            )
            assertTrue(received.get(), "The server did not receive the request")
            assertEquals(DriveRevokeResult.FAILED, session.result)
            assertEquals("revoke_unconfirmed", session.status)
            assertFalse(session.signedIn)
            assertTrue(session.canRetry)
        } finally {
            server.stop(0, 500)
        }
    }

    private fun revokeAgainst(status: HttpStatusCode, body: String): RevokeSession {
        val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
            routing {
                post("/revoke") {
                    call.respondText(body, status = status)
                }
            }
        }
        server.start(wait = false)
        val port = runBlocking { server.engine.resolvedConnectors().first().port }
        return try {
            applyRevoke(
                DriveOAuthClient(
                    http = KtorOAuthHttp(),
                    revokeEndpoint = "http://127.0.0.1:$port/revoke",
                ).use { it.revoke("refresh-secret") },
            )
        } finally {
            server.stop(0, 500)
        }
    }
}

private class RevokeSession(val result: DriveRevokeResult, val status: String, val signedIn: Boolean, val canRetry: Boolean)

/** Local session is always cleared. Retry stays available only when revocation was not confirmed. */
private fun applyRevoke(result: DriveRevokeResult) = RevokeSession(
    result = result,
    status = result.statusCode(),
    signedIn = false,
    canRetry = !result.confirmed(),
)
