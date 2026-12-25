package com.ifyou.axonory

import com.ifyou.axonory.files.Vaults
import android.app.Application
import java.util.concurrent.Executor
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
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
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope

class MainActivity : ComponentActivity() {
    private val model by viewModels<EditorModel>()

    // The screen handles Escape itself while something in it has the focus.
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode != KeyEvent.KEYCODE_ESCAPE) return super.onKeyDown(keyCode, event)
        event.startTracking()
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode != KeyEvent.KEYCODE_ESCAPE) return super.onKeyUp(keyCode, event)
        val back = event.isTracking && !event.isCanceled && onBackPressedDispatcher.hasEnabledCallbacks()
        if (back) onBackPressedDispatcher.onBackPressed()
        return true
    }

    /** Another app may have changed the files in the meantime. */
    override fun onStart() {
        super.onStart()
        if (model.away) model.editor.checker.start(returned = true)
        model.away = false
    }

    override fun onStop() {
        super.onStop()
        model.away = !isChangingConfigurations
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AxonoryTheme { Surface { VaultScreen(model.editor) } }
        }
    }
}

private val worker = java.util.concurrent.Executors.newSingleThreadExecutor()

/** Keeps the editor while the activity is recreated and its place while the process is. */
class EditorModel(app: Application, saved: SavedStateHandle) : AndroidViewModel(app) {
    /** The user may have been in another app, which a rotation is not. */
    internal var away = true
    internal val editor = Editor(viewModelScope, worker, Vaults(app), Place.from(saved["place"]))
    init { saved.setSavedStateProvider("place") { editor.vaults.place.bundle() } }

    /** The worker outlives the editor, and the next one must not wait for a reading that nobody needs. */
    override fun onCleared() = editor.checker.forget()
}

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

    init { session.follow = checker::follow }
}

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
    editor.trash.removing?.let { RemovalDialog(editor, it) }
    editor.projects.asking?.let { ProjectQuestion(editor, it) }
    editor.vaults.loss?.let { VaultLossDialog(editor, it) { actions.create(true) } }
    val managed = editor.session.own != null
    val target = backTarget(editor.session.section, managed, editor.session.folder, doc != null)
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
            val project = editor.session.projectName != null || editor.projects.creation != null || editor.session.loose
            // The keyboard must not switch the layout, so the height is that of the window.
            val tall = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } >= 480.dp
            val panes = tall && maxWidth >= 840.dp && editor.session.section == Section.FILES && entry == null && !project
            val name = newVault
            val bin = editor.trash.bin
            when {
                name != null -> NewVaultScreen(name, copying, editor.busy, { newVault = it }, { newVault = null }) {
                    placePicker.launch(DOCUMENTS)
                }
                bin != null -> TrashScreen(editor, bin)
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
