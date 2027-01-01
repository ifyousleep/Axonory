package com.ifyou.axonory.storage

import com.ifyou.axonory.notes.Document
import com.ifyou.axonory.notes.OpenNotice
import com.ifyou.axonory.notes.Outcome
import com.ifyou.axonory.notes.SaveReply
import com.ifyou.axonory.vault.DocumentId
import com.ifyou.axonory.vault.Paths

/** Plain files without identity and history, such as the bundled notes. */
interface Vault {
    val identity: String
    fun persist(id: DocumentId, data: String?): Boolean
    fun replace(id: DocumentId, base: Note, text: String): SaveResult

    /** Create exclusively and return the actual sibling name after verifying its contents. */
    fun createCopy(id: DocumentId, text: String, conflict: Boolean): String?
}

/** A note of such files. A conflict never replaces the file, the text goes to a copy beside it. */
class StoredDocument private constructor(
    private val store: Vault,
    override val id: DocumentId,
    private val note: Note,
    override val initial: String,
    override val notice: OpenNotice?,
) : Document {
    override val version get() = null
    override val body = note.body
    override val source = note.source
    override val conflict get() = false
    override val missing get() = false
    override val hasDraft get() = false

    override fun describe() = null

    /** A text that no draft can hold is not kept, and the one that was kept before stays. */
    override fun checkpoint(value: String): Boolean {
        val data = if (value == body) null else runCatching { note.checkpoint(id, value) }.getOrNull() ?: return false
        return store.persist(id, data)
    }

    override fun save(value: String): Outcome {
        if (value == body) return Outcome(this, SaveReply.UNCHANGED, false)
        if (!checkpoint(value)) {
            return Outcome(
                this,
                SaveReply.DRAFT_FAILED,
                false,
                drafted = false,
            )
        }
        val text = note.render(value)
        val result = store.replace(id, note, text)
        val conflict = result == SaveResult.CONFLICT
        val target = when (result) {
            SaveResult.SAVED -> id

            SaveResult.FAILED -> return Outcome(this, SaveReply.NOT_WRITTEN, false)

            SaveResult.CONFLICT, SaveResult.COPY_ONLY -> {
                val name = store.createCopy(id, text, conflict)
                val copy = name?.takeIf(Paths::validName)?.let {
                    Paths.document(id.vault, Paths.child(id.folder, it))
                }
                if (copy == null || copy.path.equals(id.path, ignoreCase = true)) {
                    return Outcome(
                        this,
                        if (conflict) SaveReply.CONFLICT_COPY_UNCONFIRMED else SaveReply.COPY_UNCONFIRMED,
                        false,
                    )
                }
                copy
            }
        }
        val saved = note.reopened(text)
        val reply = when {
            conflict -> SaveReply.CONFLICT_COPY
            target != id -> SaveReply.COPY_ONLY
            else -> SaveReply.SAVED
        }
        return Outcome(StoredDocument(store, target, saved, saved.body, null), reply, true, draftLeft = !store.persist(id, null))
    }

    override fun discard(): Outcome {
        if (!store.persist(id, null)) return Outcome(this, SaveReply.NOT_DISCARDED, false)
        return Outcome(StoredDocument(store, id, note, note.body, null), SaveReply.DISCARDED, true)
    }

    override fun acceptDisk() = Outcome(this, SaveReply.UNSUPPORTED, false)
    override fun saveCopy(value: String): Outcome {
        checkpoint(value)
        return acceptDisk()
    }

    companion object {
        fun open(store: Vault, id: DocumentId, disk: String?, data: String?): StoredDocument? {
            if (id.vault != store.identity) return null
            val loaded = Recovery.open(id, disk, data) ?: return null
            if (loaded.damagedDraft) return null // preserve unreadable checkpoint
            val notice = when {
                loaded.conflict -> OpenNotice.CONFLICT_COPY
                loaded.recovered -> OpenNotice.DRAFT_RESTORED
                data != null && !store.persist(id, null) -> OpenNotice.DRAFT_LEFT
                else -> null
            }
            return StoredDocument(store, id, loaded.note, loaded.draft, notice)
        }
    }
}
