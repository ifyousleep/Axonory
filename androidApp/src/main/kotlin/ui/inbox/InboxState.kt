package com.ifyou.axonory.ui.inbox

import androidx.compose.ui.text.input.TextFieldValue
import com.ifyou.axonory.forms.CardRules
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.texts.text
import com.ifyou.axonory.vault.Paths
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
    fun command(vaultId: String): Capture = captureAgain(vaultId, input.text, pending)

    fun confirmed(command: Capture, captured: Boolean): Boolean = captured && input.text == command.text
}

/** Where a sorted entry went. */
internal class Filed(val id: String, val project: String, val task: Boolean)

internal data class ReviewEntry(
    val row: InboxRow,
    val projectName: String?,
    val title: String = "",
    val kind: Classification = Classification.TASK,
    val priority: Priority? = null,
    /** The file name typed by the user. Until then it follows the title. */
    val customName: String? = null
) {
    fun name(board: Backlog?) = customName
        ?: CardRules.filedName(title, projectName.takeIf { kind == Classification.TASK }, row.expected, board)

    /** Strict and portable, as for a new card. */
    fun nameError(board: Backlog?) = CardRules.nameFlaw(name(board), row.expected, true, board)?.text

    /** Follow the same note to its current revision. The typed fields stay. */
    fun refreshed(board: Backlog?): ReviewEntry =
        copy(row = board?.inbox?.find { it.expected.noteId == row.expected.noteId } ?: row)

    fun command(board: Backlog?): Triage? {
        val project = board?.destination ?: return null
        if (board.project != projectName || title.isBlank() || board.inbox.none { it.expected == row.expected }) return null
        val name = CardRules.fileName(name(board))
        if (name.isEmpty() || nameError(board) != null) return null
        return Triage(row.expected, project, kind, title.trim(), priority.takeIf { kind == Classification.TASK },
            Paths.child(row.expected.address.folder, name))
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
