package com.ifyou.axonory.presentation

/** [text] takes the place of the source from [start] until [end]. Then the new source is selected from [from] until [to]. */
data class MarkdownEdit(val start: Int, val end: Int, val text: String, val from: Int, val to: Int)

/**
 * Makes the selected words bold or italic, and plain again when all of them are so already. [kind] is STRONG or EMPHASIS.
 * Without a selection it is the word around the cursor. Next to a word the signs wait for new letters, and at the end of
 * bold letters the cursor steps out of them.
 *
 * Every line gets signs of its own, behind the sign of its item, heading or quote. Links and code are taken as a whole.
 * Null when there is nothing to change: in a block of code, in the header before [body] and in blank lines.
 */
fun markdownToggle(source: String, kind: MarkdownMarkKind, start: Int, end: Int, body: Int = 0): MarkdownEdit? =
    MarkdownToggle(source, kind, body).run { if (start == end) atCursor(start) else over(start, end) }

private val ATOMS = setOf(MarkdownMarkKind.CODE, MarkdownMarkKind.LINK)
private val INLINE = ATOMS + setOf(MarkdownMarkKind.STRONG, MarkdownMarkKind.EMPHASIS, MarkdownMarkKind.STRUCK)
private val ITEMS = setOf(MarkdownMarkKind.BULLET, MarkdownMarkKind.NUMBER, MarkdownMarkKind.CHECK)
private val CLOSED = setOf(MarkdownMarkKind.CODE_BLOCK, MarkdownMarkKind.RULE)
private val MARKS_OF_LETTERS = setOf(CharCategory.NON_SPACING_MARK, CharCategory.COMBINING_SPACING_MARK, CharCategory.ENCLOSING_MARK)

/** The source from [at] until [end] becomes [text]. */
private class Change(val at: Int, val end: Int, val text: String)

/** The words of one line between [start] and [end]. */
private class Words(val line: Line, val start: Int, val end: Int)

/** A line without its end. Its words begin at [first], behind the sign of the block, and go until [last]. */
private class Line(val start: Int, val end: Int, val first: Int, val last: Int, val marks: List<MarkdownMark>)

private class MarkdownToggle(private val source: String, private val kind: MarkdownMarkKind, private val body: Int) {
    init {
        require(kind == MarkdownMarkKind.STRONG || kind == MarkdownMarkKind.EMPHASIS)
    }

    private val size = if (kind == MarkdownMarkKind.STRONG) 2 else 1
    private val marks = markdownMarks(source, body)

    /** The marks of the same [kind], and where every sign ends by its beginning. */
    private val same = marks.filter { it.kind == kind }
    private val signs = marks.filter { it.kind == MarkdownMarkKind.SIGN }.associate { it.start to it.end }

    fun over(start: Int, end: Int): MarkdownEdit? {
        val words = lines(start, end).mapNotNull { line -> trimmed(line, maxOf(start, line.first), minOf(end, line.last)) }
        if (words.isEmpty()) return null
        val plain = words.filterNot { covers(source, it.line.marks, it.start, it.end) }
        val changes = if (plain.isEmpty()) words.flatMap(::cleared) else plain.flatMap(::signed)
        return edit(changes, words.first().start, words.last().end)
    }

    fun atCursor(place: Int): MarkdownEdit? {
        if (inCode(place)) return null
        waiting(place)?.let { return it }
        val line = lines(place, place).firstOrNull() ?: return null
        val around = line.marks.find { it.kind == kind && it.start < place && place < it.end }
        if (around != null) {
            // The signs at the end are left behind. Everywhere else the letters become plain.
            if (place == around.end - size && closes(around)) return MarkdownEdit(place, place, "", around.end, around.end)
            return edit(cleared(Words(line, place, place)), place, place)
        }
        if (place in line.first..line.last) {
            val word = word(place, line)
            if (word != null) return edit(signed(word), place, place)
        }
        val at = place.coerceIn(line.first, line.last)
        val whole = line.marks.any { (it.kind in ATOMS || it.kind == MarkdownMarkKind.SIGN) && at in it.start + 1 until it.end }
        return if (whole) null else pair(at)
    }

