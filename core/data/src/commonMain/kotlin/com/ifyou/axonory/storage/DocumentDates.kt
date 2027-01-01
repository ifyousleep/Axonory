package com.ifyou.axonory.storage

import com.ifyou.axonory.knowledge.Property
import kotlin.time.Instant

internal enum class SaveIntent { AUTHOR, EDIT, PRESERVE }

internal sealed interface DocumentDate {
    data class Day(val value: String) : DocumentDate
    data class Local(val value: String) : DocumentDate
    data class Moment(val value: Instant) : DocumentDate
}

private val iso =
    Regex("""([0-9]{4}-[0-9]{2}-[0-9]{2})(?:T([01][0-9]|2[0-3]):([0-5][0-9])(?::([0-5][0-9]))?(Z|[+-][0-9]{2}:[0-5][0-9])?)?""")

/** Use the common ISO calendar validator. Only a value with an explicit zone yields an instant. */
internal fun documentDate(property: Property?): DocumentDate? {
    val raw = (property as? Property.Scalar)?.value ?: return null
    val (day, hour, minute, second, zone) = iso.matchEntire(raw)?.destructured ?: return null
    val time = if (hour.isEmpty()) "00:00:00" else "$hour:$minute:${second.ifEmpty { "00" }}"
    val parsed = try {
        Instant.parse("${day}T$time${zone.ifEmpty { "Z" }}")
    } catch (_: IllegalArgumentException) {
        return null
    }
    return when {
        hour.isEmpty() -> DocumentDate.Day(day)
        zone.isEmpty() -> DocumentDate.Local(raw)
        else -> DocumentDate.Moment(parsed)
    }
}

private fun String.safeHeader(): Header? {
    val header = parseHeader(this) ?: return null
    when ((header.values["type"] as? Property.Scalar)?.value) {
        "project", "view" -> return null
    }
    if (header.body <= 1) {
        val first = substringBefore('\n').trimStart('\uFEFF', ' ', '\t', '\r')
        if (first.startsWith("---") || first.startsWith("...")) return null
    }
    return header
}

/** Compare the adapter's input before rendering can normalize line endings. */
internal fun Note.datedEdit(buffer: String, now: () -> Instant): String =
    if (buffer == body) registered else datedMarkdown(registered, render(buffer), SaveIntent.EDIT, now)

/** Pass the ordinary candidate before automatic changes. Replay and preflight supply a fixed instant. */
internal fun datedMarkdown(base: String?, candidate: String, intent: SaveIntent, now: () -> Instant): String {
    if (intent == SaveIntent.PRESERVE || candidate == base) return candidate
    require((base == null) == (intent == SaveIntent.AUTHOR))
    val header = candidate.safeHeader() ?: return candidate
    if (base != null) {
        val original = base.safeHeader() ?: return candidate
        if (original.body > 1 && header.body <= 1) return candidate
        if (original.dateSource(base) != header.dateSource(candidate)) return candidate
    } else if (!header.canStamp("created") || "updated" in header.values) {
        return candidate
    }
    if (!header.canStamp("updated")) return candidate
    val stamp = now()
    val updated = header.stamp(candidate, "updated", stamp) ?: return candidate
    if (base != null) return updated
    return parseHeader(updated)?.stamp(updated, "created", stamp) ?: candidate
}
