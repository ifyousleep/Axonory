package com.ifyou.axonory.notes

private const val BLANK = " \t"

/** From this many columns a line is code, unless it goes on with a paragraph. */
private const val CODE = 4
private const val COMMENT = "<!--"
private const val COMMENT_END = "-->"

/** A heading, a rule or the line under a heading belongs neither to the text above nor to the one below. */
private val alone = Regex("""#{1,6}([ \t]|$)|(=+|-+|\*{3,}|_{3,}|([-*_])([ \t]*\3){2,})$""")
private val itemMark = Regex("""([-*+]|\d{1,9}[.)])(?=\s|$)""")

/** The paragraphs of a footnote are indented like code. */
private val footnote = Regex("""\[\^[^\]\s]+]:""")

/** The run that opens a block of code. A backtick behind a run of them makes it inline code. */
private fun fenceMarker(text: String): String? {
    val sign = text.firstOrNull()?.takeIf { it == '`' || it == '~' } ?: return null
    val marker = text.takeWhile { it == sign }
    return marker.takeIf { it.length >= 3 && (sign == '~' || sign !in text.drop(it.length)) }
}

/** The closing run has the same sign, may be longer, and nothing follows it. */
private fun closesFence(marker: String, text: String) = text.length >= marker.length && text.all { it == marker[0] }

/** The place behind a comment that opens here, or -1 when it does not close before the end. */
private fun commentEnd(source: String, open: Int, end: Int): Int {
    val text = source.substring(open, end)
    val short = listOf("<!-->", "<!--->").find(text::startsWith)
    if (short != null) return open + short.length
    val close = text.indexOf(COMMENT_END, COMMENT.length)
    return if (close < 0) -1 else open + close + COMMENT_END.length
}

/** The part of a line behind the marks of its quotes and lists. Blanks are counted in columns, because a tab may fill several. */
private class Cursor(private val source: String, start: Int, end: Int) {
    private val end = (end downTo start + 1).firstOrNull { source[it - 1] !in " \t\r" } ?: start

    /** The next sign that is not blank, and its column. */
    var at = start
        private set
    private var column = 0

    /** Columns up to here belong to the marks. */
    private var used = 0
    val blank get() = at >= end
    val indent get() = column - used
    val rest get() = source.substring(at, maxOf(at, end))

    init {
        skipBlanks()
    }

    private fun skipBlanks() {
        while (at < end && source[at] in BLANK) {
            column += if (source[at] == '\t') CODE - column % CODE else 1
            at++
        }
    }

    fun use(columns: Int) {
        used += columns
    }

    private fun pass(mark: Int) {
        at += mark
        column += mark
        used = column
        skipBlanks()
    }

    fun quote(): Boolean {
        if (blank || indent >= CODE || source[at] != '>') return false
        pass(1)
        if (indent > 0) use(1)
        return true
    }

    /** How far the lines of the item that begins here are indented. Few marks may stand right under a paragraph. */
    fun item(underText: Boolean): Int? {
        val before = indent
        // Only the line: on Android every match copies all of the text that it is given.
        val line = rest
        val note = footnote.matchAt(line, 0)?.value
        if (note != null) {
            pass(note.length)
            return CODE
        }
        val mark = itemMark.matchAt(line, 0)?.value ?: return null
        val empty = at + mark.length >= end
        val number = mark.dropLast(1).toIntOrNull() ?: 1
        if (underText && (empty || number != 1)) return null
        pass(mark.length)
        val blanks = if (empty || indent > CODE) 1 else indent
        if (!empty) use(blanks)
        return before + mark.length + blanks
    }
}

/** Finds the parts of a text that Markdown shows as they are: blocks of code, inline code and comments.
 * Inline code and a comment inside a paragraph may go on in the next line but never leave their block. */
private class LiteralFinder(private val source: String, private var block: Int) {
    val ranges = mutableListOf<IntRange>()

    /** Quotes and items around the current line, from the outside. An item is told by the indent of its lines. */
    private val around = mutableListOf<Int>()
    private var fence: String? = null
    private var comment = false

    /** The next line may go on with a paragraph, whatever its indent and even without the marks of its quote. */
    private var paragraph = false

    /** The last line was only the mark of an item. A blank line after it ends the item. */
    private var bare = false

    fun line(start: Int, end: Int, next: Int) {
        val cursor = Cursor(source, start, end)
        var kept = 0
        while (kept < around.size && goesOn(around[kept], cursor)) kept++
        if (fence != null || comment) {
            if (kept == around.size) {
                literal(cursor, start, end, next)
                return
            }
            // The quote or the item is over, and the code in it, too.
            closeLiteral(start - 1, start)
        }
        text(cursor, kept, start, end, next)
    }

    private fun goesOn(width: Int, cursor: Cursor): Boolean {
        if (width == QUOTE) return cursor.quote()
        if (cursor.blank) return true
        if (cursor.indent < width) return false
        cursor.use(width)
        return true
    }