    /** The signs around the cursor that no letter has come between yet. */
    private fun waiting(place: Int): MarkdownEdit? {
        var before = 0
        while (place - before > body && source[place - before - 1] == '*') before++
        var after = 0
        while (place + after < source.length && source[place + after] == '*') after++
        val closes = marks.any { it.kind == MarkdownMarkKind.SIGN && it.start < place && place <= it.end }
        if (before != after || before !in 1..BOTH || closes) return null
        val holds = if (size == 1) before % 2 == 1 else before >= 2
        return if (holds) MarkdownEdit(place - size, place + size, "", place - size, place - size) else pair(place)
    }

    /** New signs with the cursor between them. */
    private fun pair(place: Int) = "*".repeat(size).let { MarkdownEdit(place, place, it + it, place + size, place + size) }

    /** Blank lines of a block of code have no mark, so its fences are counted. */
    private fun inCode(place: Int) =
        marks.count { it.kind == MarkdownMarkKind.CODE_BLOCK && it.start <= place && signs[it.start] == it.end } % 2 == 1

    /** The lines of the text that the places touch, without blocks of code. */
    private fun lines(start: Int, end: Int): List<Line> = buildList {
        var at = source.lastIndexOf('\n', start - 1) + 1
        if (start == 0) at = 0
        while (at <= end) {
            val next = source.indexOf('\n', at).let { if (it < 0) source.length else it }
            if (at >= body) line(at, if (next > at && source[next - 1] == '\r') next - 1 else next)?.let(::add)
            at = next + 1
        }
    }

    private fun line(start: Int, end: Int): Line? {
        val from = marks.binarySearch { if (it.start < start) -1 else 1 }.let { -it - 1 }
        val own = marks.subList(from, marks.size).takeWhile { it.start < end }
        if (own.any { it.kind in CLOSED }) return null
        var first = start
        while (first < end) {
            val sign = own.find { it.start == first && (it.kind in ITEMS || (it.kind == MarkdownMarkKind.SIGN && source[first] in "#>")) }
            first = sign?.end ?: if (source[first].isWhitespace()) first + 1 else break
        }
        // The signs that close a heading.
        val tail = own.findLast { it.kind == MarkdownMarkKind.SIGN && it.end == end && it.start >= first }
        val last = tail?.takeIf { source.substring(it.start, end).all { sign -> sign == '#' || sign.isWhitespace() } }?.start ?: end
        return Line(start, end, first, last, own)
    }

    private fun trimmed(line: Line, start: Int, end: Int): Words? {
        var (first, last) = start to end
        while (first < last && source[first].isWhitespace()) first++
        while (first < last && source[last - 1].isWhitespace()) last--
        return if (first < last) Words(line, first, last) else null
    }

    private fun word(place: Int, line: Line): Words? {
        fun letter(at: Int) = at in line.first until line.last && (source[at].isLetterOrDigit() || source[at].category in MARKS_OF_LETTERS)
        if (!letter(place - 1) || !letter(place)) return null
        var (start, end) = place to place
        while (letter(start - 1)) start--
        while (letter(end)) end++
        return Words(line, start, end)
    }

    /** Every letter between the places looks like [kind] already. Signs and spaces do not count. */
    private fun covers(text: String, marks: List<MarkdownMark>, start: Int, end: Int): Boolean {
        val own = marks.filter { (it.kind == kind || it.kind == MarkdownMarkKind.SIGN) && it.start < end && start < it.end }
        val known = BooleanArray(end - start)
        for (mark in own) known.fill(true, maxOf(mark.start, start) - start, minOf(mark.end, end) - start)
        return own.any { it.kind == kind } && known.indices.all { known[it] || text[start + it].isWhitespace() }
    }

