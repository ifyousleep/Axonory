package com.ifyou.axonory.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.ifyou.axonory.files.Vaults
import com.ifyou.axonory.ui.forms.FormController
import com.ifyou.axonory.ui.inbox.InboxController
import com.ifyou.axonory.ui.notes.NoteController
import com.ifyou.axonory.ui.projects.ProjectController
import com.ifyou.axonory.ui.trash.trashOf
import com.ifyou.axonory.ui.vault.VaultController
import java.util.concurrent.Executor
import kotlinx.coroutines.CoroutineScope

/** Everything behind the window, put together. Files are touched by the writer's worker only. */
internal class Editor(scope: CoroutineScope, worker: Executor, vaults: Vaults, start: Saved?) {
    private val writer = Writer(scope, worker)
    val busy get() = writer.busy
    var message by writer::message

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
