package com.ifyou.axonory.ui

import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.navigation3.runtime.NavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import androidx.window.core.layout.WindowSizeClass
import com.ifyou.axonory.R
import com.ifyou.axonory.files.AppearancePreferences
import com.ifyou.axonory.files.DOCUMENTS_TREE_URI
import com.ifyou.axonory.ui.forms.CreationScreen
import com.ifyou.axonory.ui.forms.PathScreen
import com.ifyou.axonory.ui.inbox.CaptureScreen
import com.ifyou.axonory.ui.inbox.ReviewScreen
import com.ifyou.axonory.ui.notes.FilePreview
import com.ifyou.axonory.ui.notes.NoteEditor
import com.ifyou.axonory.ui.projects.ProjectQuestion
import com.ifyou.axonory.ui.projects.ProjectScreen
import com.ifyou.axonory.ui.projects.TaskCardScreen
import com.ifyou.axonory.ui.trash.RemovalDialog
import com.ifyou.axonory.ui.trash.TrashScreen
import com.ifyou.axonory.ui.vault.NewVaultScreen
import com.ifyou.axonory.ui.vault.VaultActions
import com.ifyou.axonory.ui.vault.VaultHome
import com.ifyou.axonory.ui.vault.VaultLossDialog
import com.ifyou.axonory.window.Pick
import com.ifyou.axonory.window.Route
import kotlinx.serialization.Serializable

internal fun buildBackStack(
    projectOpen: Boolean,
    projectName: String?,
    panes: Boolean,
    active: ScreenKey,
    taskCardId: String? = null,
    sourceFile: ScreenKey.NoteEditor? = null,
): List<ScreenKey> = buildList {
    add(ScreenKey.Home)
    val isBelowProject = active !is ScreenKey.Home && active !is ScreenKey.Project
    if (sourceFile != null && isBelowProject) {
        add(sourceFile)
    } else if (projectOpen && !panes && isBelowProject) {
        add(ScreenKey.Project(projectName))
    }
    val isBelowTaskCard = isBelowProject && active !is ScreenKey.TaskCard
    val hasTaskCard = projectOpen && projectName != null && taskCardId != null
    if (hasTaskCard && !panes && isBelowTaskCard) {
        add(ScreenKey.TaskCard(projectName, taskCardId))
    }
    if (active != ScreenKey.Home) add(active)
}

private const val PAGE_LEAVES_MS = 250

/** Two pages overlap while one replaces the other, so neither may be seen through. */
private fun opaquePage() = NavEntryDecorator<ScreenKey> { entry -> Surface(Modifier.fillMaxSize()) { entry.Content() } }

