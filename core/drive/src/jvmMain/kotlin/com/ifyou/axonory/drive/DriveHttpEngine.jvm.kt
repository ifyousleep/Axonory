package com.ifyou.axonory.drive

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.okhttp.OkHttp
import java.util.concurrent.TimeUnit

internal actual fun createDriveHttpClient(timeoutMillis: Long, configure: HttpClientConfig<*>.() -> Unit): HttpClient = HttpClient(OkHttp) {
    configure()
    engine {
        config {
            followRedirects(false)
            followSslRedirects(false)
            retryOnConnectionFailure(false)
            connectTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
            readTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
            writeTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
        }
    }
}
