package com.ifyou.axonory.drive

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

class DriveHttpCodecTest {
    @Test fun queryComponentsArePercentEncodedOnce() {
        assertEquals("a%20b%2Fc%2Bd%3De%25f", encodeQueryComponent("a b/c+d=e%f"))
        assertEquals("keep-._~", encodeQueryComponent("keep-._~"))
        assertEquals("%2520", encodeQueryComponent("%20"))
    }

    @Test fun encodeDriveUrlAppendsEachRawValueOnce() {
        val url = encodeDriveUrl(
            "https://www.googleapis.com/drive/v3/files",
            mapOf("q" to "name = 'ax1p.v.e.one'", "pageToken" to "c/+=1"),
        )
        assertEquals(
            "https://www.googleapis.com/drive/v3/files?q=name%20%3D%20%27ax1p.v.e.one%27&pageToken=c%2F%2B%3D1",
            url,
        )
    }

    @Test fun retryAfterSecondsBecomeMilliseconds() {
        assertEquals(0, retryAfterMillis(null))
        assertEquals(0, retryAfterMillis(" "))
        assertEquals(0, retryAfterMillis("-3"))
        assertEquals(0, retryAfterMillis("1.5"))
        assertEquals(120_000, retryAfterMillis("120"))
        assertEquals(0, retryAfterMillis("0"))
    }

    @Test fun retryAfterHttpDateUsesRemainingMilliseconds() {
        val now = Instant.parse("2026-12-31T23:59:00Z")
        assertEquals(60_000, retryAfterMillis("Fri, 01 Jan 2027 00:00:00 GMT", now))
        assertEquals(0, retryAfterMillis("Thu, 31 Dec 2026 23:58:00 GMT", now))
        assertEquals(0, retryAfterMillis("not-a-date", now))
        assertNull(parseImfFixdate("Thursday, 31-Dec-26 23:59:00 GMT"))
    }
}
