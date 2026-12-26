package com.ifyou.axonory.ui.notes

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.ifyou.axonory.R
import com.ifyou.axonory.vault.Paths

internal typealias Phase = com.ifyou.axonory.editor.EditorPhase
internal typealias Trouble = com.ifyou.axonory.editor.EditorTrouble
internal typealias NoteStatus = com.ifyou.axonory.editor.EditorState

internal val Phase.labelRes: Int get() = when (this) {
    Phase.SAVED -> R.string.editor_phase_saved
    Phase.CHANGED -> R.string.editor_phase_changed
    Phase.WRITING -> R.string.editor_phase_writing
    Phase.DRAFT -> R.string.editor_phase_draft
    Phase.RESTORED -> R.string.editor_phase_restored
    Phase.SAVING -> R.string.editor_phase_saving
}

/** Showing or hiding the header moves the text, the caret stays at the same character. */
internal fun TextFieldValue.withText(next: String): TextFieldValue {
    val shift = next.length - text.length
    val same = if (shift > 0) next.endsWith(text) else text.endsWith(next)
    if (!same) return TextFieldValue(next)
    return TextFieldValue(
        next,
        TextRange(
            (selection.start + shift).coerceAtLeast(0),
            (selection.end + shift).coerceAtLeast(0),
        ),
    )
}

/** From the nearest folder up to the root. */
internal fun ancestors(folder: String) = generateSequence(folder) { if (it.isEmpty()) null else Paths.parent(it) }.drop(1).toList()
