package com.ifyou.axonory.presentation

import com.ifyou.axonory.window.PAGE_LIMIT

private const val DASH = "- "
private const val BOX = "[ ] "

private val BLOCKED = setOf(
    MarkdownMarkKind.CODE_BLOCK,
    MarkdownMarkKind.RULE,
    MarkdownMarkKind.HEADING,
    MarkdownMarkKind.QUOTE,
    MarkdownMarkKind.NUMBER,
)

/**
 * Ticks or unticks the existing checkbox containing [place] without creating a new task.
 * Returns null if no checkbox marker is at [place], if [place] is before [body] or out of bounds,
 * or when the source is longer than [PAGE_LIMIT].
 */
fun markdownTick(source: String, place: Int, body: Int = 0): MarkdownEdit? {
    if (source.length > PAGE_LIMIT || place < body || place >= source.length) return null
    val marks = markdownMarks(source, body)
    val check = marks.find { it.kind == MarkdownMarkKind.CHECK && place in it.start until it.end } ?: return null
    return MarkdownEdit(check.end - 2, check.end - 1, if (check.done) " " else "x", place, place)
}

/**
 * Ticks the task in the line of [start], or takes the tick away. A bullet item or plain line becomes an open task.
 * The selection stays at its words. Null in a block of code, at a rule, heading, quote or numbered item, inside a
 * multiline inline span, in the header before [body], or when the source is longer than [PAGE_LIMIT].
 */
fun markdownCheck(source: String, start: Int, end: Int, body: Int = 0): MarkdownEdit? {
    if (source.length > PAGE_LIMIT || start < body || start > source.length) return null
    val bounds = checkLineBounds(source, start, body) ?: return null
    val reading = readForEdit(source, body)
    if (reading.marks.inCode(bounds.first)) return null
    if (reading.spans.any { it.start < bounds.first && bounds.first < it.end }) return null
    val own = reading.marks.filter { it.start in bounds.first until bounds.last }
    if (own.any { it.kind in BLOCKED }) return null
    val check = own.find { it.kind == MarkdownMarkKind.CHECK }
    if (check != null) return MarkdownEdit(check.end - 2, check.end - 1, if (check.done) " " else "x", start, end)
    return insertTask(source, bounds, own.find { it.kind == MarkdownMarkKind.BULLET }, start, end)
}

private class LineBounds(val first: Int, val last: Int)

private fun checkLineBounds(source: String, start: Int, body: Int): LineBounds? {
    val rawFirst = if (start == 0) 0 else source.lastIndexOf('\n', start - 1) + 1
    val bomOnly = body == 1 && source.startsWith('\uFEFF')
    val first = if (rawFirst == 0 && bomOnly) body else rawFirst
    if (first < body) return null
    val rawLast = source.indexOf('\n', first).let { if (it < 0) source.length else it }
    val last = if (rawLast > first && source[rawLast - 1] == '\r') rawLast - 1 else rawLast
    return LineBounds(first, last)
}

private fun insertTask(source: String, bounds: LineBounds, bullet: MarkdownMark?, start: Int, end: Int): MarkdownEdit {
    var at = bullet?.end ?: bounds.first
    while (at < bounds.last && (source[at] == ' ' || source[at] == '\t')) at++
    val added = if (bullet == null) DASH + BOX else BOX
    fun moved(place: Int) = if (place < at) place else place + added.length
    return MarkdownEdit(at, at, added, moved(start), moved(end))
}

/** The fences count, too: a line in front of one would open or close the block somewhere else. */
private fun List<MarkdownMark>.inCode(place: Int): Boolean {
    val fences = filter { it.kind == MarkdownMarkKind.CODE_BLOCK }.mapTo(HashSet()) { it.start }
    return any { it.kind == MarkdownMarkKind.SIGN && it.start in fences && place in it.from..it.to }
}
