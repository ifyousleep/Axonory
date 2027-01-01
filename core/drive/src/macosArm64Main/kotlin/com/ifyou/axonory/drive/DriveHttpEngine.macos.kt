package com.ifyou.axonory.drive

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.darwin.Darwin

internal actual fun createDriveHttpClient(timeoutMillis: Long, configure: HttpClientConfig<*>.() -> Unit): HttpClient = HttpClient(Darwin) {
    configure()
    engine {
        // Darwin has no separate connect timeout. Pin NSURLSession to the same bound as HttpTimeout
        // so the 60 s request / 7 day resource defaults cannot outlive the executor limit.
        val seconds = timeoutMillis / 1000.0
        configureSession {
            timeoutIntervalForRequest = seconds
            timeoutIntervalForResource = seconds
            waitsForConnectivity = false
        }
        configureRequest {
            setTimeoutInterval(seconds)
        }
    }
}