@Composable
internal fun VaultScreen(editor: Editor, appearance: AppearancePreferences? = null) {
    val doc = editor.notes.document
    val enabled = !editor.busy
    val canceledMessage = stringResource(R.string.selection_canceled)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        if (it != null) editor.vaults.importFrom(it) else editor.showMessage(canceledMessage)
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
    val defaultVault = stringResource(R.string.vault_default_name)
    val actions = VaultActions(
        create = { copy ->
            copying = copy
            newVault = defaultVault
        },
        open = { folderPicker.launch(DOCUMENTS_TREE_URI) },
        import = { picker.launch(null) },
        export = { exportPicker.launch(null) },
    )
    editor.trash.state.removing?.let { RemovalDialog(it, enabled, editor.trash::send) }
    editor.projects.asking?.let { ProjectQuestion(editor, it) }
    editor.vaults.loss?.let { VaultLossDialog(editor.vaults, it) { actions.create(true) } }
    val place = editor.session.place
    val lists = key(editor.session.own?.identity) { rememberSaveableStateHolder() }
    val back = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    var pressed by remember { mutableStateOf(false) }
    val windowSizeClass = currentWindowAdaptiveInfoV2().windowSizeClass
    val tall = windowSizeClass.isHeightAtLeastBreakpoint(WindowSizeClass.HEIGHT_DP_MEDIUM_LOWER_BOUND)
    val wide = windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND)
    // Each screen decides what stands above the system bar at the bottom. The keyboard shortens all of them.
    // Otherwise a text field takes the first Back to drop its selection or focus. Escape never leaves the app.
    Column(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))
            .imePadding().onPreviewKeyEvent {
                if (it.key != Key.Back && (it.key != Key.Escape || back?.hasEnabledCallbacks() != true)) return@onPreviewKeyEvent false
                // A release alone belongs to a menu or dialog that has just closed.
                val released = pressed && it.type == KeyEventType.KeyUp && !it.nativeKeyEvent.isCanceled
                pressed = it.type == KeyEventType.KeyDown
                if (released) back?.onBackPressed()
                true
            },
    ) {
        if (!enabled && !editor.notes.saving) LinearProgressIndicator(Modifier.fillMaxWidth())
        val thought = editor.inbox.thought
        val form = editor.forms.form
        val entry = editor.inbox.entry
        val panes = tall && wide && place?.route is Route.Folder
        val projectOpen = place?.project != null || place?.route == Route.Loose
        val projectName = place?.project
        val taskCardId = if (projectName != null && !place.opensText) place.card else null
        val name = newVault
        val active: ScreenKey = when {
            name != null -> ScreenKey.NewVault
            thought != null -> ScreenKey.Capture
            form != null -> ScreenKey.Form(form.kind::class.simpleName.orEmpty())
            place?.route == Route.Trash -> ScreenKey.Trash
            doc != null -> ScreenKey.NoteEditor(doc.id.path, editor.notes.opened)
            entry != null -> ScreenKey.Review(entry)
            projectOpen && projectName != null && taskCardId != null -> ScreenKey.TaskCard(projectName, taskCardId)
            projectOpen -> ScreenKey.Project(projectName)
            else -> ScreenKey.Home
        }
        // Place.back returns directly to the file when its task card was opened from Files.
        val origin = place?.from
        val sourceFile = if (taskCardId != null && origin?.route is Route.Folder) {
            (origin.pick as? Pick.Note)?.let { ScreenKey.NoteEditor(it.path, editor.notes.opened) }
        } else {
            null
        }
        val backStack = remember(projectOpen, projectName, taskCardId, panes, active, sourceFile) {
            buildBackStack(projectOpen, projectName, panes, active, taskCardId, sourceFile)
        }
        val twoPaneStrategy = rememberTwoPaneSceneStrategy<ScreenKey>(enabled = panes)
        val navState = rememberNavigationEventState(currentInfo = NavigationEventInfo.None)
        // The forms and the review ask before they go and have handlers of their own.
        NavigationBackHandler(
            state = navState,
            isBackEnabled = active == ScreenKey.Home && (place?.back(editor.session.own != null) != null || editor.busy),
            onBackCompleted = { if (enabled) editor.navigator.back() },
        )
        NavDisplay(
            backStack = backStack,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            onBack = { if (enabled) editor.navigator.back() },
            entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator(), remember { opaquePage() }),
            sceneStrategies = remember(twoPaneStrategy) { listOf(twoPaneStrategy) },
            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(150)) },
            popTransitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(150)) },
            // The page leaves with the finger and uncovers the one below, which stays still.
            predictivePopTransitionSpec = { edge ->
                val side = if (edge == NavigationEvent.EDGE_RIGHT) -1 else 1
                EnterTransition.None togetherWith slideOutHorizontally(tween(PAGE_LEAVES_MS, easing = LinearEasing)) { it * side }
            },
            entryProvider = entryProvider {
                entry<ScreenKey.Home>(metadata = TwoPaneScene.listPane()) {
                    VaultHome(editor, lists, actions, appearance)
                }
                entry<ScreenKey.Project> { key ->
                    ProjectScreen(editor, lists, key.projectName)
                }
                entry<ScreenKey.TaskCard> { key ->
                    TaskCardScreen(editor, key.projectName, key.noteId)
                }
                entry<ScreenKey.Review> { key ->
                    ReviewScreen(editor, key.entryId)
                }
                entry<ScreenKey.NoteEditor>(metadata = TwoPaneScene.detailPane()) { key ->
                    if (key == sourceFile && taskCardId != null) {
                        FilePreview(key.path, editor.notes.preview(taskCardId))
                    } else if (doc != null && key.path == doc.id.path && key.sessionId == editor.notes.opened) {
                        NoteEditor(editor, doc, beside = panes)
                    }
                }
                entry<ScreenKey.Trash> { TrashScreen(editor) }
                entry<ScreenKey.Form> {
                    form?.let { if (it.plain) PathScreen(editor, it) else CreationScreen(editor, it) }
                }
                entry<ScreenKey.Capture> {
                    thought?.let { CaptureScreen(editor, it) }
                }
                entry<ScreenKey.NewVault> {
                    name?.let { current ->
                        NewVaultScreen(current, copying, editor.busy, { newVault = it }, { newVault = null }) {
                            placePicker.launch(DOCUMENTS_TREE_URI)
                        }
                    }
                }
            },
        )
    }
}
