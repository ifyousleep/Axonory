package com.ifyou.axonory.presentation

import com.ifyou.axonory.window.PAGE_LIMIT

private const val DASH = "- "
private const val BOX = "[ ] "

/**
 * Ticks the task in the line of [start], or takes the tick away. An item of a list becomes an open task, and so does any other
 * line. The selection stays at its words. Null in a block of code, at a rule, in the header before [body], or when the source is
 * longer than [PAGE_LIMIT].
 */
fun markdownCheck(source: String, start: Int, end: Int, body: Int = 0): MarkdownEdit? {
    if (source.length > PAGE_LIMIT || start < body) return null
    val marks = markdownMarks(source, body)
    if (marks.inCode(start)) return null
    val first = maxOf(body, if (start == 0) 0 else source.lastIndexOf('\n', start - 1) + 1)
    val last = source.indexOf('\n', first).let { if (it < 0) source.length else it }
    val own = marks.filter { it.start in first until last }
    if (own.any { it.kind == MarkdownMarkKind.RULE }) return null
    val check = own.find { it.kind == MarkdownMarkKind.CHECK }
    if (check != null) return MarkdownEdit(check.end - 2, check.end - 1, if (check.done) " " else "x", start, end)
    val bullet = own.find { it.kind == MarkdownMarkKind.BULLET }
    var at = bullet?.end ?: first
    while (at < last && source[at].isWhitespace()) at++
    val added = if (bullet == null) DASH + BOX else BOX
    fun moved(place: Int) = if (place < at) place else place + added.length
    return MarkdownEdit(at, at, added, moved(start), moved(end))
}

/** The fences count, too: a line in front of one would open or close the block somewhere else. */
private fun List<MarkdownMark>.inCode(place: Int): Boolean {
    val fences = filter { it.kind == MarkdownMarkKind.CODE_BLOCK }.mapTo(HashSet()) { it.start }
    return any { it.kind == MarkdownMarkKind.SIGN && it.start in fences && place in it.from..it.to }
}
