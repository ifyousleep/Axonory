package com.ifyou.axonory.ui.vault

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.window.core.layout.WindowSizeClass
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.BlockRow
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.aboveBar
import com.ifyou.axonory.designsystem.attention
import com.ifyou.axonory.designsystem.end
import com.ifyou.axonory.designsystem.path
import com.ifyou.axonory.designsystem.reading
import com.ifyou.axonory.files.AppearancePreferences
import com.ifyou.axonory.files.Demo
import com.ifyou.axonory.files.EditorTextScale
import com.ifyou.axonory.files.ThemeMode
import com.ifyou.axonory.files.WorkingBrowser
import com.ifyou.axonory.forms.FormKind
import com.ifyou.axonory.texts.problems
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.ReadingNotice
import com.ifyou.axonory.ui.ReturnFocus
import com.ifyou.axonory.ui.common.AppIcon
import com.ifyou.axonory.ui.common.BEHIND_FAB
import com.ifyou.axonory.ui.common.Banner
import com.ifyou.axonory.ui.common.CreateFab
import com.ifyou.axonory.ui.common.EmptyState
import com.ifyou.axonory.ui.common.Heading
import com.ifyou.axonory.ui.common.Notice
import com.ifyou.axonory.ui.common.PageTitle
import com.ifyou.axonory.ui.common.Tone
import com.ifyou.axonory.ui.common.container
import com.ifyou.axonory.ui.common.content
import com.ifyou.axonory.ui.common.icon
import com.ifyou.axonory.ui.common.inset
import com.ifyou.axonory.ui.common.tint
import com.ifyou.axonory.ui.inbox.CaptureNotice
import com.ifyou.axonory.ui.inbox.FiledNotice
import com.ifyou.axonory.ui.inbox.inboxRows
import com.ifyou.axonory.ui.notes.notes
import com.ifyou.axonory.ui.projects.projects
import com.ifyou.axonory.ui.tabs
import com.ifyou.axonory.ui.titleRes
import com.ifyou.axonory.window.Area

