package com.ifyou.axonory.vault

enum class SaveResult { SAVED, CONFLICT, FAILED, COPY_ONLY }

interface NoteFile {
    /** Stage text, verify the current UTF-8 contents against base, then replace atomically. */
    fun replace(base: Note, text: String): SaveResult
}

/** One editing session. Only a successful replacement advances the snapshot. */
class Note(private var original: String) {
    private var prefix = original.take(bodyStart(original))
    private val crlf = (original.substring(prefix.length).takeIf { '\n' in it } ?: prefix).let {
        "\r\n" in it && '\n' !in it.replace("\r\n", "")
    }

    val body: String
        get() = original.substring(prefix.length).let {
            if (crlf) it.replace("\r\n", "\n") else it
        }

    fun matches(disk: String): Boolean = original == disk

    fun checkpoint(draft: String): String =
        "SB1 ${original.length} ${draft.length}\n$original$draft"

    fun render(draft: String): String {
        // A header-only file may end directly after its closing delimiter.
        val header = if (draft.isNotEmpty() && prefix.length > 1 && !prefix.endsWith('\n')) {
            prefix + if (crlf) "\r\n" else "\n"
        } else prefix
        return header + if (crlf) draft.replace("\r\n", "\n").replace("\n", "\r\n") else draft
    }

    fun save(draft: String, file: NoteFile): SaveResult {
        val text = render(draft)
        val result = file.replace(this, text)
        if (result == SaveResult.SAVED) {
            prefix = text.take(bodyStart(text))
            original = text
        }
        return result
    }
}

// Treat the header as opaque text, preserving comments, unknown keys and line endings.
private fun bodyStart(text: String): Int {
    val start = if (text.startsWith('\uFEFF')) 1 else 0
    var offset = start
    while (offset < text.length) {
        val end = text.indexOf('\n', offset).let { if (it < 0) text.length else it }
        val line = text.substring(offset, end).trimEnd()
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

class EditingSession(
    val note: Note,
    val draft: String,
    val conflict: Boolean,
    val damagedDraft: Boolean = false
) {
    val recovered: Boolean get() = draft != note.body
}

// Lengths count Kotlin UTF-16 code units. Only the core interprets this private format.
object Recovery {
    fun open(disk: String?, checkpoint: String?): EditingSession? {
        if (checkpoint == null) {
            val note = Note(disk ?: return null)
            return EditingSession(note, note.body, false)
        }
        val session = decode(disk, checkpoint)
        if (session != null || disk == null) return session
        val note = Note(disk)
        return EditingSession(note, note.body, false, damagedDraft = true)
    }

    private fun decode(disk: String?, checkpoint: String): EditingSession? {
        val fields = checkpoint.substringBefore('\n').split(' ')
        if (fields.size != 3 || fields.first() != "SB1") return null
        val size = fields[1].toIntOrNull() ?: return null
        val draftSize = fields[2].toIntOrNull() ?: return null
        val content = checkpoint.substringAfter('\n', "")
        if ('\n' !in checkpoint || size !in 0..content.length || content.length - size != draftSize) return null
        if (size in 1 until content.length && content[size].isLowSurrogate()) return null
        val base = Note(content.take(size))
        val draft = content.drop(size)
        // The app may have stopped after replacing Markdown but before deleting the checkpoint.
        if (disk != null && disk == base.render(draft)) return open(disk, null)
        return EditingSession(base, draft, disk == null || !base.matches(disk))
    }
}