    private fun touches(mark: MarkdownMark, words: Words) = mark.kind == kind &&
        if (words.start ==
            words.end
        ) {
            mark.start < words.start && words.start < mark.end
        } else {
            mark.start < words.end && words.start < mark.end
        }

    private fun cleared(words: Words): List<Change> =
        words.line.marks.filter { touches(it, words) }.flatMap(::pair).map { Change(it, it + size, "") }

    private fun isSign(at: Int) = signs[at] == at + size && source[at] in "*_"

    private fun opens(mark: MarkdownMark) = isSign(mark.start)
    private fun closes(mark: MarkdownMark) = mark.end - size > mark.start && isSign(mark.end - size)

    /** Both signs of the mark. They may stand in different lines, and every line in between has a mark. */
    private fun pair(mark: MarkdownMark): List<Int> {
        val at = same.binarySearch { if (it.start < mark.start) -1 else 1 }.let { -it - 1 }
        val first = (at downTo 0).find { opens(same[it]) }
        val last = (at..same.lastIndex).find { closes(same[it]) }
        return listOfNotNull(first?.let { same[it].start }, last?.let { same[it].end - size })
    }

    /** Signs around the words. The first ones that leave the rest of the line as it was are taken. */
    private fun signed(words: Words): List<Change> {
        val inline = words.line.marks.filter { it.kind in INLINE }
        var (start, end) = words.start to words.end
        do {
            val wider = inline.find {
                it.start < end && start < it.end && (it.start < start || end < it.end) &&
                    !holds(words.line, it, start, end)
            }
            if (wider != null) {
                start = minOf(start, wider.start)
                end = maxOf(end, wider.end)
            }
        } while (wider != null)
        val old = cleared(Words(words.line, start, end))
        val line = words.line.start until words.line.end
        val said = said(source.substring(line))
        for (sign in listOf("*", "_")) {
            val pair = sign.repeat(size)
            val changes = old + Change(start, start, pair) + Change(end, end, pair)
            if (changes.any { it.at < line.first || it.end > line.last + 1 }) continue
            val text = applied(changes, line.first, line.last + 1)
            val (from, to) = listOf(place(changes, start, false), place(changes, end, true)).map { it - line.first }
            if (said(text) == said && covers(text, markdownMarks(text), from, to)) return changes
        }
        return emptyList()
    }

    /** The words are only a part of what the mark holds, so new signs fit between its own. */
    private fun holds(line: Line, mark: MarkdownMark, start: Int, end: Int): Boolean {
        if (mark.kind in ATOMS || mark.kind == kind) return false
        val opened = signs[mark.start] ?: mark.start
        val own = line.marks.find { it.kind == MarkdownMarkKind.SIGN && it.end == mark.end && it.start >= opened }?.start ?: mark.end
        return start >= opened && end <= own
    }

    private fun said(line: String) = markdown(line).map { it.kind to it.text }

    private fun applied(changes: List<Change>, start: Int, end: Int) = buildString {
        var at = start
        for (change in changes.sortedWith(ORDER)) {
            append(source, at, change.at)
            append(change.text)
            at = change.end
        }
        append(source, at, end)
    }

    /** Where a place of the source is after the changes. New signs stand before a beginning and behind an [end]. */
    private fun place(changes: List<Change>, place: Int, end: Boolean) = place + changes.sumOf {
        val added = if (it.at < place || (it.at == place && !end)) it.text.length else 0
        added - (minOf(it.end, place) - minOf(it.at, place))
    }

    private fun edit(changes: List<Change>, start: Int, end: Int): MarkdownEdit? {
        if (changes.isEmpty()) return null
        val unique = changes.distinctBy { it.at to it.text }
        val (from, to) = unique.minOf { it.at } to unique.maxOf { it.end }
        return MarkdownEdit(from, to, applied(unique, from, to), place(unique, start, false), place(unique, end, start < end))
    }

    private companion object {
        /** The signs of bold and italic together. */
        const val BOTH = 3
        val ORDER = compareBy<Change>({ it.at }, { it.end })
    }
}
