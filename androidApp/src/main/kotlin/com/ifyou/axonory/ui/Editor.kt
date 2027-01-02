package com.ifyou.axonory.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import com.ifyou.axonory.AppStringResolver
import com.ifyou.axonory.Stage1DriveCoordinator
import com.ifyou.axonory.Stage2DriveCoordinator
import com.ifyou.axonory.di.WriterDispatcher
import com.ifyou.axonory.di.WriterScope
import com.ifyou.axonory.files.DriveStores
import com.ifyou.axonory.files.Vaults
import com.ifyou.axonory.ui.common.Tone
import com.ifyou.axonory.ui.drafts.draftsOf
import com.ifyou.axonory.ui.forms.FormController
import com.ifyou.axonory.ui.inbox.InboxController
import com.ifyou.axonory.ui.notes.NoteController
import com.ifyou.axonory.ui.projects.ProjectController
import com.ifyou.axonory.ui.search.SearchController
import com.ifyou.axonory.ui.trash.trashOf
import com.ifyou.axonory.ui.vault.VaultController
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope

/** Everything behind the window, put together. Files are touched by the writer's worker dispatcher only. */
@Stable
@AssistedInject
internal class Editor(
    @Assisted uiScope: CoroutineScope,
    @WriterDispatcher workerDispatcher: CoroutineDispatcher,
    vaults: Vaults,
    @Assisted start: WindowSnapshot?,
    @WriterScope workerScope: CoroutineScope,
    val strings: AppStringResolver,
    drive: DriveStores,
) {
    constructor(
        uiScope: CoroutineScope,
        workerDispatcher: CoroutineDispatcher,
        vaults: Vaults,
        start: WindowSnapshot?,
        workerScope: CoroutineScope,
        strings: AppStringResolver,
    ) : this(uiScope, workerDispatcher, vaults, start, workerScope, strings, DriveStores.inMemory())

    @AssistedFactory
    interface Factory {
        fun create(uiScope: CoroutineScope, start: WindowSnapshot?): Editor
    }

    private val writer = Writer(uiScope, workerDispatcher, workerScope, strings)
    val busy get() = writer.busy
    val message: String get() = writer.message
    val tone get() = if (writer.good) Tone.GOOD else Tone.ATTENTION

    fun showMessage(text: String, good: Boolean = false) {
        if (good) writer.report(text) else writer.message = text
    }

    val session = Session(writer)
    private val driveOwner = AndroidStage1Owner(writer, session.desk)
    val stage1 = Stage1DriveCoordinator(driveOwner, drive.stage1)
    val stage2 = Stage2DriveCoordinator(driveOwner, drive.stage2, drive.keys)
    val notes = NoteController(session)
    val navigator = Navigator(session, notes)
    val inbox = InboxController(session)
    val projects = ProjectController(session)
    val forms = FormController(session, projects, inbox)
    val trash = trashOf(session)
    val drafts = draftsOf(session)
    val search = SearchController(session)

    /** Notes with unsaved text. The open one is asked itself, because the lists know only what the last step has seen. */
    val drafted by derivedStateOf {
        val open = notes.document?.version?.noteId
        when {
            open == null -> session.drafts
            notes.status.own -> session.drafts + open
            else -> session.drafts - open
        }
    }
    val vaults = VaultController(session, notes, vaults.forWriter(), start)

    /** The row of a list that gets the focus back. An open note keeps it. */
    val returning get() = Returning(session.origin.takeIf { notes.document == null }, session.revealed, navigator::returned)

    /** The window is gone. The worker outlives it, and the next one must not wait for a reading that nobody needs. */
    fun close() {
        forms.end()
        trash.close()
        drafts.close()
        search.end()
        projects.end()
        inbox.end()
        session.close()
        vaults.close()
    }
}
