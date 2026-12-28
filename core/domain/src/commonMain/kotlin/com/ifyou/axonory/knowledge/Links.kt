package com.ifyou.axonory.knowledge

import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.nfc
import kotlin.native.HiddenFromObjC

/** A wiki link names a file anywhere in the vault. A Markdown link gives the way to it from the folder of its own note. */
public enum class LinkForm { WIKI, MARKDOWN }

/** The target is what the file says, without the heading behind it. An alias is only shown and never leads anywhere. */
public data class NoteLink(
    val target: String,
    val alias: String?,
    val form: LinkForm = LinkForm.WIKI,
    /** The place shows the file instead of its name. */
    val embed: Boolean = false,
)

/** A note or an attachment of the registry. The id stays when the file gets another path. */
public data class FileRef(val id: String, val path: String)

public enum class Resolution { FOUND, MISSING, AMBIGUOUS }
public data class LinkResult(val candidates: List<FileRef>) {
    public val resolution: Resolution = when (candidates.size) {
        0 -> Resolution.MISSING
        1 -> Resolution.FOUND
        else -> Resolution.AMBIGUOUS
    }

    /** Null as long as anybody would have to guess. */
    public val found: FileRef? get() = candidates.singleOrNull()
}

private const val NOTE = ".md"

/** These end a wiki link or its target, so a name with one of them cannot be written there. */
private const val WIKI_SIGNS = "[]|#"

/** These end a Markdown target or mean something else in it. */
private const val MARKDOWN_SIGNS = " ()<>%#?\\\":&"

private fun fileKey(path: String) = nfc(path).lowercase()
private fun String.isNote() = endsWith(NOTE, ignoreCase = true)

/** Follows . and .. from a folder. Null when the way leaves the vault. */
private fun walk(folder: String, way: String): String? {
    val steps = folder.split('/').filterTo(mutableListOf()) { it.isNotEmpty() }
    for (step in way.split('/')) {
        when (step) {
            "", "." -> Unit
            ".." -> if (steps.isEmpty()) return null else steps.removeAt(steps.lastIndex)
            else -> steps += step
        }
    }
    return steps.joinToString("/")
}

/** The way that walk goes from the folder to the path. */
private fun way(folder: String, path: String): String {
    val from = folder.split('/').filter { it.isNotEmpty() }
    val to = path.split('/')
    val common = from.zip(to.dropLast(1)).takeWhile { (a, b) -> a == b }.size
    return (List(from.size - common) { ".." } + to.drop(common)).joinToString("/")
}

private fun hex(text: String, at: Int): Int? = text.getOrNull(at)?.digitToIntOrNull(16)

/** What a Markdown target says. Signs that are no valid escape stay as they are. */
@HiddenFromObjC
public fun decodedTarget(target: String): String {
    if ('%' !in target && '\\' !in target) return target
    val bytes = mutableListOf<Byte>()
    var i = 0
    while (i < target.length) {
        val high = if (target[i] == '%') hex(target, i + 1) else null
        val low = if (high == null) null else hex(target, i + 2)
        if (high != null && low != null) {
            bytes += (high * 16 + low).toByte()
            i += 3
            continue
        }
        if (target[i] == '\\' && i + 1 < target.length && !target[i + 1].isLetterOrDigit()) i++
        val size = if (target[i].isHighSurrogate() && i + 1 < target.length) 2 else 1
        bytes += target.substring(i, i + size).encodeToByteArray().asList()
        i += size
    }
    return runCatching { bytes.toByteArray().decodeToString(throwOnInvalidSequence = true) }.getOrDefault(target)
}

private fun encoded(path: String) = buildString {
    for (sign in path) {
        if (sign in MARKDOWN_SIGNS) append('%').append(sign.code.toString(16).uppercase().padStart(2, '0')) else append(sign)
    }
}

/** Where the links of one state of the vault lead. Worked out from the notes on request and kept nowhere, so it is never out of date:
 * another state of the vault has an index of its own. The rules are in docs/adr/0005-knowledge-contracts.md. */
@HiddenFromObjC
public class LinkIndex(private val index: KnowledgeIndex, attachments: List<FileRef>) {
    private val files = index.notes.values.map { FileRef(it.version.noteId, it.path) } + attachments
    private val byPath = files.groupBy { fileKey(it.path) }
    private val byName = files.groupBy { fileKey(it.path.substringAfterLast('/')) }

    /** The path that the link says, whether or not there is a file. Null when it says only a name or leaves the vault. */
    public fun place(link: NoteLink, from: String): String? {
        val markdown = link.form == LinkForm.MARKDOWN
        if (!markdown && '/' !in link.target) return null
        val way = if (markdown) decodedTarget(link.target) else link.target
        val near = if (markdown) !way.startsWith('/') else way.startsWith("./") || way.startsWith("../")
        return walk(if (near) Paths.parent(from) else "", way)
    }

    /** What the link of a note at this path leads to. Several candidates come by their paths, and none of them is preferred. */
    public fun resolve(link: NoteLink, from: String): LinkResult {
        if (link.form == LinkForm.WIKI && '/' !in link.target) return LinkResult(wiki(byName, link.target))
        val place = place(link, from) ?: return LinkResult(emptyList())
        return LinkResult(if (link.form == LinkForm.WIKI) wiki(byPath, place) else byPath[fileKey(place)].orEmpty())
    }

    /** The ending of a note may be left out, that of an attachment never. */
    private fun wiki(known: Map<String, List<FileRef>>, target: String): List<FileRef> {
        val exact = known[fileKey(target)].orEmpty()
        val found = if (target.isNote()) exact else exact + known[fileKey(target + NOTE)].orEmpty()
        return found.sortedBy { it.path }
    }

    /** Another target for the link of a note at this path, so that it leads to the file. It stays as short as it was, if that is enough.
     * A steady one does not depend on the folder of the note. Null when the link cannot name the file. */
    public fun target(link: NoteLink, from: String, to: FileRef, steady: Boolean = false): String? {
        val options = if (link.form == LinkForm.MARKDOWN) {
            val root = "/" + encoded(to.path)
            listOf(if (steady || link.target.startsWith('/')) root else encoded(way(Paths.parent(from), to.path)))
        } else {
            val path = if (to.path.isNote() && !link.target.isNote()) to.path.dropLast(NOTE.length) else to.path
            // Blanks at the ends are not a part of a target either.
            if (path.any { it in WIKI_SIGNS } || path != path.trim()) return null
            val root = if ('/' in path && !link.target.startsWith('/')) "" else "/"
            val full = listOf(root + path, root + to.path)
            if ('/' in link.target) full else listOf(path.substringAfterLast('/')) + full
        }
        return options.firstOrNull { resolve(link.copy(target = it), from).found?.id == to.id }
    }

    private val incoming by lazy {
        val result = HashMap<String, MutableList<KnowledgeNote>>()
        for (note in index.notes.values) {
            for (link in note.links) {
                val file = resolve(link, note.path).found ?: continue
                val known = result.getOrPut(file.id, ::mutableListOf)
                if (file.id != note.version.noteId && known.lastOrNull() !== note) known += note
            }
        }
        result
    }

    /** Other notes with a link that leads to this file and to no other, by their paths. */
    public fun backlinks(id: String): List<KnowledgeNote> = incoming[id].orEmpty().sortedBy { it.path }
}
