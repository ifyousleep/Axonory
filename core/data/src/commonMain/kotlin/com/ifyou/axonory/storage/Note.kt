package com.ifyou.axonory.storage

enum class SaveResult { SAVED, CONFLICT, FAILED, COPY_ONLY }

interface NoteFile {
    /** Stage text, verify the current UTF-8 contents against base, then replace atomically. */
    fun replace(base: Note, text: String): SaveResult
}

/** One editing session. Only a successful replacement advances the snapshot.
 * In source mode the header is part of the editable text and only a BOM stays hidden. */
class Note(private var original: String, val source: Boolean) {
    constructor(original: String) : this(original, false)

    private var prefix = original.take(hidden(original))
    private var crlf = detectCrlf(original, prefix)

    private fun detectCrlf(text: String, head: String) = (text.substring(head.length).takeIf { '\n' in it } ?: head).let {
        "\r\n" in it && '\n' !in it.replace("\r\n", "")
    }

    val body: String
        get() = original.substring(prefix.length).let {
            if (crlf) it.replace("\r\n", "\n") else it
        }

    internal val header: Boolean get() = prefix.length > 1
    internal val registered get() = original

    private fun hidden(text: String) = if (!source) {
        bodyStart(text)
    } else if (text.startsWith('\uFEFF')) {
        1
    } else {
        0
    }

    /** A header typed into a note without one stays visible after the save. */
    internal fun reopened(text: String): Note = Note(text, source || (!header && Note(text).header))

    fun matches(disk: String): Boolean = original == disk

    fun checkpoint(draft: String): String = "${if (source) "SB2" else "SB1"} ${original.length} ${draft.length}\n$original$draft"

    fun render(draft: String): String {
        // A header-only file may end directly after its closing delimiter.
        val header = if (draft.isNotEmpty() && prefix.length > 1 && !prefix.endsWith('\n')) {
            prefix + if (crlf) "\r\n" else "\n"
        } else {
            prefix
        }
        return header + if (crlf) draft.replace("\r\n", "\n").replace("\n", "\r\n") else draft
    }

    fun save(draft: String, file: NoteFile): SaveResult {
        val text = render(draft)
        val result = file.replace(this, text)
        if (result == SaveResult.SAVED) {
            prefix = text.take(hidden(text))
            original = text
            crlf = detectCrlf(original, prefix)
        }
        return result
    }
}

// Treat the header as opaque text, preserving comments, unknown keys and line endings.
internal fun bodyStart(text: String): Int {
    val start = if (text.startsWith('\uFEFF')) 1 else 0
    var offset = start
    while (offset < text.length) {
        val end = text.indexOf('\n', offset).let { if (it < 0) text.length else it }
        val line = text.substring(offset, end).removeSuffix("\r").trimEnd(' ', '\t')
        val next = minOf(end + 1, text.length)
        if (offset == start) {
            if (line != "---") return start
        } else if (line == "---" || line == "...") {
            return next
        }
        offset = next
    }
    return start
}

class EditingSession(val note: Note, val draft: String, val conflict: Boolean, val damagedDraft: Boolean = false) {
    val recovered: Boolean get() = draft != note.body
}

private val CHECKPOINT_KINDS = setOf("SB1", "SB2")
object Recovery {
    fun open(disk: String?, checkpoint: String?): EditingSession? = open(disk, checkpoint, false)

    /** An unsaved draft keeps the mode it was typed in. Otherwise the requested mode applies. */
    internal fun open(disk: String?, checkpoint: String?, source: Boolean): EditingSession? {
        if (checkpoint == null) {
            val note = Note(disk ?: return null, source)
            return EditingSession(note, note.body, false)
        }
        val session = decode(disk, checkpoint, source)
        if (session != null || disk == null) return session
        val note = Note(disk, source)
        return EditingSession(note, note.body, false, damagedDraft = true)
    }

    private fun decode(disk: String?, checkpoint: String, source: Boolean): EditingSession? {
        val fields = checkpoint.substringBefore('\n').split(' ')
        if (fields.size != 3 || fields.first() !in CHECKPOINT_KINDS) return null
        val size = fields[1].toIntOrNull() ?: return null
        val draftSize = fields[2].toIntOrNull() ?: return null
        val content = checkpoint.substringAfter('\n', "")
        if ('\n' !in checkpoint || size !in 0..content.length || content.length - size != draftSize) return null
        if (size in 1 until content.length && content[size].isLowSurrogate()) return null
        val base = Note(content.take(size), fields.first() == "SB2")
        val draft = content.drop(size)
        // The app may have stopped after replacing Markdown but before deleting the checkpoint.
        if (disk != null && disk == base.render(draft)) return open(disk, null, source)
        return EditingSession(base, draft, disk == null || !base.matches(disk))
    }
}
