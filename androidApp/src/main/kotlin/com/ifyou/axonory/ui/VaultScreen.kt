package com.ifyou.axonory.ui

import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Surface
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.navigation3.runtime.NavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import androidx.window.core.layout.WindowSizeClass
import com.ifyou.axonory.R
import com.ifyou.axonory.drafts.DraftIntent
import com.ifyou.axonory.files.AppearancePreferences
import com.ifyou.axonory.files.DOCUMENTS_TREE_URI
import com.ifyou.axonory.forms.FormKind
import com.ifyou.axonory.texts.displayTitle
import com.ifyou.axonory.ui.drafts.DiscardDialog
import com.ifyou.axonory.ui.forms.FormScreen
import com.ifyou.axonory.ui.inbox.CaptureScreen
import com.ifyou.axonory.ui.inbox.PageInboxNotices
import com.ifyou.axonory.ui.inbox.ReviewScreen
import com.ifyou.axonory.ui.notes.FilePreview
import com.ifyou.axonory.ui.notes.NoteScreen
import com.ifyou.axonory.ui.projects.ProjectQuestion
import com.ifyou.axonory.ui.projects.ProjectScreen
import com.ifyou.axonory.ui.projects.TaskCardScreen
import com.ifyou.axonory.ui.search.SearchScreen
import com.ifyou.axonory.ui.trash.RemovalDialog
import com.ifyou.axonory.ui.trash.TrashScreen
import com.ifyou.axonory.ui.vault.NewVaultScreen
import com.ifyou.axonory.ui.vault.VaultActions
import com.ifyou.axonory.ui.vault.VaultHome
import com.ifyou.axonory.ui.vault.VaultLossDialog
import com.ifyou.axonory.window.Pick
import com.ifyou.axonory.window.Place
import com.ifyou.axonory.window.Route
import com.ifyou.axonory.window.trail

internal fun buildBackStack(
    projectOpen: Boolean,
    projectName: String?,
    active: ScreenKey,
    taskCard: ScreenKey.TaskCard? = null,
    sourceFile: ScreenKey.NoteEditor? = null,
    /** The cards whose links have led here, the first one first. The project below them is that of the first one. */
    trail: List<ScreenKey.TaskCard> = emptyList(),
    reviewEntryId: String? = null,
    openNote: ScreenKey.NoteEditor? = null,
    returnFrom: Place? = null,
    usesOriginBack: Boolean = returnFrom != null && sourceFile == null,
): List<ScreenKey> = buildList {
    add(ScreenKey.Home)
    if (active == ScreenKey.Home) return@buildList
    val origin = returnFrom?.takeIf { trail.isEmpty() && usesOriginBack && active.canReturnToOrigin() }
    if (origin != null) {
        addReturnLayer(origin, active)
    } else if (active !is ScreenKey.Project) {
        if (sourceFile != null) {
            add(sourceFile)
        } else if (projectOpen) {
            add(ScreenKey.Project(projectName))
        }
        addAll(trail)
        if (taskCard != null && active !is ScreenKey.TaskCard) add(taskCard)
    }
    if (reviewEntryId != null && active !is ScreenKey.Review) {
        add(ScreenKey.Review(reviewEntryId))
    }
    if (openNote != null && active !is ScreenKey.NoteEditor) {
        add(openNote)
    }
    add(active)
}

private fun ScreenKey.canReturnToOrigin() =
    this is ScreenKey.TaskCard || this is ScreenKey.Project || this is ScreenKey.NoteEditor || this is ScreenKey.Review

private fun MutableList<ScreenKey>.addReturnLayer(returnFrom: Place, active: ScreenKey) {
    val originProject = returnFrom.project
    val originCard = returnFrom.card
    when {
        returnFrom.route is Route.Folder -> Unit

        originProject != null && active !is ScreenKey.Project -> {
            add(ScreenKey.Project(originProject))
            if (originCard != null && !returnFrom.opensText && active !is ScreenKey.TaskCard) {
                add(ScreenKey.TaskCard(originProject, originCard))
            }
        }

        returnFrom.route == Route.Loose && active !is ScreenKey.Project -> add(ScreenKey.Project(null))

        returnFrom.route == Route.Inbox && originCard != null && active !is ScreenKey.Review -> add(ScreenKey.Review(originCard))
    }
}
private fun FormKind.keyName() = when (this) {
    FormKind.Task -> "task"
    FormKind.Project -> "project"
    FormKind.Note -> "note"
    is FormKind.Move -> "move"
}

