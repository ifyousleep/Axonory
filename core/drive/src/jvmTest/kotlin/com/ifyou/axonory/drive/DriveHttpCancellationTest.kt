package com.ifyou.axonory.drive

import com.ifyou.axonory.sync.SyncCancellation
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.TimeSource

class DriveHttpCancellationTest {
    @Test fun cancellationAbortsAnInFlightRequestWithinOneSecond() {
        val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
            routing {
                get("/slow") {
                    delay(5_000)
                    call.respondText("late")
                }
            }
        }
        server.start(wait = false)
        val port = runBlocking { server.engine.resolvedConnectors().first().port }
        val cancelled = AtomicBoolean(false)
        try {
            KtorDriveHttp(timeoutMillis = 10_000).use { http ->
                thread(isDaemon = true) {
                    Thread.sleep(150)
                    cancelled.set(true)
                }
                val started = TimeSource.Monotonic.markNow()
                val response = http.execute(
                    DriveRequest("http://127.0.0.1:$port/slow", emptyMap()),
                    "grant-token",
                    1024,
                    SyncCancellation { cancelled.get() },
                )
                assertNull(response)
                assertTrue(started.elapsedNow().inWholeMilliseconds < 1_000)
            }
        } finally {
            server.stop(0, 500)
        }
    }
}
