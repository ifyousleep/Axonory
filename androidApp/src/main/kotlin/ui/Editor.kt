package com.ifyou.axonory.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.ifyou.axonory.files.Vaults
import com.ifyou.axonory.ui.inbox.InboxController
import com.ifyou.axonory.ui.notes.NoteController
import com.ifyou.axonory.ui.projects.ProjectController
import com.ifyou.axonory.ui.trash.TrashController
import com.ifyou.axonory.ui.vault.VaultController
import java.util.concurrent.Executor
import kotlinx.coroutines.CoroutineScope

/** Everything behind the window, put together. Files are touched by the writer's worker only. */
internal class Editor(scope: CoroutineScope, worker: Executor, vaults: Vaults, start: Place?) {
    private val writer = Writer(scope, worker)
    val busy get() = writer.busy
    var message by writer::message

    val session = Session(writer)
    val notes = NoteController(session)
    val inbox = InboxController(session, notes)
    val projects = ProjectController(session, notes)
    val trash = TrashController(session, notes, projects)
    val checker = Checker(session, projects)
    val navigator = Navigator(session, notes, inbox, projects)
    val vaults = VaultController(session, notes, inbox, projects, trash, checker, vaults, start)

    init { session.follow = { checker.follow(it) } }
}
