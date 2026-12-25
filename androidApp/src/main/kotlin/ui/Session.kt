package com.ifyou.axonory.ui

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import com.ifyou.axonory.files.WorkingBrowser
import com.ifyou.axonory.texts.NOT_ASSIGNED
import com.ifyou.axonory.texts.fileRows
import com.ifyou.axonory.texts.message
import com.ifyou.axonory.texts.summary
import com.ifyou.axonory.window.*
import com.ifyou.axonory.workflow.AssignProject
import com.ifyou.axonory.workflow.Triage

internal fun joined(vararg parts: String) = parts.filter { it.isNotBlank() }.joinToString("\n")

internal const val UNCONFIRMED = "Изменение не подтверждено. Проверьте актуальные свойства и черновик."

/** What the parts of the window share, as the shared store keeps it. A screen is drawn again only by the parts that it reads. */
internal class Session(val writer: Writer) {
    val desk = WindowDesk(writer)
    val window = WindowStore(desk, columns = false)
    private val held = Held(window) { tell(it) }
    /** The whole state, for what the core works out from it. */
    val state get() = held.state
    fun send(intent: WindowIntent) = held.send(intent)
    fun close() = held.close()

    private fun <T> part(read: (WindowState) -> T) = derivedStateOf { read(held.state) }

    /** The files behind the open vault. */
    val storage by part { state -> state.vault?.let { window.vault } }
    /** Null for the demo, which has neither projects nor an Inbox. */
    val own get() = storage as? WorkingBrowser
    val place by part { it.place }
    /** The trash covers the place that it was opened from. */
    val area by part { state -> (state.place?.let { if (it.route == Route.Trash) it.from ?: it else it })?.route?.area ?: Area.INBOX }

    /** Null until the lists are read, and when they cannot be. */
    val board by part { it.board }
    /** The note that keeps them from loading. */
    val problem by part { it.failure?.problem?.path }
    /** Set while the notes are read for the first time. There are no lists until all of them are. */
    val reading by part { it.reading }

    val project by part { it.place?.project }
    /** The open card. */
    val task by part { it.task }
    val details by part { it.details }
    /** Projects that were left at their notes and open there again. */
    val atNotes by part { it.atNotes }

    val folder by part { it.folder }
    private val listing by part { it.files }
    val files by derivedStateOf { listing.items.orEmpty() }
    val rows by derivedStateOf { fileRows(files) }
    /** False when the folder could not be read, so that it is not shown as empty. */
    val listed get() = listing.items != null
    /** The file that the user asked to see here. */
    val revealed by part { it.revealed }
    /** The row that gets the focus back after returning to the list. */
    val origin by part { it.origin }

    val trash by part { it.trash }
    /** The thought that has just been written down, until the notice about it is gone. */
    val captured by part { it.captured }
    /** What an entry of the Inbox has just become, until the notice about it is gone. */
    val moved by part { it.moved }

    private fun tell(label: WindowLabel) {
        when (label) {
            is WindowLabel.Read -> if (label.result.board == null && !label.text) writer.message = label.result.message
            is WindowLabel.Missed -> writer.message = when (label.miss) {
                Miss.PROJECT -> "Проект больше не доступен."
                Miss.TASK -> "Задачи больше нет в этом проекте. Возможно, файл изменён вне приложения."
                Miss.ENTRY -> "Запись больше не в Inbox. Проверьте файл."
                Miss.CHANGED -> "Карточка изменилась. Откройте её заново."
                Miss.FILE -> "Проверьте файл ${label.path} в разделе «Файлы»."
                Miss.NOTE -> "Заметка не открылась. Проверьте её в списке."
            }
            is WindowLabel.Refused -> writer.message = when {
                label.change is AssignProject -> NOT_ASSIGNED
                label.change is Triage || label.result.refusal != null || label.result.board == null -> label.result.message.ifEmpty { UNCONFIRMED }
                else -> UNCONFIRMED
            }
            WindowLabel.Unread -> writer.message = "Готово. Не удалось обновить список, повторите чтение."
            is WindowLabel.Gone -> writer.message = label.removed.message
            is WindowLabel.Greeted -> writer.message = "${label.greeting} ${label.board.summary}"
        }
    }
}