    /** A line of an open block of code or of an open comment. */
    private fun literal(cursor: Cursor, start: Int, end: Int, next: Int) {
        val marker = fence
        if (marker != null) {
            if (cursor.indent < CODE && closesFence(marker, cursor.rest)) closeLiteral(end - 1, next)
            return
        }
        val close = source.substring(start, end).indexOf(COMMENT_END)
        if (close >= 0) endComment(start + close + COMMENT_END.length, end, next)
    }

    private fun closeLiteral(last: Int, next: Int) {
        ranges += block..last
        fence = null
        comment = false
        block = next
    }

    /** The rest of the line is text again. */
    private fun endComment(behind: Int, end: Int, next: Int) {
        closeLiteral(behind - 1, behind)
        endBlock(end, next)
    }

    private fun leave(kept: Int) {
        while (around.size > kept) around.removeAt(around.lastIndex)
    }

    private fun text(cursor: Cursor, kept: Int, start: Int, end: Int, next: Int) {
        val opened = open(cursor, kept)
        if (opened) {
            endBlock(start, start)
            paragraph = false
        } else if (!paragraph || cursor.blank) {
            leave(if (bare && cursor.blank) minOf(kept, around.size - 1) else kept)
        }
        bare = opened && cursor.blank && around.last() != QUOTE
        if (cursor.blank) {
            endBlock(start, next)
            paragraph = false
        } else if (cursor.indent < CODE) {
            leaf(cursor, minOf(kept, around.size), start, end, next)
        } else if (!paragraph) {
            endBlock(start, start)
            closeLiteral(next - 1, next)
        }
    }

    /** Takes the marks of quotes and items that begin in this line. */
    private fun open(cursor: Cursor, kept: Int): Boolean {
        var opened = false
        while (!cursor.blank && cursor.indent < CODE) {
            val width = if (cursor.quote()) {
                QUOTE
            } else {
                val underText = paragraph && !opened && kept == around.size
                if (single(cursor.rest, underText)) break
                cursor.item(underText) ?: break
            }
            if (!opened) leave(kept)
            opened = true
            around += width
        }
        return opened
    }

    /** A line under a heading needs a text above it in the same quote or item. */
    private fun single(text: String, underText: Boolean) = alone.matchesAt(text, 0) && (underText || (text != "-" && text[0] != '='))

    private fun leaf(cursor: Cursor, kept: Int, start: Int, end: Int, next: Int) {
        val text = cursor.rest
        val marker = fenceMarker(text)
        val comments = text.startsWith(COMMENT)
        val plain = !comments && !single(text, paragraph && kept == around.size)
        if (marker == null && plain) {
            // Every row of a table is a block of its own.
            if (text.startsWith('|')) endBlock(start, start)
            paragraph = true
            return
        }
        if (paragraph) leave(kept)
        paragraph = false
        endBlock(start, start)
        if (marker != null) {
            fence = marker
        } else if (comments) {
            comment = true
            val behind = commentEnd(source, cursor.at, end)
            if (behind >= 0) endComment(behind, end, next)
        } else {
            endBlock(end, next)
        }
    }

    private fun endBlock(end: Int, next: Int) {
        inline(block, end)
        block = next
    }

    private fun inline(from: Int, end: Int) {
        var i = from
        // Without an end for one comment there is none for the later ones either.
        var comments = true
        while (i < end) {
            var behind = -1
            if (source[i] == '`') {
                val ticks = i
                while (i < end && source[i] == '`') i++
                behind = closingTicks(i, end, i - ticks)
                if (behind >= 0) ranges += ticks until behind
            } else if (comments && source.startsWith(COMMENT, i)) {
                behind = commentEnd(source, i, end)
                if (behind >= 0) ranges += i until behind else comments = false
                i++
            } else {
                // An escaped sign opens nothing.
                i += if (source[i] == '\\') 2 else 1
            }
            if (behind >= 0) i = behind
        }
    }

    private fun closingTicks(from: Int, end: Int, count: Int): Int {
        var j = from
        while (j < end) {
            val start = j
            while (j < end && source[j] == '`') j++
            if (j - start == count) return j
            if (j == start) j++
        }
        return -1
    }

    fun finish() {
        if (fence != null || comment) ranges += block..source.length else endBlock(source.length, source.length)
    }

    private companion object {
        const val QUOTE = 0
    }
}

/** Places of a text that are shown as they are. They stand in their order and do not overlap. */
internal class LiteralText(private val ranges: List<IntRange>) {
    operator fun contains(place: Int) = ranges.binarySearch {
        if (it.last < place) {
            -1
        } else if (it.first > place) {
            1
        } else {
            0
        }
    } >= 0
}

private val signs = listOf("`", "~~~", COMMENT, "\t", " ".repeat(CODE))

internal fun literalText(source: String, start: Int): LiteralText {
    // Most notes have nothing of this kind.
    if (signs.none { source.indexOf(it, start) >= 0 }) return LiteralText(emptyList())
    val finder = LiteralFinder(source, start)
    var offset = start
    while (offset < source.length) {
        val end = source.indexOf('\n', offset).let { if (it < 0) source.length else it }
        val next = minOf(end + 1, source.length)
        finder.line(offset, end, next)
        offset = next
    }
    finder.finish()
    return LiteralText(finder.ranges)
}
