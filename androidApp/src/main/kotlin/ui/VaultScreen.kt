package com.ifyou.axonory.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.ui.inbox.CaptureScreen
import com.ifyou.axonory.ui.inbox.ReviewScreen
import com.ifyou.axonory.ui.notes.NoteEditor
import com.ifyou.axonory.ui.notes.PathScreen
import com.ifyou.axonory.ui.projects.ProjectQuestion
import com.ifyou.axonory.ui.projects.ProjectScreen
import com.ifyou.axonory.ui.trash.RemovalDialog
import com.ifyou.axonory.ui.trash.TrashScreen
import com.ifyou.axonory.ui.vault.DEFAULT_VAULT
import com.ifyou.axonory.ui.vault.DOCUMENTS
import com.ifyou.axonory.ui.vault.NewVaultScreen
import com.ifyou.axonory.ui.vault.VaultActions
import com.ifyou.axonory.ui.vault.VaultHome
import com.ifyou.axonory.ui.vault.VaultLossDialog

@Composable
internal fun VaultScreen(editor: Editor) {
    val doc = editor.notes.document
    val enabled = !editor.busy
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        if (it != null) editor.vaults.importFrom(it) else editor.message = "Выбор отменён"
    }
    val exportPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        if (it != null) editor.vaults.export(it)
    }
    var newVault by rememberSaveable { mutableStateOf<String?>(null) }
    var copying by rememberSaveable { mutableStateOf(false) }
    val placePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        val name = newVault
        if (it != null && name != null) {
            newVault = null
            editor.vaults.createIn(it, name.trim(), copying)
        } // Without a place the name stays in the form.
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        if (it != null) editor.vaults.openIn(it)
    }
    val actions = VaultActions(
        create = { copy ->
            copying = copy
            newVault = DEFAULT_VAULT
        },
        open = { folderPicker.launch(DOCUMENTS) }, import = { picker.launch(null) }, export = { exportPicker.launch(null) }
    )
    editor.trash.state.removing?.let { RemovalDialog(it, enabled, editor.trash::send) }
    editor.projects.asking?.let { ProjectQuestion(editor.projects, it) }
    editor.vaults.loss?.let { VaultLossDialog(editor.vaults, it) { actions.create(true) } }
    val managed = editor.session.own != null
    val target = backTarget(editor.session.section, managed, editor.session.folder.path, doc != null)
    BackHandler(target != BackTarget.Exit || editor.busy) {
        when {
            !enabled -> Unit
            doc != null -> editor.navigator.closeNote()
            target is BackTarget.Folder -> editor.navigator.browse(target.path)
            target == BackTarget.Inbox -> editor.navigator.navigate(Section.INBOX)
        }
    }
    val lists = key(editor.session.own?.identity) { rememberSaveableStateHolder() }
    val back = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    var pressed by remember { mutableStateOf(false) }
    // Each screen decides what stands above the system bar at the bottom. The keyboard shortens all of them.
    // Otherwise a text field takes the first Back to drop its selection or focus. Escape never leaves the app.
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))
        .imePadding().onPreviewKeyEvent {
        if (it.key != Key.Back && (it.key != Key.Escape || back?.hasEnabledCallbacks() != true)) return@onPreviewKeyEvent false
        // A release alone belongs to a menu or dialog that has just closed.
        val released = pressed && it.type == KeyEventType.KeyUp && !it.nativeKeyEvent.isCanceled
        pressed = it.type == KeyEventType.KeyDown
        if (released) back?.onBackPressed()
        true
    }) {
        if (!enabled && !editor.notes.saving) LinearProgressIndicator(Modifier.fillMaxWidth())
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val thought = editor.inbox.thought
            val form = editor.notes.pathForm
            val entry = editor.inbox.review
            val project = editor.session.project.name != null || editor.projects.creation != null || editor.session.project.loose
            // The keyboard must not switch the layout, so the height is that of the window.
            val tall = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } >= 480.dp
            val panes = tall && maxWidth >= 840.dp && editor.session.section == Section.FILES && entry == null && !project
            val name = newVault
            val bin = editor.trash.state.trash
            when {
                name != null -> NewVaultScreen(name, copying, editor.busy, { newVault = it }, { newVault = null }) {
                    placePicker.launch(DOCUMENTS)
                }
                bin != null -> TrashScreen(editor.trash.state, bin.items, editor.message, enabled, editor.trash::send)
                thought != null -> CaptureScreen(editor, thought)
                form != null -> PathScreen(editor, form)
                editor.projects.creation != null -> ProjectScreen(editor, lists)
                doc != null && !panes -> NoteEditor(editor, doc)
                entry != null -> ReviewScreen(editor, entry)
                project -> ProjectScreen(editor, lists)
                else -> VaultHome(editor, lists, panes, actions)
            }
        }
    }
}