private const val PAGE_LEAVES_MS = 250
private val EnterEasing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f)
private val ExitEasing = CubicBezierEasing(0.3f, 0.0f, 0.8f, 0.15f)

/** Null when the place is no card of a task. */
private fun Place.key(depth: Int) = project?.takeIf { !opensText }?.let { name -> card?.let { ScreenKey.TaskCard(name, it, depth) } }

/** Two pages overlap while one replaces the other, so neither may be seen through. */
private fun opaquePage() = NavEntryDecorator<ScreenKey> { entry -> Surface(Modifier.fillMaxSize()) { entry.Content() } }

@Composable
private fun HomeBackHandler(editor: Editor, isHome: Boolean) {
    val navState = rememberNavigationEventState(currentInfo = NavigationEventInfo.None)
    val hasBack = isHome && (editor.session.place?.back(editor.session.own != null) != null || editor.busy)
    NavigationBackHandler(
        state = navState,
        isBackEnabled = hasBack,
        onBackCompleted = { if (!editor.busy) editor.navigator.back() },
    )
}

@Composable
private fun NoteOrPreview(editor: Editor, key: ScreenKey.NoteEditor, isSourcePreview: Boolean, cardId: String?, beside: Boolean) {
    val lastCard = remember { arrayOfNulls<String>(1) }
    val doc = editor.notes.document
    val activeDoc = doc?.takeIf { it.id.path == key.path && editor.notes.opened == key.sessionId }
    if (activeDoc != null) {
        lastCard[0] = null
    } else if (isSourcePreview && cardId != null) {
        lastCard[0] = cardId
    }
    val previewId = lastCard[0]
    if (activeDoc == null && previewId != null) {
        FilePreview(key.path, editor.notes.preview(previewId))
    } else {
        NoteScreen(editor, key, beside = beside)
    }
}

