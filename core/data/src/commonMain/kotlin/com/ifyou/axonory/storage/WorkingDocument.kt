package com.ifyou.axonory.storage

import com.ifyou.axonory.notes.Document
import com.ifyou.axonory.notes.OpenNotice
import com.ifyou.axonory.notes.Outcome
import com.ifyou.axonory.notes.SaveReply
import com.ifyou.axonory.notes.VaultResult
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.vault.Version
import kotlin.concurrent.Volatile

/** A note of a working vault, tied to the revision it was read from. */
internal class WorkingDocument(
    binding: Binding,
    note: Note,
    override val initial: String,
    override val notice: OpenNotice?,
    conflict: Boolean,
    missing: Boolean = false,
) : Document {
    /** The window reads the document while the worker changes it, so what belongs together is replaced at once. */
    private data class State(val binding: Binding, val note: Note, val conflict: Boolean, val missing: Boolean) {
        // During a conflict the draft may hold the only copy of the registered text, so never drop it.
        fun payload(value: String) = if (value == note.body && (!conflict || binding.data == null)) null else note.checkpoint(value)
    }

    @Volatile private var state = State(binding, note, conflict, missing)

    /** The text of a save that has failed. Used on the worker only. */
    private var unconfirmed: String? = null

    override val id = binding.version.address
    override val version get() = state.binding.version
    override val conflict get() = state.conflict
    override val missing get() = state.missing
    override val hasDraft get() = state.binding.data != null
    override val body get() = state.note.body
    override val source get() = state.note.source
    val registered get() = state.note.registered

    override fun describe() = state.let { if (it.conflict) null else describe(it.binding.version, it.note.registered) }

    override fun finished(value: String): Boolean {
        val now = state
        if (now.conflict || value == now.note.body) return false
        val issue = describe(now.binding.version, now.note.render(value)).issue
        return issue == null || issue == describe(now.binding.version, now.note.registered).issue
    }

    override fun checkpoint(value: String) = store(value) || ((advance() || diverge()) && store(value))

    private fun store(value: String): Boolean {
        val now = state
        state = now.copy(binding = now.binding.checkpoint(now.payload(value)) ?: return false)
        return true
    }

    /** The file was edited outside and read again while this session was open. Its text continues as a conflict. */
    private fun diverge(): Boolean {
        val now = state
        if (now.binding.data != null) return false
        val revisions = now.binding.revisions
        val version = revisions.superseded(now.binding.version) ?: return false
        state = now.copy(binding = Binding(revisions, version, null), conflict = true)
        return true
    }

    /** A save may publish the text and then fail. Recovery finishes it under a new revision; follow that revision. */
    private fun advance(): Boolean {
        val now = state
        val text = now.note.render(unconfirmed ?: return false)
        val fresh = now.binding.revisions.published(now.binding.version, now.note, text, now.binding.data ?: return false)
            .session?.state ?: return false
        state = now.copy(binding = fresh.binding, note = fresh.note)
        unconfirmed = null
        return true
    }

    override fun save(value: String): Outcome {
        if (value == body) return Outcome(this, if (conflict) SaveReply.CONFLICT else SaveReply.UNCHANGED, false)
        if (!checkpoint(value)) {
            return Outcome(
                this,
                SaveReply.DRAFT_FAILED,
                false,
                drafted = false,
            )
        }
        val now = state
        val (binding, note) = now
        // The way there may have finished an earlier save of the same text.
        if (value == note.body) return Outcome(WorkingDocument(binding, note, note.body, null, false), SaveReply.SAVED, true)
        val text = note.render(value)
        if (text.encodeToByteArray().size > NOTE_LIMIT) return Outcome(this, SaveReply.TOO_LARGE, false)
        val result = binding.revisions.update(binding.version, note, text, requireNotNull(binding.data))
        if (result.status != Status.OK) unconfirmed = value
        if (result.status == Status.CONFLICT) {
            binding.revisions.disk(binding.version)?.let { disk ->
                if (disk.text?.let(note::matches) != true) state = now.copy(conflict = true, missing = disk.text == null)
            }
        }
        return Outcome(
            result.document ?: this,
            when (result.status) {
                Status.OK -> SaveReply.SAVED
                Status.CONFLICT -> if (conflict) SaveReply.CONFLICT else SaveReply.REJECTED
                Status.ACCESS -> SaveReply.NO_ACCESS
                Status.FAILED -> SaveReply.UNCONFIRMED
            },
            result.status == Status.OK,
            result.status,
        )
    }

    override fun acceptDisk(): Outcome {
        val result = adopt()
        if (result.status != Status.OK) return Outcome(this, SaveReply.NOT_ADOPTED, false, result.status)
        val document = result.document
            ?: return Outcome(this, SaveReply.REMOVED, true, removed = true)
        return Outcome(document, SaveReply.ADOPTED, true)
    }

    private fun adopt() = state.binding.let { it.revisions.adopt(it.version, it.data) }

    /** The draft also remembers the text it was made from. So it only goes when that text is still in the file.
     * Another program may write in the meantime, so the file is compared again before the last copy of the draft goes. */
    override fun discard(): Outcome {
        if (conflict) return Outcome(this, SaveReply.CONFLICT, false)
        // The registry does not know the version when an unconfirmed save was finished after all.
        val disk = disk() ?: (if (advance()) disk() else null) ?: return Outcome(this, SaveReply.NOT_DISCARDED, false)
        if (differs(disk)) return Outcome(this, SaveReply.CONFLICT, false)
        val (binding, note) = state
        val draft = binding.data
        val gone = draft == null || binding.revisions.giveUp(binding.version, draft) { disk()?.let(::differs) == false }
        if (!gone) {
            val kept = binding.checkpoint(draft) != null
            val reply = if (!kept) {
                SaveReply.DRAFT_FAILED
            } else if (conflict) {
                SaveReply.CONFLICT
            } else {
                SaveReply.NOT_DISCARDED
            }
            return Outcome(this, reply, false, drafted = kept)
        }
        val clean = Binding(binding.revisions, binding.version, null)
        state = state.copy(binding = clean)
        return Outcome(WorkingDocument(clean, note, note.body, null, false), SaveReply.DISCARDED, true)
    }

    /** Whether the file has another text than this session was made from. That is a conflict from now on. */
    private fun differs(disk: FileValue): Boolean {
        val now = state
        if (disk.text?.let(now.note::matches) == true) return false
        state = now.copy(conflict = true, missing = disk.text == null)
        return true
    }

    private fun disk() = state.binding.let { it.revisions.disk(it.version) }

    override fun saveCopy(value: String): Outcome {
        val rendered = state.note.render(value)
        val size = runCatching { rendered.encodeToByteArray(throwOnInvalidSequence = true).size }.getOrNull()
            ?: return Outcome(this, SaveReply.NOT_COPIED, false)
        if (size > NOTE_LIMIT) return Outcome(this, SaveReply.TOO_LARGE, false)
        val kept = checkpoint(value)
        val copy = state.let { it.binding.revisions.createCopy(id, rendered) }
        val document = copy.document
            ?: return Outcome(
                this,
                SaveReply.NOT_COPIED,
                false,
                copy.status,
                drafted = kept,
            )
        val settled = if (kept) adopt() else null
        return Outcome(
            document,
            when {
                settled?.status != Status.OK -> SaveReply.COPIED_UNSETTLED
                settled.document == null -> SaveReply.COPIED_REMOVED
                else -> SaveReply.COPIED
            },
            true,
        )
    }
}

/** Every document of a working vault is one of these. */
internal val VaultResult.session get() = document as WorkingDocument?

/** The revision that a session continues, and its draft on the disk. */
internal class Binding(val revisions: Revisions, val version: Version, val data: String?) {
    /** Null when the draft was not written. */
    fun checkpoint(value: String?) = if (revisions.checkpoint(version, data, value)) Binding(revisions, version, value) else null
}
