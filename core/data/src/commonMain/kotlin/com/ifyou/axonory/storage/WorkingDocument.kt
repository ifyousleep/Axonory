package com.ifyou.axonory.storage

import com.ifyou.axonory.notes.Document
import com.ifyou.axonory.notes.OpenNotice
import com.ifyou.axonory.notes.Outcome
import com.ifyou.axonory.notes.SaveReply
import com.ifyou.axonory.notes.VaultResult
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.vault.Version
import kotlin.concurrent.Volatile
import kotlin.time.Instant

/** A note of a working vault, tied to the revision it was read from. */
internal class WorkingDocument private constructor(
    @Volatile private var state: State,
    override val initial: String,
    override val notice: OpenNotice?,
) : Document {
    /** A note as it is in its file, with no unsaved text. */
    constructor(
        revisions: Revisions,
        version: Version,
        note: Note,
        notice: OpenNotice? = null,
        conflict: Boolean = false,
        missing: Boolean = false,
    ) : this(State(Binding(revisions, version, null), note, version.revision, conflict, missing), note.body, notice)

    /** A note with the unsaved text that was left on the device. */
    constructor(revisions: Revisions, version: Version, draft: Draft, notice: OpenNotice?, conflict: Boolean, missing: Boolean) : this(
        State(Binding(revisions, version, draft), draft.record.note, draft.record.revision, conflict, missing),
        draft.record.editor.buffer,
        notice,
    )

    /** The window reads the document while the worker changes it, so what belongs together is replaced at once.
     * The origin is the revision that the text behind the editor was read from. Former are the dates that the editor showed
     * in the text that this note was saved from, if the save has changed them. */
    internal data class State(
        val binding: Binding,
        val note: Note,
        val origin: String,
        val conflict: Boolean,
        val missing: Boolean,
        val former: DateLines? = null,
        /** A save was finished later, and the editor has not heard of it. All that it hands over still shows the former dates. */
        val unseen: Boolean = false,
        /** The draft has got its date in this way, so the editor shows another one. */
        val carried: Boolean = false,
    ) {
        fun carry(value: String) = if (unseen) note.carried(value, former) else value

        /** This note was saved from the draft of the state before. */
        fun after(before: State, draft: Draft): State {
            if (!note.source) return this
            val lines = if (before.carried) before.former else dateLines(draft.record.editor.buffer)
            return copy(former = lines?.takeIf { it != dateLines(note.body) })
        }

        /** What has to be on the device. With a clock the result of a save is prepared, too, unless the text is too long for a note.
         * The same text keeps the result that it already has: a save that was interrupted is repeated and not made anew. */
        fun draft(value: String, now: (() -> Instant)?): Draft? {
            val kept = binding.draft
            // During a conflict the draft may hold the only copy of the registered text, so never drop it.
            if (value == note.body && (!conflict || kept == null)) return null
            val input = note.input(value)
            val same = kept?.takeIf { it.record.editor == input && it.record.base == note.registered }
            if (same != null && (now == null || same.record.prepared != null)) return same
            val (address, id) = binding.version
            val record = DocumentCheckpoint(CheckpointBinding.Managed(id, address.path, origin), note.registered, input)
            val text = now?.let { note.datedEdit(value, it) }?.takeIf { it.encodeToByteArray().size <= NOTE_LIMIT }
            return Draft(if (text == null) record else record.copy(prepared = PreparedSave(uuid(), text)))
        }
    }

    override val id get() = state.binding.version.address
    override val version get() = state.binding.version
    override val conflict get() = state.conflict
    override val missing get() = state.missing
    override val hasDraft get() = state.binding.draft != null
    override val body get() = state.note.body
    override val source get() = state.note.source
    val registered get() = state.note.registered

    override fun describe() = state.let { if (it.conflict) null else describe(it.binding.version, it.note.registered) }

    override fun finished(value: String): Boolean {
        val now = state
        val text = now.carry(value)
        if (now.conflict || text == now.note.body) return false
        val issue = describe(now.binding.version, now.note.render(text)).issue
        return issue == null || issue == describe(now.binding.version, now.note.registered).issue
    }

    override fun rebase(typed: String) = state.let { it.note.carried(typed, it.former) }

    override fun checkpoint(value: String) = store(value, null)

    private fun store(value: String, now: (() -> Instant)?) = write(value, now) || ((advance() || diverge()) && write(value, now))

    private fun write(value: String, now: (() -> Instant)?): Boolean {
        val before = state
        val text = before.carry(value)
        val binding = runCatching { before.binding.checkpoint(before.draft(text, now)) }.getOrNull() ?: return false
        state = before.copy(binding = binding, carried = text != value)
        return true
    }

    /** The file was edited outside and read again while this session was open. Its text continues as a conflict. */
    private fun diverge(): Boolean {
        val now = state
        if (now.binding.draft != null) return false
        val revisions = now.binding.revisions
        val version = revisions.superseded(now.binding.version) ?: return false
        state = now.copy(binding = Binding(revisions, version, null), conflict = true)
        return true
    }

    /** A save may publish the text and then fail. Recovery finishes it under the prepared revision; follow that revision. */
    private fun advance(): Boolean {
        val former = state
        val binding = former.binding
        val draft = binding.draft?.takeIf { it.record.prepared != null } ?: return false
        val saved = binding.revisions.published(binding.version, draft).session ?: return false
        state = saved.state.after(former, draft).copy(unseen = true)
        return true
    }

    private fun clean(binding: Binding) =
        state.let { WorkingDocument(it.copy(binding = binding, conflict = false, missing = false, unseen = false), it.note.body, null) }

    override fun save(value: String): Outcome {
        if (value == body) return Outcome(this, if (conflict) SaveReply.CONFLICT else SaveReply.UNCHANGED, false)
        if (!store(value, state.binding.revisions.now)) {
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
        if (now.carry(value) == note.body) {
            return if (now.conflict) Outcome(this, SaveReply.CONFLICT, false) else Outcome(clean(binding), SaveReply.SAVED, true)
        }
        val draft = checkNotNull(binding.draft)
        if (draft.record.prepared == null) return Outcome(this, SaveReply.TOO_LARGE, false)
        val result = binding.revisions.update(binding.version, draft)
        if (result.status == Status.CONFLICT) {
            binding.revisions.disk(binding.version)?.let { disk ->
                if (disk.text?.let(note::matches) != true) state = now.copy(conflict = true, missing = disk.text == null)
            }
        }
        return Outcome(
            result.session?.also { it.state = it.state.after(now, draft) } ?: this,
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

    private fun adopt() = state.binding.let { it.revisions.adopt(it.version, it.draft) }

    /** The draft also remembers the text it was made from. So it only goes when that text is still in the file.
     * Another program may write in the meantime, so the file is compared again before the last copy of the draft goes. */
    override fun discard(): Outcome {
        if (conflict) return Outcome(this, SaveReply.CONFLICT, false)
        // The registry does not know the version when an unconfirmed save was finished after all.
        val disk = disk() ?: (if (advance()) disk() else null) ?: return Outcome(this, SaveReply.NOT_DISCARDED, false)
        if (differs(disk)) return Outcome(this, SaveReply.CONFLICT, false)
        val binding = state.binding
        val draft = binding.draft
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
        state = state.copy(binding = Binding(binding.revisions, binding.version, null))
        return Outcome(clean(state.binding), SaveReply.DISCARDED, true)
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
        val rendered = state.let { it.note.render(it.carry(value)) }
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
internal class Binding(val revisions: Revisions, val version: Version, val draft: Draft?) {
    /** Null when the draft was not written. */
    fun checkpoint(value: Draft?) = if (revisions.checkpoint(version, draft, value)) Binding(revisions, version, value) else null
}
