package com.ifyou.axonory

import androidx.compose.ui.text.input.TextFieldValue
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.views.Backlog
import com.ifyou.axonory.views.InboxRow
import com.ifyou.axonory.workflow.*

/** Session only. The text may be much larger than an Android saved-state bundle. */
internal data class Thought(
    val input: TextFieldValue = TextFieldValue(),
    val failure: String? = null,
    val checking: Boolean = false,
    val pending: Capture? = null,
    val attempts: Int = 0
) {
    val ready get() = input.text.isNotBlank()
    fun command(vaultId: String): Capture =
        pending?.takeIf { it.vaultId == vaultId && it.text == input.text } ?: Capture(vaultId, input.text)

    fun confirmed(command: Capture, captured: Boolean): Boolean = captured && input.text == command.text
}

internal data class ReviewEntry(
    val row: InboxRow,
    val projectName: String?,
    val title: String = "",
    val kind: Classification = Classification.TASK,
    val priority: Priority? = null
) {
    /** Follow the same note to its current revision. The typed fields stay. */
    fun refreshed(board: Backlog?): ReviewEntry =
        copy(row = board?.inbox?.find { it.expected.noteId == row.expected.noteId } ?: row)

    fun command(board: Backlog?): Triage? {
        val project = board?.destination ?: return null
        if (board.project != projectName || title.isBlank() || board.inbox.none { it.expected == row.expected }) return null
        return Triage(row.expected, project, kind, title.trim(), priority.takeIf { kind == Classification.TASK })
    }
}

internal data class Preview(val first: String, val rest: String) {
    companion object {
        fun from(text: String): Preview {
            val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
            return Preview(lines.firstOrNull() ?: "Без текста", lines.drop(1).joinToString(" "))
        }
    }
}
