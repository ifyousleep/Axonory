package com.ifyou.axonory.ui.notes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import com.ifyou.axonory.AppLocale
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.end
import com.ifyou.axonory.files.Demo
import com.ifyou.axonory.forms.FormKind
import com.ifyou.axonory.texts.fileRows
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.Lasting
import com.ifyou.axonory.ui.LocalListPane
import com.ifyou.axonory.ui.LocalVisualBusy
import com.ifyou.axonory.ui.ReturnFocus
import com.ifyou.axonory.ui.Returning
import com.ifyou.axonory.ui.common.BarButton
import com.ifyou.axonory.ui.common.MessageBanner
import com.ifyou.axonory.ui.common.ScreenTopBar
import com.ifyou.axonory.ui.drafts.UnsavedNotice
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
    createFolder = { if (!editor.busy) editor.forms.propose(FormKind.Folder) },
)

/** A folder of the user's vault. The gesture back shows the one above before the window is there, so its rows come with the place. */
@Composable
internal fun FilesScreen(editor: Editor, path: String) {
    val session = editor.session
    val live = session.own != null && (session.place?.route as? Route.Folder)?.path == path
    val below = session.folders[path].takeIf { !live }
    val language = AppLocale.version
    val rows = remember(below, language) { below?.let { fileRows(it.items.orEmpty()) } }
    val state = when {
        live -> folderState(editor)
        rows == null -> null
        else -> FolderState(path, rows, below?.items != null, demo = false, working = true, open = null, changed = false, Returning())
    }
    val enabled = !LocalVisualBusy.current
    val listPane = LocalListPane.current
    val actions = remember(editor) { folderActions(editor) }
    Lasting(state) { shown, keptLive ->
        val active = live && keptLive
        val guarded = remember(actions, active) {
            FolderActions(
                browse = { if (active) actions.browse(it) },
                open = { if (active) actions.open(it) },
                sample = { if (active) actions.sample() },
                create = { if (active) actions.create() },
                createFolder = { if (active) actions.createFolder() },
            )
        }
        FilesPage(
            shown,
            enabled,
            active,
            guarded,
            search = { if (active) editor.search.open() },
            back = {
                if (active) {
                    if (listPane) editor.navigator.leaveFolder(path) else editor.navigator.back()
                }
            },
        ) {
            // Beside a note the page of the note tells it.
            if (!listPane) {
                MessageBanner(editor.message, editor.tone)
                UnsavedNotice(session.unsaved, enabled, editor.navigator::openText)
            }
        }
    }
}

@Composable
internal fun FilesPage(
    state: FolderState,
    enabled: Boolean,
    /** False while the page is only seen under another one. */
    live: Boolean,
    actions: FolderActions,
    search: () -> Unit = {},
    back: () -> Unit = {},
    notices: @Composable () -> Unit = {},
) = Column(Modifier.fillMaxSize()) {
    ScreenTopBar(
        state.path.substringAfterLast('/').ifEmpty { stringResource(R.string.area_files) },
        enabled,
        actions = {
            BarButton(R.drawable.search, stringResource(R.string.search_vault_cd), enabled) { if (live) search() }
            BarButton(R.drawable.new_file, stringResource(R.string.files_new), enabled && state.listed) {
                if (live) actions.create()
            }
            BarButton(R.drawable.new_folder, stringResource(R.string.folder_new), enabled && state.listed) {
                if (live) actions.createFolder()
            }
        },
        back = { if (live) back() },
    )
    notices()
    FolderPage(state, enabled, actions)
}

@Composable
internal fun FolderPage(state: FolderState, enabled: Boolean, actions: FolderActions) {
    val list = rememberLazyListState()
    val focus = remember { FocusRequester() }
    ReturnFocus(state.back, list, focus, ::fileKey) { name ->
        state.rows.indexOfFirst { it.item.name == name }.takeIf { it >= 0 }?.plus(BEFORE_FILES)
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        list,
        contentPadding = PaddingValues(bottom = Space.xl),
        verticalArrangement = Arrangement.spacedBy(Space.joint),
    ) {
        files(state, enabled, focus, actions)
        end()
    }
}
