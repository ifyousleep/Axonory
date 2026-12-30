package com.ifyou.axonory.ui.projects

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.ifyou.axonory.R
import com.ifyou.axonory.forms.FormKind
import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.trash.TrashIntent
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.Lasting
import com.ifyou.axonory.ui.LocalListPane
import com.ifyou.axonory.ui.LocalVisualBusy
import com.ifyou.axonory.ui.Unread
import com.ifyou.axonory.ui.common.CardMenu
import com.ifyou.axonory.ui.common.MessageBanner
import com.ifyou.axonory.ui.common.ScreenTopBar
import com.ifyou.axonory.ui.inbox.CaptureButton
import com.ifyou.axonory.ui.projectListKey
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.views.Backlog
import com.ifyou.axonory.window.Altered
import com.ifyou.axonory.window.Route

@Immutable
private data class ProjectViewState(val board: Backlog, val showNotes: Boolean)

@Composable
internal fun ProjectScreen(editor: Editor, lists: SaveableStateHolder, project: String?) {
    val place = editor.session.place
    val board = editor.session.board
    val navigator = editor.navigator
    val enabled = !LocalVisualBusy.current
    val back = editor.returning
    val drafts = editor.drafted
    val draftLocked = stringResource(R.string.backlog_draft_locked)
    val actions = remember(editor, draftLocked) {
        ProjectActions(
            prefer = navigator::prefer,
            openTask = navigator::openTask,
            openNote = navigator::open,
            propose = { kind, title -> if (!editor.busy) editor.forms.propose(kind, title) },
            askProject = { version -> if (!editor.busy) editor.projects.askProject(version) },
            status = editor.projects::set,
            priority = editor.projects::set,
            explainDraft = { editor.showMessage(draftLocked) },
            undo = editor.projects::undo,
            finishAltered = navigator::finishAltered,
        )
    }
    val showNotes = if (place?.project == project) {
        place?.route is Route.Notes
    } else {
        project != null && project in editor.session.atNotes
    }
    val current = board?.takeIf { project == null || it.project == project }?.let { ProjectViewState(it, showNotes) }
    val isActive = if (project == null) place?.route == Route.Loose else place?.project == project
    var titleHidden by remember(lists, project) { mutableStateOf(false) }
    val paired = LocalListPane.current
    val pinned = (project ?: stringResource(R.string.projects_loose_title)).takeIf { titleHidden && current != null }
    val hasShown = remember(project) { BooleanArray(1) }
    if (current != null) hasShown[0] = true
    Column(Modifier.fillMaxSize()) {
        if (!paired) {
            ScreenTopBar(
                // The page has its name below, until it scrolls away.
                pinned.orEmpty(),
                enabled = enabled,
                heading = pinned != null,
                actions = {
                    IconButton(editor.search::open, enabled = enabled) {
                        Icon(
                            painterResource(R.drawable.search),
                            stringResource(R.string.search_vault_cd),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (project != null && editor.session.own != null) CaptureButton(enabled, editor.inbox::startThought)
                    val description = project?.let { board?.description(it) }
                    if (description != null) {
                        CardMenu(
                            stringResource(R.string.projects_delete_project),
                            enabled,
                            { navigator.reveal(description.path) },
                        ) { if (!editor.busy) editor.trash.send(TrashIntent.Ask(description.version)) }
                    }
                },
                back = navigator::back,
            )
            MessageBanner(editor.message)
        }
        if (current != null || (!isActive && hasShown[0])) {
            Lasting(current) { state, live ->
                val interactive = enabled && live
                if (project == null) {
                    lists.SaveableStateProvider("loose") { LoosePage(state.board, interactive, back, actions, drafts) { titleHidden = it } }
                } else {
                    val motion = MaterialTheme.motionScheme
                    AnimatedContent(
                        targetState = state.showNotes,
                        transitionSpec = { fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec()) },
                        label = "projectTab",
                    ) { notes ->
                        if (notes) {
                            lists.SaveableStateProvider(projectListKey(project, notes = true)) {
                                NotesPage(state.board, project, interactive, back, actions, drafts) { titleHidden = it }
                            }
                        } else {
                            lists.SaveableStateProvider(projectListKey(project, notes = false)) {
                                BacklogPage(
                                    state.board,
                                    project,
                                    interactive,
                                    actions,
                                    drafts,
                                    editor.projects.pending,
                                    editor.session.altered,
                                    live,
                                    current = if (paired) place?.card else null,
                                    onTitleHidden = { titleHidden = it },
                                )
                            }
                        }
                    }
                }
            }
        } else {
            Unread(editor.session.reading.takeIf { board == null }, enabled, navigator)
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
    val status: (KnowledgeNote, TaskStatus) -> Unit = { _, _ -> },
    val priority: (KnowledgeNote, Priority?) -> Unit = { _, _ -> },
    val explainDraft: () -> Unit = {},
    val undo: () -> Unit = {},
    val finishAltered: (Altered) -> Unit = {},
)
