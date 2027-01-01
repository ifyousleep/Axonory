package com.ifyou.axonory.drive

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig

/** Platform engine with redirects and implicit retries left to [configureDriveHttpClient]. */
internal expect fun createDriveHttpClient(timeoutMillis: Long, configure: HttpClientConfig<*>.() -> Unit): HttpClient
