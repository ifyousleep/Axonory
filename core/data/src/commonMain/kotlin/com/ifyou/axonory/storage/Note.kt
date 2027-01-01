package com.ifyou.axonory.storage

import com.ifyou.axonory.notes.bodyStart
import com.ifyou.axonory.vault.DocumentId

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

    /** A header typed into a note without one stays visible after the save. One that only the save has added stays hidden,
     * so the typed text is asked and not the saved one. */
    internal fun reopened(text: String, typed: String = text): Note = Note(text, source || (!header && Note(typed).header))

    fun matches(disk: String): Boolean = original == disk

    /** Unsaved text of a plain file. It can be opened for this file only. */
    fun checkpoint(id: DocumentId, draft: String): String = draft(id, draft).data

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

class EditingSession(val note: Note, val draft: String, val conflict: Boolean, val damagedDraft: Boolean = false) {
    val recovered: Boolean get() = draft != note.body
}

/** Plain files have neither a registry nor dates of ours, so their saved text follows from the draft alone. */
object Recovery {
    /** Null when there is nothing to show. A damaged draft leaves the file readable. */
    fun open(id: DocumentId, disk: String?, checkpoint: String?): EditingSession? {
        fun saved(text: String, damaged: Boolean = false) = Note(text).let { EditingSession(it, it.body, false, damaged) }
        if (checkpoint == null) return disk?.let(::saved)
        val record = CheckpointCodec.decode(checkpoint)?.takeIf { it.binding == CheckpointBinding.Plain(id.vault, id.path) }
            ?: return disk?.let { saved(it, damaged = true) }
        val note = record.note
        // The app may have stopped after replacing Markdown but before deleting the checkpoint.
        if (disk != null && disk == note.render(record.editor.buffer)) return saved(disk)
        return EditingSession(note, record.editor.buffer, disk != record.base)
    }
}
