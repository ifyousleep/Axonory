package com.ifyou.axonory.ui

import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.ifyou.axonory.files.DriveAuth
import com.ifyou.axonory.forms.FormKind
import com.ifyou.axonory.texts.discoveredFiles
import com.ifyou.axonory.texts.displayTitle
import com.ifyou.axonory.ui.common.Question
import com.ifyou.axonory.ui.drafts.DiscardDialog
import com.ifyou.axonory.ui.forms.FormScreen
import com.ifyou.axonory.ui.inbox.CaptureScreen
import com.ifyou.axonory.ui.inbox.PageInboxNotices
import com.ifyou.axonory.ui.inbox.ReviewScreen
import com.ifyou.axonory.ui.notes.Below
import com.ifyou.axonory.ui.notes.FilePreview
import com.ifyou.axonory.ui.notes.FilesScreen
import com.ifyou.axonory.ui.notes.NoteScreen
import com.ifyou.axonory.ui.notes.PagePreview
import com.ifyou.axonory.ui.projects.ProjectQuestion
import com.ifyou.axonory.ui.projects.ProjectScreen
import com.ifyou.axonory.ui.projects.TaskCardScreen
import com.ifyou.axonory.ui.search.SearchScreen
import com.ifyou.axonory.ui.trash.RemovalDialog
import com.ifyou.axonory.ui.trash.TrashScreen
import com.ifyou.axonory.ui.vault.AboutVaultScreen
import com.ifyou.axonory.ui.vault.BackupScreen
import com.ifyou.axonory.ui.vault.CopiesScreen
import com.ifyou.axonory.ui.vault.NewVaultScreen
import com.ifyou.axonory.ui.vault.SettingsScreen
import com.ifyou.axonory.ui.vault.VaultActions
import com.ifyou.axonory.ui.vault.VaultHome
import com.ifyou.axonory.ui.vault.VaultLossDialog
import com.ifyou.axonory.ui.vault.VaultPage
import com.ifyou.axonory.window.Area
import com.ifyou.axonory.window.Pick
import com.ifyou.axonory.window.Place
import com.ifyou.axonory.window.Route
import com.ifyou.axonory.window.folders
import com.ifyou.axonory.window.projectFolders
import com.ifyou.axonory.window.trail

