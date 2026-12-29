package com.ifyou.axonory.presentation

import com.ifyou.axonory.notes.textLinks
import com.ifyou.axonory.window.PAGE_LIMIT

/** [text] takes the place of the source from [start] until [end]. Then the new source is selected from [from] until [to]. */
data class MarkdownEdit(val start: Int, val end: Int, val text: String, val from: Int, val to: Int)

/**
 * Makes the selected words bold or italic, and plain again when all of them are so already. [kind] is STRONG or EMPHASIS.
 * Without a selection it is the word around the cursor. Next to a word the signs wait for new letters, and at the end of
 * bold letters the cursor steps out of them.
 *
 * Every line gets signs of its own, behind the sign of its item, heading or quote. Links and code are taken as a whole.
 * Null when there is nothing to change: in a block of code, in the header before [body], in blank lines, or when the
 * source is longer than [PAGE_LIMIT].
 */
fun markdownToggle(source: String, kind: MarkdownMarkKind, start: Int, end: Int, body: Int = 0): MarkdownEdit? {
    if (source.length > PAGE_LIMIT) return null
    return MarkdownToggle(source, kind, body).run { if (start == end) atCursor(start) else over(start, end) }
}

private val ATOMS = setOf(MarkdownMarkKind.CODE, MarkdownMarkKind.LINK)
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
    private val reading = readForEdit(source, body)
    private val marks = reading.marks
    private val blocks = reading.blocks
    private val inlineSpans = reading.spans
    private val maxEnd = IntArray(inlineSpans.size).also { ends ->
        var best = 0
        for (i in inlineSpans.indices) {
            if (inlineSpans[i].end > best) best = inlineSpans[i].end
            ends[i] = best
        }
    }
    private val signs by lazy { marks.filter { it.kind == MarkdownMarkKind.SIGN }.associate { it.start to it.end } }

    /** Visits every inline span that intersects [start]..[end] (or strictly contains [start] when [start] == [end]). */
    private inline fun forEachSpan(start: Int, end: Int, action: (InlineSpan) -> Unit) {
        val limit = if (start == end) start else end
        var low = 0
        var high = inlineSpans.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (inlineSpans[mid].start < limit) low = mid + 1 else high = mid
        }
        var i = low - 1
        while (i >= 0 && maxEnd[i] > start) {
            val span = inlineSpans[i]
            if (span.end > start) action(span)
            i--
        }
    }

    private fun insideAtom(place: Int): Boolean {
        forEachSpan(place, place) { if (it.kind in ATOMS) return true }
        return false
    }

    private fun enclosingOf(target: MarkdownMarkKind, place: Int): InlineSpan? {
        var around: InlineSpan? = null
        forEachSpan(place, place) {
            val current = around
            if (it.kind == target && (current == null || it.end - it.start < current.end - current.start)) around = it
        }
        return around
    }

    private fun enclosingInner(place: Int): IntRange? {
        var best: InlineSpan? = null
        forEachSpan(place, place) {
            val current = best
            val inside = place in it.innerStart..it.innerEnd
            if (inside && (current == null || it.end - it.start < current.end - current.start)) best = it
        }
        return best?.let { it.innerStart..it.innerEnd }
    }

    private fun waitingStars(place: Int, lo: Int, hi: Int): Int? {
        var before = 0
        while (place - before > lo && source[place - before - 1] == '*') before++
        var after = 0
        while (place + after < hi && source[place + after] == '*') after++
        return before.takeIf { it == after && it in 1..BOTH }
    }

    fun over(start: Int, end: Int): MarkdownEdit? {
        val words = lines(start, end).mapNotNull { line -> trimmed(line, maxOf(start, line.first), minOf(end, line.last)) }
        if (words.isEmpty()) return null
        val plain = words.filterNot { covers(source, it.line.marks, it.start, it.end) }
        val changes = if (plain.isEmpty()) words.flatMap { cleared(it.start, it.end) } else signed(plain)
        return edit(changes, words.first().start, words.last().end)
    }

    fun atCursor(place: Int): MarkdownEdit? {
        if (inCode(place)) return null
        if (!insideAtom(place)) waiting(place)?.let { return it }
        val line = lines(place, place).firstOrNull() ?: return null
        val hit = enclosingOf(kind, place)
        if (hit != null) {
            // The signs at the end are left behind. Everywhere else the letters become plain.
            if (place == hit.end - size) return MarkdownEdit(place, place, "", hit.end, hit.end)
            return edit(cleared(place, place), place, place)
        }
        if (place in line.first..line.last) {
            val word = word(place, line)
            if (word != null) return edit(signed(listOf(word)), place, place)
        }
        val at = place.coerceIn(line.first, line.last)
        val whole = insideAtom(at) || line.marks.any { it.kind == MarkdownMarkKind.SIGN && at in it.start + 1 until it.end }
        return if (whole) null else pair(at)
    }

    /** The signs around the cursor that no letter has come between yet. */
    private fun waiting(place: Int): MarkdownEdit? {
        val closes = marks.any { it.kind == MarkdownMarkKind.SIGN && it.start < place && place <= it.end }
        if (!closes) {
            val stars = waitingStars(place, body, source.length)
                ?: enclosingInner(place)?.let { waitingStars(place, it.first, it.last) }
            if (stars != null) {
                val holds = if (size == 1) stars % 2 == 1 else stars >= 2
                if (holds) return MarkdownEdit(place - size, place + size, "", place - size, place - size)
                return if (enclosingOf(kind, place) != null) null else pair(place)
            }
        }
        if (removesWaitingPair(place)) return MarkdownEdit(place - size, place + size, "", place - size, place - size)
        return null
    }

    private fun blockAt(place: Int): MarkdownBlock? {
        var low = 0
        var high = blocks.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (blocks[mid].end < place) low = mid + 1 else high = mid
        }
        return blocks.getOrNull(low)?.takeIf { place in it.start..it.end }
    }

    /** Recognizes an empty waiting pair even when it collided with an adjacent or enclosing delimiter. */
    private fun removesWaitingPair(place: Int): Boolean {
        if (place - size < body || place + size > source.length) return false
        if ((place - size until place + size).any { source[it] != '*' }) return false
        val block = blockAt(place) ?: return false
        if (block.kind == MarkdownKind.RULE || block.kind == MarkdownKind.CODE) return false
        val winStart = maxOf(body, if (block.start == 0) 0 else source.lastIndexOf('\n', block.start - 1) + 1)
        val lineEnd = source.indexOf('\n', block.end).let { if (it < 0) source.length else it }
        val winEnd = if (lineEnd > block.end && source[lineEnd - 1] == '\r') lineEnd - 1 else lineEnd
        if (place - size < winStart || place + size > winEnd) return false
        val beforeStars = block.runs.sumOf { run -> run.text.count { it == '*' } }
        val afterText = source.substring(winStart, place - size) + source.substring(place + size, winEnd)
        val afterBlocks = MarkdownReader(textLinks(afterText), mapped = false).read(afterText)
        val afterStars = afterBlocks.sumOf { after -> after.runs.sumOf { run -> run.text.count { it == '*' } } }
        return beforeStars - afterStars == 2 * size
    }

    /** New signs with the cursor between them. */
    private fun pair(place: Int) = "*".repeat(size).let { MarkdownEdit(place, place, it + it, place + size, place + size) }

    /** Blank lines of a block of code have no mark, so its fences are counted. */
    private fun inCode(place: Int) =
        marks.count { it.kind == MarkdownMarkKind.CODE_BLOCK && it.start <= place && signs[it.start] == it.end } % 2 == 1

    /** The lines of the text that the places touch, without blocks of code. */
    private fun lines(start: Int, end: Int): List<Line> = buildList {
        var at = if (start == 0) 0 else source.lastIndexOf('\n', start - 1) + 1
        val bomOnly = body == 1 && source.startsWith('\uFEFF')
        while (at <= end) {
            val next = source.indexOf('\n', at).let { if (it < 0) source.length else it }
            val lineStart = if (at == 0 && bomOnly) body else at
            if (lineStart >= body) line(lineStart, if (next > lineStart && source[next - 1] == '\r') next - 1 else next)?.let(::add)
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

    private fun cleared(start: Int, end: Int): List<Change> {
        val len = size
        return buildList {
            forEachSpan(start, end) {
                if (it.kind == kind) {
                    add(Change(it.start, it.start + len, ""))
                    add(Change(it.end - len, it.end, ""))
                }
            }
        }
    }

    /** Signs around every target range, widened to keep inline code and links whole and merged when they overlap. */
    private fun signed(targets: List<Words>): List<Change> {
        val widened = targets.map { widen(it.start, it.end) }.sortedBy { it.first }
        val mergedRanges = mutableListOf<IntRange>()
        for (range in widened) {
            val last = mergedRanges.lastOrNull()
            if (last != null && range.first <= last.last) {
                mergedRanges[mergedRanges.lastIndex] = last.first..maxOf(last.last, range.last)
            } else {
                mergedRanges += range
            }
        }
        return mergedRanges.flatMap { signRange(it.first, it.last) }
    }

    private fun widen(initialStart: Int, initialEnd: Int): IntRange {
        var start = initialStart
        var end = initialEnd
        do {
            val oldStart = start
            val oldEnd = end
            forEachSpan(start, end) {
                if ((it.start < start || end < it.end) && !holds(it, start, end)) {
                    start = minOf(start, it.start)
                    end = maxOf(end, it.end)
                }
            }
        } while (start != oldStart || end != oldEnd)
        return start..end
    }

    private fun signRange(start: Int, end: Int): List<Change> {
        val old = cleared(start, end)
        val window = validationWindow(start, end, old)
        val expected = expectedSaid(window)
        for (sign in listOf("*", "_")) {
            val pair = sign.repeat(size)
            val changes = old + Change(start, start, pair) + Change(end, end, pair)
            if (changes.any { it.at < window.first || it.end > window.last + 1 }) continue
            val text = applied(changes, window.first, window.last + 1)
            val from = place(changes, start, false) - window.first
            val to = place(changes, end, true) - window.first
            val checkMarks = mutableListOf<MarkdownMark>()
            val afterBlocks = MarkdownReader(textLinks(text), checkMarks, mapped = false).read(text)
            if (saidBlocks(afterBlocks) == expected && covers(text, checkMarks, from, to)) return changes
        }
        return emptyList()
    }

    private fun expectedSaid(window: IntRange): List<Pair<MarkdownKind, List<MarkdownRun>>> {
        val winStart = window.first
        val winEnd = window.last + 1
        var low = 0
        var high = blocks.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (blocks[mid].end <= winStart) low = mid + 1 else high = mid
        }
        if (low < blocks.size && blocks[low].start < winStart) {
            val slice = source.substring(winStart, winEnd)
            return saidBlocks(MarkdownReader(textLinks(slice), mapped = false).read(slice))
        }
        val sliceBlocks = mutableListOf<MarkdownBlock>()
        var i = low
        while (i < blocks.size && blocks[i].start < winEnd) {
            if (blocks[i].end > winEnd) {
                val slice = source.substring(winStart, winEnd)
                return saidBlocks(MarkdownReader(textLinks(slice), mapped = false).read(slice))
            }
            sliceBlocks += blocks[i]
            i++
        }
        return saidBlocks(sliceBlocks)
    }

    private fun validationWindow(start: Int, end: Int, old: List<Change>): IntRange {
        var minPos = minOf(start, old.minOfOrNull { it.at } ?: start)
        var maxPos = maxOf(end, old.maxOfOrNull { it.end } ?: end)
        forEachSpan(start, end) { span ->
            if (span.start <= start && end <= span.end) {
                minPos = minOf(minPos, span.start)
                maxPos = maxOf(maxPos, span.end)
            }
        }
        val winStart = maxOf(body, if (minPos == 0) 0 else source.lastIndexOf('\n', minPos - 1) + 1)
        val lineEnd = source.indexOf('\n', maxPos).let { if (it < 0) source.length else it }
        val winEnd = if (lineEnd > maxPos && source[lineEnd - 1] == '\r') lineEnd - 1 else lineEnd
        return winStart until winEnd
    }

    /** The words are only a part of what the span holds, so new signs fit between its own. */
    private fun holds(span: InlineSpan, start: Int, end: Int): Boolean {
        if (span.kind in ATOMS || span.kind == kind) return false
        return start >= span.innerStart && end <= span.innerEnd
    }

    private fun saidBlocks(blocks: List<MarkdownBlock>) = blocks.map { block ->
        block.kind to merged(
            block.runs.map {
                if (kind == MarkdownMarkKind.STRONG) it.copy(strong = false) else it.copy(emphasis = false)
            },
        )
    }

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
