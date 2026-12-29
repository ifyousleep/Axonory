package com.ifyou.axonory.presentation

import com.ifyou.axonory.notes.textLinks

/** What a part of the source is. */
enum class MarkdownMarkKind {
    HEADING,
    QUOTE,
    CODE_BLOCK,
    RULE,

    /** Only what stands before an item, and the brackets of a check. */
    BULLET,
    NUMBER,
    CHECK,
    LINK,
    STRONG,
    EMPHASIS,
    STRUCK,
    CODE,

    /** What the page leaves out: the signs around a text, the target of a link, the backslash of an escape. */
    SIGN,
}

/** A part of the source from [start] until [end], together with its signs. [level] belongs to a heading and [done] to a check. */
data class MarkdownMark(val kind: MarkdownMarkKind, val start: Int, val end: Int, val level: Int = 0, val done: Boolean = false)

/** Runs for every mark of a long text, so it compares without boxes. */
private val order = Comparator<MarkdownMark> { a, b ->
    when {
        a.start != b.start -> a.start.compareTo(b.start)
        a.end != b.end -> b.end.compareTo(a.end)
        else -> a.kind.compareTo(b.kind)
    }
}

/**
 * The places of everything that [markdown] knows, for an editor that shows the source. Both come from one reading, so the
 * editor and the page never disagree about what is bold or a link.
 *
 * A mark never leaves its line: what goes on in the next one has a mark there, too. Marks stand in the order of their
 * beginnings, and an outer one comes before those inside of it. The text before [start], such as a header, has none.
 */
internal class EditReading(val marks: List<MarkdownMark>, val spans: List<InlineSpan>, val blocks: List<MarkdownBlock>)

internal fun readForEdit(source: String, start: Int = 0): EditReading {
    val marks = mutableListOf<MarkdownMark>()
    val spans = mutableListOf<InlineSpan>()
    val blocks = MarkdownReader(textLinks(source, start), marks, spans, mapped = false).read(source, start)
    marks.sortWith(order)
    return EditReading(marks, spans, blocks)
}

fun markdownMarks(source: String, start: Int = 0): List<MarkdownMark> {
    val marks = mutableListOf<MarkdownMark>()
    MarkdownReader(textLinks(source, start), marks, mapped = false).read(source, start)
    marks.sortWith(order)
    return marks
}
