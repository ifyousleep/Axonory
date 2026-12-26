package com.ifyou.axonory.ui

import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.*
import androidx.compose.ui.res.stringResource
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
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
import com.ifyou.axonory.ui.notes.NoteEditor
import com.ifyou.axonory.ui.projects.ProjectQuestion
import com.ifyou.axonory.ui.projects.ProjectScreen
import com.ifyou.axonory.ui.trash.RemovalDialog
import com.ifyou.axonory.ui.trash.TrashScreen
import com.ifyou.axonory.ui.vault.NewVaultScreen
import com.ifyou.axonory.ui.vault.VaultActions
import com.ifyou.axonory.ui.vault.VaultHome
import com.ifyou.axonory.ui.vault.VaultLossDialog
import com.ifyou.axonory.window.Route
import kotlinx.serialization.Serializable

@Serializable
internal sealed interface ScreenKey : NavKey {
    @Serializable data object Home : ScreenKey
    @Serializable data class Project(val projectName: String?) : ScreenKey
    @Serializable data class Review(val entryId: String) : ScreenKey
    @Serializable data class NoteEditor(val path: String, val sessionId: Int) : ScreenKey
    @Serializable data object Trash : ScreenKey
    @Serializable data class Form(val kind: String) : ScreenKey
    @Serializable data object Capture : ScreenKey
    @Serializable data object NewVault : ScreenKey
}

internal fun buildBackStack(
    projectOpen: Boolean,
    projectName: String?,
    panes: Boolean,
    active: ScreenKey,
): List<ScreenKey> = buildList {
    add(ScreenKey.Home)
    val isChildScreen = active !is ScreenKey.Home && active !is ScreenKey.Project
    if (projectOpen && !panes && isChildScreen) {
        add(ScreenKey.Project(projectName))
    }
    if (active != ScreenKey.Home) add(active)
}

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
        open = { folderPicker.launch(DOCUMENTS_TREE_URI) }, import = { picker.launch(null) }, export = { exportPicker.launch(null) }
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
        val thought = editor.inbox.thought
        val form = editor.forms.form
        val entry = editor.inbox.entry
        val panes = tall && wide && place?.route is Route.Folder
        val projectOpen = place?.project != null || place?.route == Route.Loose
        val name = newVault
        val active: ScreenKey = when {
            name != null -> ScreenKey.NewVault
            thought != null -> ScreenKey.Capture
            form != null -> ScreenKey.Form(form.kind::class.simpleName.orEmpty())
            place?.route == Route.Trash -> ScreenKey.Trash
            doc != null -> ScreenKey.NoteEditor(doc.id.path, editor.notes.opened)
            entry != null -> ScreenKey.Review(entry)
            projectOpen -> ScreenKey.Project(place.project)
            else -> ScreenKey.Home
        }
        val backStack = remember(projectOpen, place?.project, panes, active) {
            buildBackStack(projectOpen, place?.project, panes, active)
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
            entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator()),
            sceneStrategies = remember(twoPaneStrategy) { listOf(twoPaneStrategy) },
            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(150)) },
            popTransitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(150)) },
            entryProvider = entryProvider {
                entry<ScreenKey.Home>(metadata = TwoPaneScene.listPane()) {
                    VaultHome(editor, lists, actions, appearance)
                }
                entry<ScreenKey.Project> {
                    ProjectScreen(editor, lists)
                }
                entry<ScreenKey.Review> { key ->
                    ReviewScreen(editor, key.entryId)
                }
                entry<ScreenKey.NoteEditor>(metadata = TwoPaneScene.detailPane()) {
                    doc?.let { NoteEditor(editor, it, beside = panes) }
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