@Composable
private fun AreaIcon(area: Area) = AppIcon(
    when (area) {
        Area.INBOX -> R.drawable.inbox
        Area.PROJECTS -> R.drawable.projects
        Area.FILES -> R.drawable.folder
    },
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VaultHome(editor: Editor, lists: SaveableStateHolder, actions: VaultActions, appearance: AppearancePreferences? = null) {
    val store = editor.session.storage
    if (store == null) {
        if (!editor.busy) Welcome(editor, actions)
        return
    }
    var menu by rememberSaveable { mutableStateOf(false) }
    if (menu) {
        ModalBottomSheet(
            onDismissRequest = { menu = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
        ) {
            VaultChoices(editor, actions, appearance) { menu = false }
        }
    }
    val managed = store is WorkingBrowser
    val rail = currentWindowAdaptiveInfoV2().windowSizeClass
        .isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND)
    val bar = managed && !rail
    Row(Modifier.fillMaxSize()) {
        if (managed && rail) {
            NavigationRail(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom),
            ) {
                Spacer(Modifier.height(Space.m))
                tabs.forEach { tab ->
                    NavigationRailItem(
                        editor.session.area == tab,
                        { editor.navigator.turn(tab) },
                        { AreaIcon(tab) },
                        enabled = !editor.busy,
                        label = { Text(stringResource(tab.titleRes)) },
                    )
                }
            }
        }
        val doc = editor.notes.document
        val chooseVaultLabel = stringResource(R.string.vault_choose_cd)
        Column(Modifier.weight(1f)) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Space.l, vertical = Space.s),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.s),
            ) {
                Surface(
                    onClick = { menu = true },
                    enabled = !editor.busy,
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f).semantics {
                        role = Role.Button
                        contentDescription = chooseVaultLabel
                    },
                ) {
                    Row(
                        Modifier.padding(horizontal = Space.m, vertical = Space.s),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Space.s),
                    ) {
                        AppIcon(R.drawable.layers, tint = MaterialTheme.colorScheme.primary)
                        Text(store.label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        AppIcon(R.drawable.expand, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (managed && editor.session.area != Area.INBOX && doc == null) {
                    FilledTonalIconButton({ editor.inbox.startThought() }, enabled = !editor.busy) {
                        Icon(painterResource(R.drawable.write), stringResource(R.string.vault_new_thought_cd))
                    }
                }
            }
            // Outside the list, so that a scrolled list cannot hide it.
            if (editor.message.isNotEmpty() && doc == null) {
                Box(
                    Modifier.fillMaxWidth().heightIn(max = 112.dp).verticalScroll(rememberScrollState()),
                ) {
                    Banner(editor.message, inset.padding(vertical = Space.s))
                }
            }
            // The bar below already stands above the system one.
            Box(
                if (bar) {
                    Modifier.weight(
                        1f,
                    ).consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
                } else {
                    Modifier.weight(1f)
                },
            ) {
                lists.SaveableStateProvider(
                    editor.session.area.name + "/" +
                        if (editor.session.area == Area.FILES) editor.session.folder else "",
                ) {
                    SectionList(editor)
                }
                if (managed && editor.session.area == Area.INBOX && !editor.busy) {
                    CreateFab(stringResource(R.string.inbox_write), R.drawable.write) { editor.inbox.startThought() }
                }
                val showProjectsFab = managed && editor.session.area == Area.PROJECTS && editor.session.board != null
                if (showProjectsFab && !editor.busy) {
                    CreateFab(stringResource(R.string.projects_add_label)) { editor.forms.propose(FormKind.Project) }
                }
                if (managed && editor.session.area == Area.FILES &&
                    !editor.busy
                ) {
                    CreateFab(stringResource(R.string.notes_add_label), action = editor.forms::createNote)
                }
                Box(Modifier.align(Alignment.BottomCenter).aboveBar().padding(bottom = 84.dp)) {
                    CaptureNotice(editor)
                    FiledNotice(editor)
                }
            }
            if (bar) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow, tonalElevation = 0.dp) {
                    tabs.forEach { tab ->
                        NavigationBarItem(
                            editor.session.area == tab,
                            { editor.navigator.turn(tab) },
                            { AreaIcon(tab) },
                            enabled = !editor.busy,
                            label = { Text(stringResource(tab.titleRes)) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VaultChoices(editor: Editor, actions: VaultActions, appearance: AppearancePreferences?, close: () -> Unit) {
    val working = editor.session.own
    fun switch(choice: String) {
        close()
        when (choice) {
            "import" -> actions.import()
            "sample" -> editor.vaults.openExample()
            "demo" -> editor.vaults.open(null)
            else -> editor.vaults.open(choice)
        }
    }
    fun choose(choice: String) {
        if (choice == working?.identity || (choice == "demo" && editor.session.storage is Demo)) {
            close()
        } else {
            switch(choice)
        }
    }
    LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = Space.xl)) {
        if (working != null) {
            item {
                Heading(working.label)
                Choice(R.drawable.folder, stringResource(R.string.area_files), stringResource(R.string.vault_files_desc)) {
                    close()
                    editor.navigator.turn(Area.FILES)
                }
                Choice(R.drawable.trash, stringResource(R.string.vault_trash), stringResource(R.string.vault_trash_desc)) {
                    close()
                    editor.navigator.openTrash()
                }
                if (working.location == null) {
                    Choice(
                        R.drawable.up,
                        stringResource(R.string.vault_save_copy),
                        stringResource(R.string.vault_save_copy_desc),
                    ) {
                        close()
                        actions.create(true)
                    }
                }
                Choice(R.drawable.up, stringResource(R.string.vault_export), stringResource(R.string.vault_export_desc)) {
                    close()
                    actions.export()
                }
                HorizontalDivider(Modifier.padding(vertical = Space.xs), color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
        item { Heading(stringResource(R.string.vault_heading_vaults)) }
        known(editor, ::choose) {
            close()
            editor.vaults.askRemoval(it)
        }
        item {
            HorizontalDivider(Modifier.padding(vertical = Space.xs), color = MaterialTheme.colorScheme.outlineVariant)
            Choice(R.drawable.plus, stringResource(R.string.welcome_create_new), stringResource(R.string.vault_create_new_desc)) {
                close()
                actions.create(false)
            }
            Choice(R.drawable.folder, stringResource(R.string.welcome_open_existing), stringResource(R.string.vault_open_existing_desc)) {
                close()
                actions.open()
            }
            if (working?.location != null) Notice(stringResource(R.string.welcome_keeping))
            HorizontalDivider(Modifier.padding(vertical = Space.xs), color = MaterialTheme.colorScheme.outlineVariant)
            Heading(stringResource(R.string.vault_heading_testing))
            Choice(
                R.drawable.file,
                stringResource(R.string.vault_demo),
                stringResource(R.string.vault_demo_desc),
                editor.session.storage is Demo,
            ) {
                choose("demo")
            }
            Choice(R.drawable.projects, stringResource(R.string.welcome_create_sample), stringResource(R.string.vault_sample_desc)) {
                choose("sample")
            }
            Choice(R.drawable.down, stringResource(R.string.welcome_import_copy), stringResource(R.string.vault_import_desc)) {
                choose("import")
            }
        }
        if (appearance != null) {
            item {
                HorizontalDivider(Modifier.padding(vertical = Space.xs), color = MaterialTheme.colorScheme.outlineVariant)
                AppearanceSection(appearance)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppearanceSection(appearance: AppearancePreferences) {
    val settings by appearance.settings.collectAsStateWithLifecycle()
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Space.l, vertical = Space.s),
        verticalArrangement = Arrangement.spacedBy(Space.m),
    ) {
        Text(
            stringResource(R.string.appearance_heading),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(stringResource(R.string.appearance_theme_label), style = MaterialTheme.typography.labelLarge)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            val themes = listOf(
                ThemeMode.SYSTEM to R.string.appearance_theme_system,
                ThemeMode.LIGHT to R.string.appearance_theme_light,
                ThemeMode.DARK to R.string.appearance_theme_dark,
            )
            themes.forEachIndexed { index, (mode, labelRes) ->
                SegmentedButton(
                    selected = settings.theme == mode,
                    onClick = { appearance.setTheme(mode) },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = themes.size),
                    label = { Text(stringResource(labelRes)) },
                )
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f).padding(end = Space.m)) {
                    Text(stringResource(R.string.appearance_dynamic_color), style = MaterialTheme.typography.bodyMedium)
                    Text(
                        stringResource(R.string.appearance_dynamic_color_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = settings.dynamicColor,
                    onCheckedChange = appearance::setDynamicColor,
                )
            }
        }
        Text(stringResource(R.string.appearance_editor_text_label), style = MaterialTheme.typography.labelLarge)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            val scales = listOf(
                EditorTextScale.COMPACT to R.string.appearance_text_compact,
                EditorTextScale.DEFAULT to R.string.appearance_text_default,
                EditorTextScale.LARGE to R.string.appearance_text_large,
            )
            scales.forEachIndexed { index, (scale, labelRes) ->
                SegmentedButton(
                    selected = settings.editorScale == scale,
                    onClick = { appearance.setEditorScale(scale) },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = scales.size),
                    label = { Text(stringResource(labelRes)) },
                )
            }
        }
    }
}

/** Vaults of this device, wherever they lie. */
private fun LazyListScope.known(editor: Editor, choose: (String) -> Unit, remove: (String) -> Unit) {
    val open = editor.session.own?.identity
    items(editor.vaults.links.entries.toList(), key = { "folder ${it.key}" }) { (id, link) ->
        Choice(R.drawable.folder, link.name, link.displayPath(stringResource(R.string.internal_storage_prefix)), open == id, {
            remove(id)
        }, true) { choose(id) }
    }
    items(editor.vaults.ids, key = { it }) { id ->
        Choice(
            R.drawable.layers,
            stringResource(R.string.vault_name, id.take(8)),
            stringResource(R.string.vault_private_location),
            open == id,
            { remove(id) },
            false,
        ) { choose(id) }
    }
}

@Composable
private fun Choice(
    icon: Int,
    title: String,
    description: String,
    active: Boolean = false,
    remove: (() -> Unit)? = null,
    linked: Boolean = false,
    action: () -> Unit,
) {
    ListItem(
        onClick = action,
        supportingContent = { Text(description) },
        leadingContent = {
            AppIcon(icon, tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (active) AppIcon(R.drawable.check, tint = MaterialTheme.colorScheme.primary)
                if (remove != null) RemoveVault(title, linked, remove)
            }
        },
        colors = ListItemDefaults.colors(
            containerColor = if (active) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        modifier = Modifier.semantics { selected = active },
    ) { Text(title) }
}

/** A vault in a folder is disconnected, a private one deleted. The question follows. */
@Composable
internal fun RemoveVault(title: String, linked: Boolean, action: () -> Unit) {
    val verb = stringResource(if (linked) R.string.action_disconnect else R.string.action_delete)
    IconButton(action) {
        Icon(painterResource(if (linked) R.drawable.close else R.drawable.trash), stringResource(R.string.vault_remove_cd, verb, title))
    }
}

@Composable
private fun SectionList(editor: Editor) {
    val board = editor.session.board
    val enabled = !editor.busy
    val area = editor.session.area
    val list = rememberLazyListState()
    val focus = remember { FocusRequester() }
    if (area == Area.FILES) ReturnFocus(editor, list, focus)
    LazyColumn(
        Modifier.fillMaxSize(),
        list,
        contentPadding = PaddingValues(bottom = BEHIND_FAB),
        verticalArrangement = Arrangement.spacedBy(Space.joint),
    ) {
        item {
            PageTitle(
                stringResource(area.titleRes),
                if (area == Area.FILES || board == null) {
                    null
                } else if (area == Area.INBOX) {
                    board.inbox.size
                } else {
                    board.projects.count(board::hasDescription)
                },
            )
        }
        when {
            area == Area.FILES -> notes(editor, focus)

            board == null && editor.session.reading != null -> item { ReadingNotice(editor) }

            board == null -> item {
                Row(inset, horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                    Button({ editor.navigator.turn(area) }, enabled = enabled) { Text(stringResource(R.string.action_retry_read)) }
                    editor.session.problem?.let { path ->
                        OutlinedButton({
                            editor.navigator.open(path)
                        }, enabled = enabled) { Text("${stringResource(R.string.inbox_open_action)} $path") }
                    }
                }
            }

            else -> {
                if (area == Area.INBOX) {
                    if (board.blank) {
                        item { FirstStep(editor) }
                    } else if (board.inbox.isEmpty()) {
                        item { EmptyState(R.drawable.inbox, stringResource(R.string.inbox_all_sorted)) }
                    }
                    inboxRows(board.inbox, enabled) { editor.navigator.openEntry(it.expected.noteId) }
                } else {
                    projects(editor, board)
                }
                if (board.problems.isNotEmpty()) item { Heading(stringResource(R.string.vault_problems_heading)) }
                itemsIndexed(board.problems) { index, row ->
                    BlockRow(
                        index,
                        board.problems.size,
                        inset,
                        { editor.navigator.open(row.path) },
                        enabled && row.opens,
                        Tone.ATTENTION.container,
                    ) {
                        AppIcon(R.drawable.warning, tint = MaterialTheme.attention.color)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(row.title, style = MaterialTheme.typography.titleMedium, color = Tone.ATTENTION.content)
                            Text(row.text + "\n" + row.path, style = MaterialTheme.typography.bodySmall, color = Tone.ATTENTION.content)
                        }
                        if (row.opens) AppIcon(R.drawable.next, tint = Tone.ATTENTION.content)
                    }
                }
            }
        }
        end()
    }
}
