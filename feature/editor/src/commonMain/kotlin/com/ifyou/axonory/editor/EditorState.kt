package com.ifyou.axonory.editor

import com.ifyou.axonory.notes.Document
import com.ifyou.axonory.notes.Outcome
import com.ifyou.axonory.notes.SaveReply

public enum class EditorPhase { SAVED, CHANGED, WRITING, DRAFT, RESTORED, SAVING }

public data class SaveFailure(public val reply: SaveReply, public val draftLeft: Boolean)

/** A state that needs a decision and therefore stays on the screen. */
public enum class EditorTrouble { DRAFT, CONFLICT, SAVE }

/** Projection of a Document for the editor. The core decides on drafts, revisions and conflicts. */
@ConsistentCopyVisibility
public data class EditorState private constructor(
    public val phase: EditorPhase = EditorPhase.SAVED,
    public val conflict: Boolean = false,
    public val missing: Boolean = false,
    /** The text belongs to the user. A conflict without a draft shows the disk version. */
    public val own: Boolean = false,
    /** The last draft write failed, so the text exists only in memory. */
    public val unwritten: Boolean = false,
    /** The user tried to leave with an unwritten draft. */
    public val leaving: Boolean = false,
    public val failure: SaveFailure? = null,
) {
    public val trouble: EditorTrouble? get() = when {
        unwritten -> EditorTrouble.DRAFT
        conflict -> EditorTrouble.CONFLICT
        failure != null -> EditorTrouble.SAVE
        else -> null
    }

    public fun typed(): EditorState = copy(phase = EditorPhase.CHANGED, own = true)

    public fun writing(): EditorState = copy(phase = EditorPhase.WRITING)
    public fun saving(): EditorState = copy(phase = EditorPhase.SAVING, failure = null)
    public fun clearFailure(): EditorState = if (failure == null) this else copy(failure = null)

    public fun checkpointed(doc: Document, value: String): EditorState = confirmed(doc, value == doc.body)

    /** Swift compares the text locally to avoid copying the editor buffer across the bridge. */
    public fun confirmed(doc: Document, clean: Boolean): EditorState {
        val confirmed = when {
            clean -> EditorPhase.SAVED
            phase == EditorPhase.RESTORED -> EditorPhase.RESTORED
            else -> EditorPhase.DRAFT
        }
        return copy(
            phase = confirmed,
            conflict = doc.conflict,
            missing = doc.missing,
            own = !clean || doc.hasDraft,
            unwritten = false,
            leaving = false,
            failure = failure.takeUnless { clean },
        )
    }

    public fun rejected(leaving: Boolean = false): EditorState =
        copy(phase = EditorPhase.CHANGED, own = true, unwritten = true, leaving = leaving || this.leaving)

    /** Latest means that nothing was typed while the save ran. */
    public fun finished(outcome: Outcome, latest: Boolean): EditorState {
        val doc = outcome.document
        return when {
            outcome.success -> EditorState(if (latest) EditorPhase.SAVED else EditorPhase.CHANGED, own = !latest)

            else -> copy(
                phase = if (latest && outcome.drafted) EditorPhase.DRAFT else EditorPhase.CHANGED,
                conflict = doc.conflict,
                missing = doc.missing,
                own = true,
                unwritten = !outcome.drafted,
                failure = SaveFailure(outcome.reply, outcome.draftLeft),
            )
        }
    }

    /** A choice that could not be carried out leaves the text as it is. Copying writes its draft on the way. */
    public fun settled(outcome: Outcome, copied: String? = null): EditorState {
        val next = when {
            !outcome.drafted -> rejected()
            copied != null -> checkpointed(outcome.document, copied)
            else -> this
        }
        return if (next.failure != null) next else next.copy(failure = SaveFailure(outcome.reply, outcome.draftLeft))
    }

    public companion object {
        public fun empty(): EditorState = EditorState()

        public fun opened(doc: Document): EditorState {
            val restored = doc.initial != doc.body
            return EditorState(
                if (restored) EditorPhase.RESTORED else EditorPhase.SAVED,
                doc.conflict,
                doc.missing,
                own = restored || doc.hasDraft,
            )
        }
    }
}
