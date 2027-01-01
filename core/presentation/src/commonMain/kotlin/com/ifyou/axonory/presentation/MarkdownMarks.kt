package com.ifyou.axonory.presentation

import com.ifyou.axonory.notes.textLinks
import com.ifyou.axonory.views.MarkdownLink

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

/** The whole link controls expansion. Only its label can be activated, one line at a time. */
internal class WebSpan(val link: MarkdownLink, val start: Int, val end: Int, val labelStart: Int, val labelEnd: Int)

/** A part of the source from [start] until [end], together with its signs. [level] belongs to a heading and [done] to a check. */
data class MarkdownMark(val kind: MarkdownMarkKind, val start: Int, val end: Int, val level: Int = 0, val done: Boolean = false) {
    /**
     * What a sign belongs to: the words between two signs, the line of a heading or a quote, a whole block of code.
     * Marks that look the same are equal whatever they belong to.
     */
    var from: Int = NOWHERE
        private set
    var to: Int = NOWHERE
        private set

    /** An editor may show the words without this sign, and a bullet, a check or a rule as the page does. */
    val hides: Boolean get() = from != NOWHERE

    /** The sign is out of the way while the selection from [first] until [last] does not touch what it belongs to. */
    fun hidden(first: Int, last: Int): Boolean = hides && (last < from || first > to)

    internal fun of(from: Int, to: Int) = apply {
        this.from = from
        this.to = to
    }

    private var span: WebSpan? = null

    /** A line containing only brackets or the destination has no clickable range. */
    internal fun bind(link: WebSpan) {
        if (start < link.labelEnd && link.labelStart < end) span = link
    }

    val web: MarkdownLink? get() = span?.link
    val labelStart: Int get() = span?.let { maxOf(start, it.labelStart) } ?: NOWHERE
    val labelEnd: Int get() = span?.let { minOf(end, it.labelEnd) } ?: NOWHERE
    val webStart: Int get() = span?.start ?: NOWHERE
    val webEnd: Int get() = span?.end ?: NOWHERE

    private companion object {
        const val NOWHERE = -1
    }
}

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
