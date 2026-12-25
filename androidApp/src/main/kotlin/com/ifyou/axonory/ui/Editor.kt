package com.ifyou.axonory.ui

import com.ifyou.axonory.files.Vaults
import com.ifyou.axonory.ui.forms.FormController
import com.ifyou.axonory.ui.inbox.InboxController
import com.ifyou.axonory.ui.notes.NoteController
import com.ifyou.axonory.ui.projects.ProjectController
import com.ifyou.axonory.ui.trash.trashOf
import com.ifyou.axonory.ui.vault.VaultController
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob

/** Everything behind the window, put together. Files are touched by the writer's worker dispatcher only. */
internal class Editor(
    uiScope: CoroutineScope,
    workerDispatcher: CoroutineDispatcher,
    vaults: Vaults,
    start: WindowSnapshot?,
    workerScope: CoroutineScope = CoroutineScope(SupervisorJob() + workerDispatcher),
) {
    private val writer = Writer(uiScope, workerDispatcher, workerScope)
    val busy get() = writer.busy
    val message: String get() = writer.message

    fun showMessage(text: String) {
        writer.message = text
    }

    val session = Session(writer)
    val notes = NoteController(session)
    val navigator = Navigator(session, notes)
    val inbox = InboxController(session)
    val projects = ProjectController(session)
    val forms = FormController(session, projects, inbox)
    val trash = trashOf(session)
    val vaults = VaultController(session, notes, vaults, start)

    /** The window is gone. The worker outlives it, and the next one must not wait for a reading that nobody needs. */
    fun close() {
        forms.end()
        trash.close()
        projects.end()
        inbox.end()
        session.close()
    }
}
