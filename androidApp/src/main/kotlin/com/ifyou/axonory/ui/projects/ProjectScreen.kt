package com.ifyou.axonory.ui.projects

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.path
import com.ifyou.axonory.designsystem.reading
import com.ifyou.axonory.forms.FormKind
import com.ifyou.axonory.knowledge.projects
import com.ifyou.axonory.texts.message
import com.ifyou.axonory.trash.TrashIntent
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.Unread
import com.ifyou.axonory.ui.common.CardMenu
import com.ifyou.axonory.ui.common.MessageBanner
import com.ifyou.axonory.ui.common.ScreenTopBar
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.window.Route

@Composable
internal fun ProjectScreen(editor: Editor, lists: SaveableStateHolder, project: String?) {
    val place = editor.session.place
    val board = editor.session.board
    val navigator = editor.navigator
    val enabled = !editor.busy
    val back = editor.returning
    val actions = remember(editor) {
        ProjectActions(
            prefer = navigator::prefer,
            openTask = navigator::openTask,
            openNote = navigator::open,
            propose = { kind, title -> editor.forms.propose(kind, title) },
            askProject = editor.projects::askProject,
        )
    }
    Column(Modifier.fillMaxSize()) {
        ScreenTopBar(
            stringResource(R.string.area_projects),
            enabled = enabled,
            heading = false,
            actions = {
                val description = project?.let { board?.description(it) }
                if (description != null) {
                    CardMenu(
                        stringResource(R.string.projects_delete_project),
                        enabled,
                        { navigator.reveal(description.path) },
                    ) { editor.trash.send(TrashIntent.Ask(description.version)) }
                }
            },
            back = navigator::back,
        )
        MessageBanner(editor.message)
        when {
            board == null || (project != null && board.project != project) ->
                Unread(editor.session.reading.takeIf { board == null }, enabled, navigator)

            project == null -> lists.SaveableStateProvider("loose") { LoosePage(board, enabled, back, actions) }

            place?.route is Route.Notes -> lists.SaveableStateProvider("notes/$project") {
                NotesPage(board, project, enabled, back, actions)
            }

            else -> lists.SaveableStateProvider("project/$project") { BacklogPage(board, project, enabled, actions) }
        }
    }
}

/** What the lists of a project ask for. */
@Immutable
internal class ProjectActions(
    val prefer: (project: String, notes: Boolean) -> Unit = { _, _ -> },
    val openTask: (project: String, id: String) -> Unit = { _, _ -> },
    val openNote: (path: String) -> Unit = {},
    val propose: (kind: FormKind, title: String) -> Unit = { _, _ -> },
    val askProject: (Version) -> Unit = {},
)
