package com.ifyou.axonory.knowledge

import kotlin.native.HiddenFromObjC
import kotlin.time.Instant

public enum class DatePrecision { DAY, LOCAL, MOMENT }

/** A date that a note names in its header. Only a value with a zone is a moment, which everyone sees in a zone of their own.
 * A day and a local time belong to no zone: their milliseconds are those of UTC and are to be shown in UTC, as they were written. */
public data class NoteDate(val millis: Long, val precision: DatePrecision)

private val iso =
    Regex("""([0-9]{4}-[0-9]{2}-[0-9]{2})(?:T([01][0-9]|2[0-3]):([0-5][0-9])(?::([0-5][0-9]))?(Z|[+-][0-9]{2}:[0-5][0-9])?)?""")

/** Null for anything but an ISO date of the calendar. */
@HiddenFromObjC
public fun noteDate(property: Property?): NoteDate? {
    val raw = (property as? Property.Scalar)?.value ?: return null
    val (day, hour, minute, second, zone) = iso.matchEntire(raw)?.destructured ?: return null
    val time = if (hour.isEmpty()) "00:00:00" else "$hour:$minute:${second.ifEmpty { "00" }}"
    val parsed = try {
        Instant.parse("${day}T$time${zone.ifEmpty { "Z" }}")
    } catch (_: IllegalArgumentException) {
        return null
    }
    val precision = when {
        hour.isEmpty() -> DatePrecision.DAY
        zone.isEmpty() -> DatePrecision.LOCAL
        else -> DatePrecision.MOMENT
    }
    return NoteDate(parsed.toEpochMilliseconds(), precision)
}
