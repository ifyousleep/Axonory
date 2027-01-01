package com.ifyou.axonory.drive

import kotlin.time.Clock
import kotlin.time.Instant

private const val UNRESERVED = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"
private val httpMonths = mapOf(
    "Jan" to 1, "Feb" to 2, "Mar" to 3, "Apr" to 4, "May" to 5, "Jun" to 6,
    "Jul" to 7, "Aug" to 8, "Sep" to 9, "Oct" to 10, "Nov" to 11, "Dec" to 12,
)

/** Percent-encode one query component with RFC 3986 unreserved characters left intact. */
internal fun encodeQueryComponent(value: String): String {
    val bytes = value.encodeToByteArray()
    val out = StringBuilder(bytes.size)
    for (byte in bytes) {
        val code = byte.toInt() and 0xFF
        val char = code.toChar()
        if (char in UNRESERVED) {
            out.append(char)
        } else {
            out.append('%')
            out.append(code.toString(16).uppercase().padStart(2, '0'))
        }
    }
    return out.toString()
}

/** Append already-raw query values, encoding each name and value once. */
internal fun encodeDriveUrl(url: String, query: Map<String, String>): String {
    if (query.isEmpty()) return url
    val encoded = query.entries.joinToString("&") { (name, value) ->
        "${encodeQueryComponent(name)}=${encodeQueryComponent(value)}"
    }
    val separator = if ('?' in url) '&' else '?'
    return "$url$separator$encoded"
}

/**
 * Translate a Retry-After header to milliseconds.
 * Accepts delay-seconds and IMF-fixdate. Invalid or past values become 0.
 */
internal fun retryAfterMillis(header: String?, now: Instant = Clock.System.now()): Long {
    val value = header?.trim().orEmpty()
    if (value.isEmpty()) return 0
    value.toLongOrNull()?.let { seconds ->
        if (seconds < 0) return 0
        val millis = seconds * 1_000L
        return if (millis / 1_000L == seconds) millis else Long.MAX_VALUE
    }
    val date = parseImfFixdate(value) ?: return 0
    val delta = date.toEpochMilliseconds() - now.toEpochMilliseconds()
    return if (delta > 0) delta else 0
}

/** Parse `Sun, 06 Nov 1994 08:49:37 GMT`. Other HTTP-date forms are ignored. */
internal fun parseImfFixdate(value: String): Instant? {
    val parts = value.split(' ')
    if (parts.size != 6 || !parts[0].endsWith(',') || parts[5] != "GMT") return null
    val day = parts[1].toIntOrNull() ?: return null
    val month = httpMonths[parts[2]] ?: return null
    val year = parts[3].toIntOrNull() ?: return null
    val time = parts[4].split(':')
    if (time.size != 3) return null
    val hour = time[0].toIntOrNull() ?: return null
    val minute = time[1].toIntOrNull() ?: return null
    val second = time[2].toIntOrNull() ?: return null
    if (!validImfFields(day, hour, minute, second)) return null
    val epochDay = daysFromCivil(year, month, day)
    val millis = epochDay * 86_400_000L + hour * 3_600_000L + minute * 60_000L + second * 1_000L
    return Instant.fromEpochMilliseconds(millis)
}

private fun validImfFields(day: Int, hour: Int, minute: Int, second: Int): Boolean {
    if (day !in 1..31 || hour !in 0..23) return false
    return minute in 0..59 && second in 0..60
}

/** Days since Unix epoch for a Gregorian civil date. */
internal fun daysFromCivil(year: Int, month: Int, day: Int): Long {
    var y = year.toLong()
    val m = month.toLong()
    y -= if (m <= 2) 1 else 0
    val era = if (y >= 0) y / 400 else (y - 399) / 400
    val yoe = y - era * 400
    val doy = (153 * (m + if (m > 2) -3 else 9) + 2) / 5 + day - 1
    val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
    return era * 146_097 + doe - 719_468
}