@Composable
internal fun VaultScreen(editor: Editor, appearance: AppearancePreferences? = null) {
    val doc = editor.notes.document
    val canceledMessage = stringResource(R.string.selection_canceled)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        if (it != null) editor.vaults.importFrom(it) else editor.showMessage(canceledMessage)
    }
    val exportPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        if (it != null) editor.vaults.export(it)
    }
    val newVaultState = rememberSaveable { mutableStateOf<String?>(null) }
    val copyingState = rememberSaveable { mutableStateOf(false) }
    val placePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        val name = newVaultState.value
        if (it != null && name != null) {
            newVaultState.value = null
            editor.vaults.createIn(it, name.trim(), copyingState.value)
        } // Without a place the name stays in the form.
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        if (it != null) editor.vaults.openIn(it)
    }
    val defaultVault = stringResource(R.string.vault_default_name)
    val actions = remember(editor, defaultVault, picker, exportPicker, folderPicker, newVaultState, copyingState) {
        VaultActions(
            create = { copy ->
                copyingState.value = copy
                newVaultState.value = defaultVault
            },
            open = { folderPicker.launch(DOCUMENTS_TREE_URI) },
            import = { picker.launch(null) },
            export = { exportPicker.launch(null) },
        )
    }
    val place = editor.session.place
    val vault = editor.session.storage?.key ?: editor.vaults.place.vault
    val lists = rememberVaultLists(vault, editor.session.board?.projects, place?.project)
    val back = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    var pressed by remember { mutableStateOf(false) }
    val windowSizeClass = currentWindowAdaptiveInfoV2().windowSizeClass
    val tall = windowSizeClass.isHeightAtLeastBreakpoint(WindowSizeClass.HEIGHT_DP_MEDIUM_LOWER_BOUND)
    val wide = windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND)
    BusyProvider(editor) {
        editor.trash.state.removing?.let { RemovalDialog(it, !editor.busy, editor.trash::send) }
        editor.drafts.state.discarding?.let {
            DiscardDialog(it.displayTitle, !editor.busy, { editor.drafts.send(DraftIntent.Keep) }) {
                editor.drafts.send(DraftIntent.Discard)
            }
        }
        editor.projects.asking?.let { asking ->
            ProjectQuestion(
                asking,
                editor.projects::keep,
                create = { id -> editor.forms.propose(FormKind.Project, assign = id) },
                assign = editor.projects::assign,
            )
        }
        editor.vaults.loss?.let { VaultLossDialog(editor.vaults, it) { actions.create(true) } }
        // Each screen decides what stands above the system bar at the bottom. The keyboard shortens all of them.
        // Otherwise a text field takes the first Back to drop its selection or focus. Escape never leaves the app.
        Box(
            Modifier.fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))
                .imePadding().onPreviewKeyEvent {
                    val isCommandK = (it.isCtrlPressed || it.isMetaPressed) && it.key == Key.K
                    if (isCommandK && it.type == KeyEventType.KeyDown) {
                        val canSearch = editor.session.storage != null && !editor.busy &&
                            editor.inbox.thought == null && editor.forms.form == null &&
                            editor.trash.state.removing == null && editor.drafts.state.discarding == null &&
                            editor.projects.asking == null && editor.vaults.loss == null &&
                            newVaultState.value == null
                        if (canSearch) {
                            editor.search.toggle()
                            return@onPreviewKeyEvent true
                        }
                    }
                    if (it.key != Key.Back && (it.key != Key.Escape || back?.hasEnabledCallbacks() != true)) {
                        return@onPreviewKeyEvent false
                    }
                    // A release alone belongs to a menu or dialog that has just closed.
                    val released = pressed && it.type == KeyEventType.KeyUp && !it.nativeKeyEvent.isCanceled
                    pressed = it.type == KeyEventType.KeyDown
                    if (released) back?.onBackPressed()
                    true
                },
        ) {
            val thought = editor.inbox.thought
            val form = editor.forms.form
            val entry = editor.inbox.entry
            // What a link has opened lies on the card with the link, and all of them on the list of the first card.
            val trail = remember(place) { place?.trail?.toList().orEmpty().reversed() }
            val root = trail.firstOrNull() ?: place
            val cards = trail.mapIndexedNotNull { depth, card -> card.key(depth) }
            val taskCard = place?.key(trail.size)
            val folderPanes = tall && wide && place?.route is Route.Folder && trail.isEmpty()
            val projectOpen = root?.project != null || root?.route == Route.Loose
            val projectName = root?.project
            val name = newVaultState.value
            val openNote = doc?.let { ScreenKey.NoteEditor(it.id.path, editor.notes.opened) }
            val active: ScreenKey = when {
                name != null -> ScreenKey.NewVault
                editor.search.open -> ScreenKey.Search
                thought != null -> ScreenKey.Capture
                form != null -> ScreenKey.Form(form.kind.keyName())
                place?.route == Route.Trash -> ScreenKey.Trash
                openNote != null -> openNote
                entry != null -> ScreenKey.Review(entry)
                taskCard != null -> taskCard
                place?.project != null || place?.route == Route.Loose -> ScreenKey.Project(place.project)
                else -> ScreenKey.Home
            }
            // Place.back returns directly to the file when its task card was opened from Files.
            val origin = root?.from
            val rootCard = cards.firstOrNull() ?: taskCard
            val taskPath = editor.session.task?.path
            val sourceFile = if (rootCard != null && origin?.route is Route.Folder) {
                (origin.pick as? Pick.Note)?.takeIf { cards.isNotEmpty() || (taskPath != null && it.path == taskPath) }
                    ?.let { ScreenKey.NoteEditor(it.path, editor.notes.opened + 1) }
            } else {
                null
            }
            val usesOriginBack = origin != null && sourceFile == null && place?.route !is Route.Folder
            val rawBackStack =
                remember(projectOpen, projectName, taskCard, active, sourceFile, cards, entry, openNote, origin, usesOriginBack) {
                    buildBackStack(
                        projectOpen,
                        projectName,
                        active,
                        taskCard,
                        sourceFile,
                        cards,
                        reviewEntryId = entry,
                        openNote = openNote,
                        returnFrom = origin,
                        usesOriginBack = usesOriginBack,
                    )
                }
            var pendingPopFrom by remember { mutableStateOf<List<ScreenKey>?>(null) }
            val optimisticPop = pendingPopFrom != null && pendingPopFrom == rawBackStack && editor.busy
            SideEffect {
                if (pendingPopFrom != null && !optimisticPop) pendingPopFrom = null
            }
            val backStack = remember(rawBackStack, optimisticPop) {
                if (optimisticPop) rawBackStack.dropLast(1) else rawBackStack
            }
            val paired = folderPanes || (tall && wide && trail.isEmpty() && (entry != null || (taskCard != null && sourceFile == null)))
            val twoPaneStrategy = rememberTwoPaneSceneStrategy<ScreenKey>(enabled = paired)
            val saveableDecorator = rememberSaveableStateHolderNavEntryDecorator<ScreenKey>()
            val entryDecorators = remember(saveableDecorator) { listOf(saveableDecorator, opaquePage()) }
            val folderPanesState = rememberUpdatedState(folderPanes)
            val sourceFileState = rememberUpdatedState(sourceFile)
            val rootCardState = rememberUpdatedState(rootCard?.noteId)
            val entryProvider = remember(editor, lists, actions, appearance, newVaultState, copyingState, placePicker) {
                entryProvider<ScreenKey> {
                    entry<ScreenKey.Home>(metadata = TwoPaneScene.listPane(PaneList.HOME)) {
                        VaultHome(editor, lists, actions, appearance, beside = folderPanesState.value)
                    }
                    entry<ScreenKey.Project>(metadata = TwoPaneScene.listPane(PaneList.PROJECT)) { key ->
                        ProjectScreen(editor, lists, key.projectName)
                    }
                    entry<ScreenKey.TaskCard>(metadata = TwoPaneScene.detailPane(PaneList.PROJECT)) { key ->
                        TaskCardScreen(editor, key.noteId)
                    }
                    entry<ScreenKey.Review>(metadata = TwoPaneScene.detailPane(PaneList.HOME)) { key ->
                        ReviewScreen(editor, key.entryId)
                    }
                    entry<ScreenKey.NoteEditor>(metadata = TwoPaneScene.detailPane(PaneList.HOME)) { key ->
                        NoteOrPreview(
                            editor,
                            key,
                            isSourcePreview = key == sourceFileState.value,
                            cardId = rootCardState.value,
                            beside = folderPanesState.value,
                        )
                    }
                    entry<ScreenKey.Trash> { TrashScreen(editor) }
                    entry<ScreenKey.Search> { SearchScreen(editor) }
                    entry<ScreenKey.Form> { FormScreen(editor) }
                    entry<ScreenKey.Capture> { CaptureScreen(editor) }
                    entry<ScreenKey.NewVault> {
                        Lasting(newVaultState.value) { current, live ->
                            NewVaultScreen(
                                current,
                                copyingState.value,
                                LocalVisualBusy.current || !live,
                                { newVaultState.value = it },
                                { newVaultState.value = null },
                            ) {
                                if (!editor.busy) placePicker.launch(DOCUMENTS_TREE_URI)
                            }
                        }
                    }
                }
            }
            // The forms and the review ask before they go and have handlers of their own.
            HomeBackHandler(editor, isHome = active == ScreenKey.Home)
            NavDisplay(
                backStack = backStack,
                modifier = Modifier.fillMaxSize(),
                onBack = {
                    when (val top = backStack.lastOrNull()) {
                        ScreenKey.NewVault -> newVaultState.value = null

                        ScreenKey.Search -> editor.search.close()

                        ScreenKey.Capture -> if (!editor.busy) editor.inbox.drop()

                        is ScreenKey.Form -> if (!editor.busy) editor.forms.close()

                        is ScreenKey.Review -> if (!editor.busy) editor.inbox.leave(top.entryId)

                        else -> if (!editor.busy) {
                            pendingPopFrom = rawBackStack
                            editor.navigator.back()
                        }
                    }
                },
                entryDecorators = entryDecorators,
                sceneStrategies = remember(twoPaneStrategy) { listOf(twoPaneStrategy) },
                transitionSpec = {
                    slideInHorizontally(tween(280, easing = EnterEasing)) { it / 5 } +
                        fadeIn(tween(200, easing = LinearOutSlowInEasing)) togetherWith
                        slideOutHorizontally(tween(250, easing = EnterEasing)) { -it / 10 } +
                        fadeOut(tween(150, easing = ExitEasing))
                },
                popTransitionSpec = {
                    slideInHorizontally(tween(250, easing = EnterEasing)) { -it / 10 } +
                        fadeIn(tween(200, easing = LinearOutSlowInEasing)) togetherWith
                        slideOutHorizontally(tween(220, easing = ExitEasing)) { it / 5 } +
                        fadeOut(tween(150, easing = ExitEasing))
                },
                // The page leaves with the finger and uncovers the one below, which shifts gently into place.
                predictivePopTransitionSpec = { edge ->
                    val side = if (edge == NavigationEvent.EDGE_RIGHT) -1 else 1
                    slideInHorizontally(tween(PAGE_LEAVES_MS, easing = LinearEasing)) { -it * side / 10 } togetherWith
                        slideOutHorizontally(tween(PAGE_LEAVES_MS, easing = LinearEasing)) { it * side }
                },
                entryProvider = entryProvider,
            )
            if ((active is ScreenKey.Project || active is ScreenKey.TaskCard) && editor.session.captured != null) {
                PageInboxNotices(editor)
            }
            BusyIndicatorOverlay(Modifier.align(Alignment.TopCenter))
        }
    }
}
