package com.ifyou.axonory.drive

import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DriveHttpRetryTest {
    @Test fun connectionFailureIsAttemptedOnce() {
        val accepts = AtomicInteger()
        ServerSocket(0).use { server ->
            val worker = thread(isDaemon = true) {
                while (!server.isClosed) {
                    val socket = try {
                        server.accept()
                    } catch (_: Exception) {
                        break
                    }
                    accepts.incrementAndGet()
                    socket.close()
                }
            }
            KtorDriveHttp(timeoutMillis = 1_000).use { http ->
                val response = http.execute(
                    DriveRequest("http://127.0.0.1:${server.localPort}/drop", emptyMap()),
                    "grant-token",
                    1024,
                )
                assertNull(response)
            }
            server.close()
            worker.join(1_000)
        }
        assertEquals(1, accepts.get())
    }
}
