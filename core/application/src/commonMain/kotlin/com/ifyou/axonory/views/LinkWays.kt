package com.ifyou.axonory.views

import com.ifyou.axonory.knowledge.FileRef
import com.ifyou.axonory.knowledge.KnowledgeIndex
import com.ifyou.axonory.knowledge.LinkIndex
import com.ifyou.axonory.knowledge.NoteLink
import com.ifyou.axonory.knowledge.Resolution
import com.ifyou.axonory.knowledge.knowledgeIndex
import com.ifyou.axonory.notes.textLinks

/** Where a link of a text leads, as the text says it. Without a note it stays in the same text.
 * Without a heading, too, it leaves the app. */
data class MarkdownLink(val note: NoteLink?, val heading: String?, private val externalTarget: String? = null) {
    val webUrl = externalTarget?.takeIf { note == null && heading == null }?.let(::webAddress)
}

/** What becomes of a link when somebody follows it. */
enum class LinkState {
    /** Exactly one note, which can be opened. */
    NOTE,

    /** Exactly one file, which the app has nothing to show with. */
    ATTACHMENT,
    MISSING,

    /** Several files, and nobody is going to guess. */
    AMBIGUOUS,

    /** A heading of the same text. */
    SECTION,

    WEB,

    /** Unsupported or invalid destination. */
    EXTERNAL,
}

/** Where a link leads in one state of the vault. */
class LinkWay(
    val state: LinkState,
    /** The id of the only note. */
    val note: String? = null,
    /** All files that the link could mean. */
    val paths: List<String> = emptyList(),
)

private val section = LinkWay(LinkState.SECTION)
private val web = LinkWay(LinkState.WEB)
private val external = LinkWay(LinkState.EXTERNAL)
private val missing = LinkWay(LinkState.MISSING)

/** The ways of all links in a text. What is not known here cannot be opened. */
class LinkWays(private val known: Map<NoteLink, LinkWay>) {
    constructor() : this(emptyMap())

    fun way(link: MarkdownLink): LinkWay = when {
        link.note != null -> known[link.note] ?: missing
        link.heading != null -> section
        link.webUrl != null -> web
        else -> external
    }
}

/** The same in a vault that knows only its files. Their paths stand for the ids. */
fun plainWays(text: String, path: String, files: () -> List<String>): LinkWays {
    val links = textLinks(text).mapNotNull { it.link }.distinct()
    if (links.isEmpty()) return LinkWays()
    val index = LinkIndex(knowledgeIndex(emptyList()), files().map { FileRef(it, it) })
    return LinkWays(
        links.associateWith { link ->
            val result = index.resolve(link, path)
            val state = when (result.resolution) {
                Resolution.FOUND -> LinkState.NOTE
                Resolution.MISSING -> LinkState.MISSING
                Resolution.AMBIGUOUS -> LinkState.AMBIGUOUS
            }
            LinkWay(state, paths = result.candidates.map { it.path })
        },
    )
}

/** Keeps the last index of the files, which takes a moment to build in a large vault. Used on the worker only. */
internal class Pathfinder(private val attachments: () -> List<FileRef>) {
    private class State(val notes: KnowledgeIndex, val files: List<FileRef>) {
        val links = LinkIndex(notes, files)
    }

    private var last: State? = null

    fun ways(notes: KnowledgeIndex, text: String, path: String): LinkWays {
        val links = textLinks(text).mapNotNull { it.link }.distinct()
        if (links.isEmpty()) return LinkWays()
        val files = attachments()
        val state = last?.takeIf { it.notes === notes && it.files == files } ?: State(notes, files).also { last = it }
        return LinkWays(links.associateWith { way(notes, state.links, it, path) })
    }

    private fun way(notes: KnowledgeIndex, index: LinkIndex, link: NoteLink, path: String): LinkWay {
        val result = index.resolve(link, path)
        val note = result.found?.let { notes.get(it.id) }
        val state = when (result.resolution) {
            Resolution.FOUND -> if (note != null) LinkState.NOTE else LinkState.ATTACHMENT
            Resolution.MISSING -> LinkState.MISSING
            Resolution.AMBIGUOUS -> LinkState.AMBIGUOUS
        }
        return LinkWay(state, note?.version?.noteId, result.candidates.map { it.path })
    }
}
