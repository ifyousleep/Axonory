package com.ifyou.axonory.ui.notes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.end
import com.ifyou.axonory.files.Demo
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.LocalListPane
import com.ifyou.axonory.ui.LocalVisualBusy
import com.ifyou.axonory.ui.ReturnFocus
import com.ifyou.axonory.ui.common.BEHIND_FAB
import com.ifyou.axonory.ui.common.BarButton
import com.ifyou.axonory.ui.common.MessageBanner
import com.ifyou.axonory.ui.common.PageTitle
import com.ifyou.axonory.ui.common.ScreenTopBar
import com.ifyou.axonory.ui.drafts.UnsavedNotice
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.window.Route

/** The open folder as the window knows it. */
internal fun folderState(editor: Editor): FolderState {
    val doc = editor.notes.document
    val session = editor.session
    return FolderState(
        session.folder,
        session.rows,
        session.listed,
        demo = session.storage is Demo,
        working = session.own != null,
        open = doc?.id?.path,
        changed = doc != null && editor.notes.status.own,
        back = editor.returning,
    )
}

internal fun folderActions(editor: Editor) = FolderActions(
    editor.navigator::browse,
    editor.navigator::open,
    editor.vaults::openExample,
    create = { if (!editor.busy) editor.forms.createNote() },
)

/** The folder and those above it, the root first. Each of them is a page, so that the way back is the same as everywhere. */
internal fun foldersTo(path: String): List<String> =
    generateSequence(path) { if (it.isEmpty()) null else Paths.parent(it) }.toList().reversed()

/** The folders of one vault as they were left. The window knows the rows of only one, and the gesture back already shows
 * the one above. A class and not a map: two empty maps are equal, and a state would keep that of the vault before. */
internal class SeenFolders {
    private val states = mutableMapOf<String, FolderState>()
    operator fun get(path: String) = states[path]
    operator fun set(path: String, state: FolderState) {
        states[path] = state
    }
}

/** A folder of the user's vault. */
@Composable
internal fun FilesScreen(editor: Editor, path: String, seen: SeenFolders) {
    val session = editor.session
    val live = folderState(editor).takeIf { session.own != null && (session.place?.route as? Route.Folder)?.path == path }
    SideEffect { if (live != null) seen[path] = live }
    val enabled = !LocalVisualBusy.current
    val actions = remember(editor) { folderActions(editor) }
    FilesPage(path, live ?: seen[path], enabled, live != null, actions, editor.search::open, editor.navigator::back) {
        // Beside a note the page of the note tells it.
        if (!LocalListPane.current) {
            MessageBanner(editor.message, editor.tone)
            UnsavedNotice(session.unsaved, enabled, editor.navigator::openText)
        }
    }
}

/** Without a state the folder has not been seen yet, so nothing is said about its rows. */
@Composable
internal fun FilesPage(
    path: String,
    state: FolderState?,
    enabled: Boolean,
    /** False while the page only shows how it was left. */
    live: Boolean,
    actions: FolderActions,
    search: () -> Unit = {},
    back: () -> Unit = {},
    notices: @Composable () -> Unit = {},
) = Column(Modifier.fillMaxSize()) {
    ScreenTopBar(
        path.substringAfterLast('/').ifEmpty { stringResource(R.string.area_files) },
        enabled,
        actions = {
            BarButton(R.drawable.search, stringResource(R.string.search_vault_cd), enabled, onClick = search)
            BarButton(R.drawable.new_file, stringResource(R.string.files_new), enabled && live, onClick = actions.create)
        },
        back = back,
    )
    notices()
    if (state != null) FolderPage(state, enabled && live, actions)
}

/** The title stands above the rows where no bar has it. */
@Composable
internal fun FolderPage(state: FolderState, enabled: Boolean, actions: FolderActions, title: String? = null) {
    val list = rememberLazyListState()
    val focus = remember { FocusRequester() }
    val before = BEFORE_FILES + if (title == null) 0 else 1
    ReturnFocus(state.back, list, focus, ::fileKey) { name ->
        state.rows.indexOfFirst { it.item.name == name }.takeIf { it >= 0 }?.plus(before)
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        list,
        contentPadding = PaddingValues(bottom = if (title == null) Space.xl else BEHIND_FAB),
        verticalArrangement = Arrangement.spacedBy(Space.joint),
    ) {
        if (title != null) item(key = "/title", contentType = "title") { PageTitle(title) }
        files(state, enabled, focus, actions)
        end()
    }
}