internal fun buildBackStack(
    projectOpen: Boolean,
    projectName: String?,
    active: ScreenKey,
    taskCard: ScreenKey.TaskCard? = null,
    sourceFile: ScreenKey.NoteEditor? = null,
    /** The cards and pages whose links have led here, the first one first. The project below them is that of the first one. */
    trail: List<ScreenKey> = emptyList(),
    reviewEntryId: String? = null,
    openNote: ScreenKey.NoteEditor? = null,
    returnFrom: Place? = null,
    usesOriginBack: Boolean = returnFrom != null && sourceFile == null,
    /** The pages about the vault, the first one first. They cover the place, and whatever is written over them leads back to them. */
    tools: List<ScreenKey.Tool> = emptyList(),
    /** The open folder below everything else, and those above it. */
    folders: List<ScreenKey.Files> = emptyList(),
    /** The folders that are open among the notes of the project, the outer one first. */
    projectFolders: List<String> = emptyList(),
): List<ScreenKey> = buildList {
    add(ScreenKey.Home)
    if (active == ScreenKey.Home) return@buildList
    addAll(folders.filter { it != active })
    val origin = returnFrom?.takeIf { trail.isEmpty() && usesOriginBack && active.canReturnToOrigin() }
    if (origin != null) {
        addReturnLayer(origin, active)
        addOriginOverlayLayers(projectOpen, projectName, active, taskCard, openNote)
        if (active is ScreenKey.Project && active.folder != null) addProjectLayers(active.projectName, 0, projectFolders, active)
    } else if (active is ScreenKey.Project) {
        if (active.folder != null) addProjectLayers(active.projectName, active.searchSession, projectFolders, active)
    } else {
        if (sourceFile != null) {
            add(sourceFile)
        } else if (projectOpen) {
            addProjectLayers(projectName, 0, projectFolders, active)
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
    addAll(tools.filter { it != active })
    add(active)
}

internal fun buildSearchResultStack(
    originStack: List<ScreenKey>,
    searchKey: ScreenKey.Search,
    openedProject: Boolean,
    projectName: String?,
    active: ScreenKey,
    taskCard: ScreenKey.TaskCard? = null,
    sourceFile: ScreenKey.NoteEditor? = null,
    trail: List<ScreenKey> = emptyList(),
    reviewEntryId: String? = null,
    openNote: ScreenKey.NoteEditor? = null,
    projectFolders: List<String> = emptyList(),
): List<ScreenKey> = buildList {
    addAll(originStack.filterNot { it is ScreenKey.Tool || it is ScreenKey.Search })
    add(searchKey)
    if (active == searchKey) return@buildList
    if (active is ScreenKey.Project) {
        if (openedProject && active.folder != null) addProjectLayers(projectName, searchKey.sessionId, projectFolders, active)
    } else {
        if (sourceFile != null) {
            add(sourceFile)
        } else if (openedProject) {
            addProjectLayers(projectName, searchKey.sessionId, projectFolders, active)
        }
        addAll(trail)
        if (taskCard != null && active !is ScreenKey.TaskCard) add(taskCard)
    }
    if (reviewEntryId != null && active !is ScreenKey.Review) {
        add(ScreenKey.Review(reviewEntryId, searchKey.sessionId))
    }
    if (openNote != null && active !is ScreenKey.NoteEditor) {
        add(openNote)
    }
    add(active)
}

/** The page of the project and those of its open folders. */
private fun MutableList<ScreenKey>.addProjectLayers(project: String?, search: Int, folders: List<String>, active: ScreenKey) {
    for (folder in listOf(null) + folders) {
        val key = ScreenKey.Project(project, search, folder)
        if (key != active && key !in this) add(key)
    }
}

private fun ScreenKey.canReturnToOrigin() = this != ScreenKey.Home && this !is ScreenKey.Files

private fun MutableList<ScreenKey>.addOriginOverlayLayers(
    projectOpen: Boolean,
    projectName: String?,
    active: ScreenKey,
    taskCard: ScreenKey.TaskCard?,
    openNote: ScreenKey.NoteEditor?,
) {
    val isLeaf = active is ScreenKey.Project || active is ScreenKey.TaskCard ||
        active is ScreenKey.NoteEditor || active is ScreenKey.Review
    val showsProject = projectOpen && taskCard == null && openNote == null
    if (showsProject && !isLeaf) {
        val currentProject = ScreenKey.Project(projectName)
        if (lastOrNull() != currentProject) add(currentProject)
    }
    if (taskCard != null && active !is ScreenKey.TaskCard && lastOrNull() != taskCard) {
        add(taskCard)
    }
}

private fun MutableList<ScreenKey>.addReturnLayer(returnFrom: Place, active: ScreenKey) {
    val originProject = returnFrom.project
    val originCard = returnFrom.card
    when {
        returnFrom.route is Route.Folder -> Unit

        originProject != null -> {
            addProjectLayers(originProject, 0, returnFrom.projectFolders, active)
            if (originCard != null && !returnFrom.opensText) {
                val cardKey = ScreenKey.TaskCard(originProject, originCard)
                if (cardKey != active) add(cardKey)
            }
        }

        returnFrom.route == Route.Loose -> {
            val looseKey = ScreenKey.Project(null)
            if (looseKey != active) add(looseKey)
        }

        returnFrom.route == Route.Inbox && originCard != null -> {
            val reviewKey = ScreenKey.Review(originCard)
            if (reviewKey != active) add(reviewKey)
        }
    }
}
private fun FormKind.keyName() = when (this) {
    FormKind.Task -> "task"
    FormKind.Project -> "project"
    FormKind.Note -> "note"
    FormKind.Folder -> "folder"
    is FormKind.Move -> "move"
}

private const val PAGE_LEAVES_MS = 250

/** Null when the place is no card of a task. */
private fun Place.key(depth: Int, searchSession: Int = 0) =
    project?.takeIf { !opensText }?.let { name -> card?.let { ScreenKey.TaskCard(name, it, depth, searchSession) } }

/** The keys of the [trail]. A note gets the session that it will have when the way back opens it again,
 * so that the page below is the same one that comes back. */
internal fun trailKeys(
    trail: List<Place>,
    opened: Int,
    searchSession: Int = 0,
    path: (id: String) -> String?,
): List<Pair<ScreenKey, Place>> {
    var session = opened
    return trail.withIndex().reversed().mapNotNull { (depth, place) ->
        val key = place.key(depth, searchSession)
            ?: ((place.pick as? Pick.Note)?.path ?: place.card?.let(path))?.let { ScreenKey.NoteEditor(it, ++session) }
        key?.let { it to place }
    }.reversed()
}

/** Two pages overlap while one replaces the other, so neither may be seen through. */
private fun opaquePage() = NavEntryDecorator<ScreenKey> { entry -> Surface(Modifier.fillMaxSize()) { entry.Content() } }

@Composable
private fun HomeBackHandler(editor: Editor, isHome: Boolean, hubOpen: Boolean, closeHub: () -> Unit) {
    val navState = rememberNavigationEventState(currentInfo = NavigationEventInfo.None)
    val hasBack = isHome && (hubOpen || editor.session.place?.back(editor.session.own != null) != null || editor.busy)
    NavigationBackHandler(
        state = navState,
        isBackEnabled = hasBack,
        onBackCompleted = {
            if (!editor.busy) {
                if (hubOpen) closeHub() else editor.navigator.back()
            }
        },
    )
}

/** Below is set for a key under a card or page. Its note is closed, so the gesture shows how it was left. */
@Composable
private fun NoteOrPreview(editor: Editor, key: ScreenKey.NoteEditor, below: Place?, beside: Boolean) {
    val last = remember { arrayOfNulls<Below>(1) }
    val open = editor.notes.document?.id?.path == key.path && editor.notes.opened == key.sessionId
    if (open) {
        last[0] = null
    } else if (below != null) {
        last[0] = editor.notes.below(below)
    }
    val left = last[0]
    when {
        left == null -> NoteScreen(editor, key, beside = beside)
        left.page != null -> PagePreview(key.path, left.page, left.mark)
        else -> FilePreview(key.path, left.mark?.preview())
    }
}

@Composable
internal fun VaultScreen(editor: Editor, appearance: AppearancePreferences? = null, drive: DriveAuth? = null) {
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
    val motion = MaterialTheme.motionScheme
    Pulses(editor)
    val place = editor.session.place
    val vault = editor.session.storage?.key ?: editor.vaults.place.vault
    val lists = rememberVaultLists(vault, editor.session.board?.projects, place?.project)
    val router = rememberSaveable(saver = VaultRouter.Saver) {
        VaultRouter()
    }
    val vaultState = rememberUpdatedState(vault)
    val back = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    var pressed by remember { mutableStateOf(false) }
    val windowSizeClass = currentWindowAdaptiveInfoV2().windowSizeClass
    val tall = windowSizeClass.isHeightAtLeastBreakpoint(WindowSizeClass.HEIGHT_DP_MEDIUM_LOWER_BOUND)
    val wide = windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND)
    BusyProvider(editor) {
        editor.session.offer?.let { offer ->
            fun decide(add: Boolean) = editor.navigator.decideFiles(offer, add)
            Question(
                discoveredFiles(offer.count),
                stringResource(R.string.files_add),
                { decide(true) },
                stringResource(R.string.files_later),
                { decide(false) },
                enabled = !editor.busy,
            )
        }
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
                            newVaultState.value == null && editor.vaults.dialog == 0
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
            val searchOpen = editor.search.open
            val searchBehind = editor.search.behind
            val searchOpened = editor.search.opened
            // Search already owns the origin stack. Only links followed after the result belong above Search.
            val trail = remember(place, searchOpened) {
                place?.trail?.takeWhile { it != searchOpened?.linked }?.toList().orEmpty().reversed()
            }
            val root = trail.firstOrNull() ?: place
            val board = editor.session.board
            val opened = editor.notes.opened
            val searchSession = editor.search.sessionId
            val keySession = if (searchBehind) searchSession else 0
            val openedProject = searchOpened != null && searchOpened.pick == null && searchOpened.project != null
            val searchKey = ScreenKey.Search(searchSession)
            val under = remember(trail, opened, board, keySession) { trailKeys(trail, opened, keySession) { board?.note(it)?.path } }
            val cards = under.map { it.first }
            val taskCard = place?.key(trail.size, keySession)
            val folderPanes = tall && wide && place?.route is Route.Folder && trail.isEmpty() && !searchBehind
            val hasStorage = editor.session.storage != null
            val working = editor.session.own != null
            val noteOpen = doc != null
            val projectOpen = root?.project != null || root?.route == Route.Loose
            val projectName = root?.project
            val projectFolders = remember(root) { root?.projectFolders.orEmpty() }
            val name = newVaultState.value
            val hub = router.effectiveHub(vault, place, hasStorage, working, searchBehind)
            val shownPages = router.effectivePages(vault, place, hasStorage, working, noteOpen, searchBehind)
            LaunchedEffect(vault, place, hasStorage, working, noteOpen, searchOpen, searchBehind) {
                router.sync(vault, place, hasStorage, working, noteOpen, searchOpen, searchBehind)
            }
            val tools = remember(shownPages) { shownPages.map(ScreenKey::Tool) }
            val folders = remember(place, working) { if (working) place?.folders.orEmpty().map(ScreenKey::Files) else emptyList() }
            // The text of a card is edited in the card itself.
            val openNote = doc?.takeUnless { taskCard != null && place.source }?.let { ScreenKey.NoteEditor(it.id.path, opened) }
            val active: ScreenKey = when {
                name != null -> ScreenKey.NewVault

                editor.vaults.dialog != 0 -> ScreenKey.Backup

                searchOpen -> searchKey

                thought != null -> ScreenKey.Capture

                form != null -> ScreenKey.Form(form.kind.keyName())

                tools.isNotEmpty() -> tools.last()

                place?.route == Route.Trash -> ScreenKey.Trash

                openNote != null -> openNote

                entry != null -> ScreenKey.Review(entry, keySession)

                taskCard != null -> taskCard

                place?.project != null || place?.route == Route.Loose ->
                    ScreenKey.Project(place.project, keySession, projectFolders.lastOrNull())

                place?.route is Route.Folder && working -> folders.last()

                else -> ScreenKey.Home
            }
            // Place.back returns directly to the file when its task card was opened from Files.
            val origin = root?.from?.takeUnless { searchBehind && it == searchOpened?.from }
            val rootCard = if (trail.isEmpty()) taskCard else cards.firstOrNull() as? ScreenKey.TaskCard
            val taskPath = editor.session.task?.path
            val sourceFile = if (rootCard != null && origin?.route is Route.Folder) {
                (origin.pick as? Pick.Note)?.takeIf { cards.isNotEmpty() || (taskPath != null && it.path == taskPath) }
                    ?.let { ScreenKey.NoteEditor(it.path, opened + 1 + cards.count { key -> key is ScreenKey.NoteEditor }) }
            } else {
                null
            }
            val usesOriginBack = origin != null && sourceFile == null && place?.route !is Route.Folder
            val searchOrigin = if (searchBehind && !searchOpen) router.searchOrigin(searchSession) else emptyList()
            val layers = listOf(taskCard, active, sourceFile, cards, openNote, tools, folders, searchOrigin, projectFolders)
            val rawBackStack = remember(
                projectOpen,
                projectName,
                layers,
                entry,
                origin,
                usesOriginBack,
                searchBehind,
                searchOpen,
                searchKey,
                openedProject,
            ) {
                if (searchBehind && !searchOpen) {
                    buildSearchResultStack(
                        searchOrigin,
                        searchKey,
                        openedProject,
                        projectName,
                        active,
                        taskCard,
                        sourceFile,
                        cards,
                        reviewEntryId = entry,
                        openNote = openNote,
                        projectFolders = projectFolders,
                    )
                } else {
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
                        tools = tools,
                        folders = folders,
                        projectFolders = projectFolders,
                    )
                }
            }
            var pendingPopFrom by remember { mutableStateOf<List<ScreenKey>?>(null) }
            val optimisticPop = pendingPopFrom != null && pendingPopFrom == rawBackStack && editor.busy
            SideEffect {
                if (pendingPopFrom != null && !optimisticPop) pendingPopFrom = null
                if (searchOpen && active == searchKey) {
                    router.recordSearchOrigin(searchSession, rawBackStack.dropLast(1))
                }
            }
            val backStack = remember(rawBackStack, optimisticPop) {
                if (optimisticPop) rawBackStack.dropLast(1) else rawBackStack
            }
            val paired = folderPanes || (
                tall && wide && trail.isEmpty() && (
                    (entry != null && !searchBehind) ||
                        (taskCard != null && sourceFile == null && (!searchBehind || openedProject))
                    )
                )
            val twoPaneStrategy = rememberTwoPaneSceneStrategy<ScreenKey>(enabled = paired)
            val saveableDecorator = rememberSaveableStateHolderNavEntryDecorator<ScreenKey>()
            val entryDecorators = remember(saveableDecorator) { listOf(saveableDecorator, opaquePage()) }
            val folderPanesState = rememberUpdatedState(folderPanes)
            val projectPanesState = rememberUpdatedState(paired)
            val hubState = rememberUpdatedState(hub)
            val shownPagesState = rememberUpdatedState(shownPages)
            val belowState = rememberUpdatedState(
                remember(under, sourceFile, origin) { under.toMap() + listOfNotNull(origin?.let { sourceFile?.to(it) }) },
            )
            // The entries outlive a change of the vault, so what they call may not be made anew for it.
            val openPage: (VaultPage) -> Unit = remember(router) { { router.openPage(vaultState.value, it) } }
            val closePage: () -> Unit = remember(router) { router::closePage }
            val closeHub: () -> Unit = remember(router) { router::closeHub }
            val turnTab: (Area) -> Unit = remember(editor, router) {
                { area ->
                    if (!editor.busy) {
                        if (area == Area.FILES && editor.session.own != null) {
                            router.openHub(vaultState.value)
                        } else {
                            router.closeHub()
                            editor.navigator.turn(area)
                        }
                    }
                }
            }
            val entryProvider = remember(
                editor,
                lists,
                actions,
                appearance,
                drive,
                newVaultState,
                copyingState,
                placePicker,
                openPage,
                closePage,
                turnTab,
            ) {
                entryProvider<ScreenKey> {
                    entry<ScreenKey.Home>(metadata = TwoPaneScene.listPane(PaneList.HOME)) {
                        VaultHome(
                            editor,
                            lists,
                            actions,
                            openPage,
                            hub = hubState.value,
                            turnTab = turnTab,
                            beside = folderPanesState.value && editor.session.own == null,
                        )
                    }
                    entry<ScreenKey.Files>(metadata = TwoPaneScene.listPane(PaneList.FILES)) { key ->
                        FilesScreen(editor, key.path)
                    }
                    entry<ScreenKey.Project>(metadata = TwoPaneScene.listPane(PaneList.PROJECT)) { key ->
                        ProjectScreen(editor, lists, key.projectName, key.folder)
                    }
                    entry<ScreenKey.TaskCard>(metadata = TwoPaneScene.detailPane(PaneList.PROJECT)) { key ->
                        TaskCardScreen(editor, key, beside = projectPanesState.value)
                    }
                    entry<ScreenKey.Review>(metadata = TwoPaneScene.detailPane(PaneList.HOME)) { key ->
                        ReviewScreen(editor, key.entryId)
                    }
                    entry<ScreenKey.NoteEditor>(metadata = TwoPaneScene.detailPane(PaneList.HOME, PaneList.FILES)) { key ->
                        NoteOrPreview(
                            editor,
                            key,
                            below = belowState.value[key],
                            beside = folderPanesState.value,
                        )
                    }
                    entry<ScreenKey.Tool> { key ->
                        val pageActive = key.page in shownPagesState.value
                        when (key.page) {
                            VaultPage.COPIES -> CopiesScreen(editor, actions, closePage, pageActive)
                            VaultPage.ABOUT -> AboutVaultScreen(editor, closePage, pageActive)
                            VaultPage.SETTINGS -> SettingsScreen(editor, appearance, drive, openPage, closePage, pageActive)
                        }
                    }
                    entry<ScreenKey.Backup> { BackupScreen(editor.vaults, editor.drafted.size, editor.inbox::syncInput) }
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
            HomeBackHandler(editor, isHome = active == ScreenKey.Home, hubOpen = hub, closeHub = closeHub)
            NavDisplay(
                backStack = backStack,
                modifier = Modifier.fillMaxSize(),
                onBack = {
                    when (val top = backStack.lastOrNull()) {
                        ScreenKey.NewVault -> newVaultState.value = null

                        ScreenKey.Backup -> editor.vaults.dismiss()

                        is ScreenKey.Tool -> closePage()

                        is ScreenKey.Search -> if (!editor.busy) editor.search.close()

                        ScreenKey.Capture -> if (!editor.busy) editor.inbox.drop()

                        is ScreenKey.Form -> if (!editor.busy) editor.forms.close()

                        is ScreenKey.Review -> if (!editor.busy) {
                            pendingPopFrom = rawBackStack
                            editor.inbox.leave(top.entryId)
                        }

                        else -> if (!editor.busy) {
                            pendingPopFrom = rawBackStack
                            editor.navigator.back()
                        }
                    }
                },
                entryDecorators = entryDecorators,
                sceneStrategies = remember(twoPaneStrategy) { listOf(twoPaneStrategy) },
                transitionSpec = {
                    slideInHorizontally(motion.defaultSpatialSpec()) { it / 5 } + fadeIn(motion.defaultEffectsSpec()) togetherWith
                        slideOutHorizontally(motion.defaultSpatialSpec()) { -it / 10 } + fadeOut(motion.fastEffectsSpec())
                },
                popTransitionSpec = {
                    slideInHorizontally(motion.defaultSpatialSpec()) { -it / 10 } + fadeIn(motion.defaultEffectsSpec()) togetherWith
                        slideOutHorizontally(motion.defaultSpatialSpec()) { it / 5 } + fadeOut(motion.fastEffectsSpec())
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
