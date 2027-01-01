package com.ifyou.axonory.storage

import com.ifyou.axonory.knowledge.DatePrecision
import com.ifyou.axonory.knowledge.Property
import com.ifyou.axonory.knowledge.noteDate
import kotlin.time.Instant

/** A moment of time that the property names. */
internal fun momentOf(property: Property?) =
    noteDate(property)?.takeIf { it.precision == DatePrecision.MOMENT }?.let { Instant.fromEpochMilliseconds(it.millis) }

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
    if (buffer == body) registered else datedMarkdown(registered, render(buffer), now)

/** Whether the user has left both dates and the header itself alone. Null when one of the texts is not ours to date. */
private fun undatedEdit(base: String, candidate: String): Header? {
    val header = candidate.safeHeader() ?: return null
    val original = base.safeHeader() ?: return null
    return header.takeIf {
        (original.body <= 1 || header.body > 1) && original.dateSource(base) == header.dateSource(candidate)
    }
}

/** What a save of the user publishes. A null base means a new note. Pass the ordinary candidate before automatic changes.
 * Replay and preflight supply a fixed instant. Whatever only carries a text from place to place does not come here. */
internal fun datedMarkdown(base: String?, candidate: String, now: () -> Instant): String {
    if (candidate == base) return candidate
    val header = (if (base == null) candidate.safeHeader() else undatedEdit(base, candidate)) ?: return candidate
    if (base == null && (!header.canStamp("created") || "updated" in header.values)) return candidate
    if (!header.canStamp("updated")) return candidate
    val stamp = now()
    val updated = header.stamp(candidate, "updated", stamp) ?: return candidate
    if (base != null) return updated
    return parseHeader(updated)?.stamp(updated, "created", stamp) ?: candidate
}

private fun updatedIn(text: String) = momentOf(parseHeader(text)?.values?.get("updated"))

/** Whether saving the candidate over the base has given exactly this text, at the time that the text itself names. */
internal fun datedAs(base: String, candidate: String, saved: String): Boolean {
    val at = updatedIn(saved)
    return saved == if (at == null) candidate else datedMarkdown(base, candidate) { at }
}

/** What a source says about its dates, letter for letter. */
internal data class DateLines(val header: Boolean, val dates: Map<String, String>)

internal fun dateLines(source: String) = source.safeHeader()?.let { DateLines(it.body > 1, it.dateSource(source)) }

/** A source that was typed while the editor still showed the former dates gets the date of this note, which was saved meanwhile,
 * unless the user has changed the dates or taken the header away. Only for such a text: later the same dates are an edit by hand. */
internal fun Note.carried(value: String, former: DateLines?): String {
    if (former == null) return value
    val header = value.safeHeader() ?: return value
    if (former.dates != header.dateSource(value) || (former.header && header.body <= 1)) return value
    return updatedIn(body)?.let { header.stamp(value, "updated", it) } ?: value
}
