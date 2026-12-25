package com.ifyou.axonory.ui.notes

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.ifyou.axonory.R
import com.ifyou.axonory.notes.*
import com.ifyou.axonory.texts.message
import com.ifyou.axonory.vault.*

/** What the status line may claim about the text on the screen. */
internal enum class Phase(val labelRes: Int) {
    SAVED(R.string.editor_phase_saved),
    CHANGED(R.string.editor_phase_changed),
    WRITING(R.string.editor_phase_writing),
    DRAFT(R.string.editor_phase_draft),
    RESTORED(R.string.editor_phase_restored),
    SAVING(R.string.editor_phase_saving),
}

/** A state that needs a decision and therefore stays on the screen. */
internal enum class Trouble { DRAFT, CONFLICT, SAVE }

/** Projection of a Document for the editor. The core decides on drafts, revisions and conflicts. */
internal data class NoteStatus(
    val phase: Phase = Phase.SAVED,
    val conflict: Boolean = false,
    val missing: Boolean = false,
    /** The text belongs to the user. A conflict without a draft shows the disk version. */
    val own: Boolean = false,
    /** The last draft write failed, so the text exists only in memory. */
    val unwritten: Boolean = false,
    /** The user tried to leave with an unwritten draft. */
    val leaving: Boolean = false,
    val failure: String? = null
) {
    val trouble get() = when {
        unwritten -> Trouble.DRAFT
        conflict -> Trouble.CONFLICT
        failure != null -> Trouble.SAVE
        else -> null
    }

    fun typed() = copy(phase = Phase.CHANGED, own = true)

    fun checkpointed(doc: Document, value: String): NoteStatus {
        val clean = value == doc.body
        return copy(phase = if (clean) Phase.SAVED else Phase.DRAFT, conflict = doc.conflict, missing = doc.missing,
            own = !clean || doc.hasDraft, unwritten = false, leaving = false, failure = failure.takeUnless { clean })
    }

    fun rejected(leaving: Boolean = false) =
        copy(phase = Phase.CHANGED, own = true, unwritten = true, leaving = leaving || this.leaving)

    /** Latest means that nothing was typed while the save ran. */
    fun finished(outcome: Outcome, latest: Boolean): NoteStatus {
        val doc = outcome.document
        return when {
            outcome.success -> NoteStatus(if (latest) Phase.SAVED else Phase.CHANGED, own = !latest)
            else -> copy(phase = if (latest && outcome.drafted) Phase.DRAFT else Phase.CHANGED, conflict = doc.conflict,
                missing = doc.missing, own = true, unwritten = !outcome.drafted, failure = outcome.message)
        }
    }

    /** A choice that could not be carried out leaves the text as it is. Copying writes its draft on the way. */
    fun settled(outcome: Outcome, copied: String? = null) = when {
        !outcome.drafted -> rejected()
        copied != null -> checkpointed(outcome.document, copied)
        else -> this
    }

    companion object {
        fun opened(doc: Document): NoteStatus {
            val restored = doc.initial != doc.body
            return NoteStatus(if (restored) Phase.RESTORED else Phase.SAVED, doc.conflict, doc.missing,
                own = restored || doc.hasDraft)
        }
    }
}

/** Showing or hiding the header moves the text, the caret stays at the same character. */
internal fun TextFieldValue.withText(next: String): TextFieldValue {
    val shift = next.length - text.length
    val same = if (shift > 0) next.endsWith(text) else text.endsWith(next)
    if (!same) return TextFieldValue(next)
    return TextFieldValue(next, TextRange((selection.start + shift).coerceAtLeast(0),
        (selection.end + shift).coerceAtLeast(0)))
}

/** From the nearest folder up to the root. */
internal fun ancestors(folder: String) =
    generateSequence(folder) { if (it.isEmpty()) null else Paths.parent(it) }.drop(1).toList()
