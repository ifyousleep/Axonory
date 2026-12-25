package com.ifyou.axonory.ui.vault

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.files.Demo
import com.ifyou.axonory.files.WorkingBrowser
import com.ifyou.axonory.files.privateName
import com.ifyou.axonory.forms.FormKind
import com.ifyou.axonory.texts.problems
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.ReadingNotice
import com.ifyou.axonory.ui.ReturnFocus
import com.ifyou.axonory.ui.common.AppIcon
import com.ifyou.axonory.ui.common.CreateFab
import com.ifyou.axonory.ui.common.EmptyState
import com.ifyou.axonory.ui.common.ErrorBanner
import com.ifyou.axonory.ui.common.Heading
import com.ifyou.axonory.ui.common.Notice
import com.ifyou.axonory.ui.common.aboveBar
import com.ifyou.axonory.ui.common.end
import com.ifyou.axonory.ui.common.inset
import com.ifyou.axonory.ui.inbox.CaptureNotice
import com.ifyou.axonory.ui.inbox.FiledNotice
import com.ifyou.axonory.ui.inbox.inboxRows
import com.ifyou.axonory.ui.notes.NoteEditor
import com.ifyou.axonory.ui.notes.notes
import com.ifyou.axonory.ui.projects.projects
import com.ifyou.axonory.ui.tabs
import com.ifyou.axonory.ui.titleRes
import com.ifyou.axonory.views.*
import com.ifyou.axonory.window.Area

@Composable
private fun AreaIcon(area: Area) = AppIcon(when (area) {
    Area.INBOX -> R.drawable.inbox
    Area.PROJECTS -> R.drawable.projects
    Area.FILES -> R.drawable.folder
})

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VaultHome(
    editor: Editor, lists: SaveableStateHolder, panes: Boolean, actions: VaultActions
) {
    val store = editor.session.storage
    if (store == null) {
        if (!editor.busy) Welcome(editor, actions)
        return
    }
    var menu by rememberSaveable { mutableStateOf(false) }
    if (menu) ModalBottomSheet(
        onDismissRequest = { menu = false },
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
    ) {
        VaultChoices(editor, actions) { menu = false }
    }
    val managed = store is WorkingBrowser
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val rail = maxWidth >= 600.dp
        val bar = managed && !rail
        Row {
            if (managed && rail) NavigationRail(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom),
            ) {
                Spacer(Modifier.height(12.dp))
                tabs.forEach { tab ->
                    NavigationRailItem(editor.session.area == tab, { editor.navigator.turn(tab) },
                        { AreaIcon(tab) }, enabled = !editor.busy, label = { Text(stringResource(tab.titleRes)) })
                }
            }
            val doc = editor.notes.document
            val chooseVaultLabel = stringResource(R.string.vault_choose_cd)
            Column(if (panes) Modifier.width(360.dp) else Modifier.weight(1f)) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Surface(
                        onClick = { menu = true },
                        enabled = !editor.busy,
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f).semantics {
                            role = Role.Button
                            contentDescription = chooseVaultLabel
                        },
                    ) {
                        Row(
                            Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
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
                if (editor.message.isNotEmpty() && doc == null) Box(
                    Modifier.fillMaxWidth().heightIn(max = 112.dp).verticalScroll(rememberScrollState()),
                ) {
                    ErrorBanner(editor.message, inset.padding(vertical = 6.dp))
                }
                // The bar below already stands above the system one.
                Box(if (bar) Modifier.weight(1f).consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)) else Modifier.weight(1f)) {
                    lists.SaveableStateProvider(editor.session.area.name + "/" +
                        if (editor.session.area == Area.FILES) editor.session.folder else "") {
                        SectionList(editor)
                    }
                    if (managed && editor.session.area == Area.INBOX && !editor.busy) {
                        val writeLabel = stringResource(R.string.inbox_write)
                        ExtendedFloatingActionButton(
                            onClick = { editor.inbox.startThought() },
                            modifier = Modifier.align(Alignment.BottomEnd).aboveBar().padding(16.dp)
                                .semantics { contentDescription = writeLabel },
                            shape = RoundedCornerShape(18.dp),
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            icon = { AppIcon(R.drawable.write) },
                            text = { Text(writeLabel) },
                        )
                    }
                    if (managed && editor.session.area == Area.PROJECTS && editor.session.board != null && !editor.busy) {
                        CreateFab(stringResource(R.string.projects_add_label)) { editor.forms.propose(FormKind.Project) }
                    }
                    if (managed && editor.session.area == Area.FILES && !editor.busy) CreateFab(stringResource(R.string.notes_add_label), editor.forms::createNote)
                    Box(Modifier.align(Alignment.BottomCenter).aboveBar().padding(bottom = 84.dp)) {
                        CaptureNotice(editor)
                        FiledNotice(editor)
                    }
                }
                if (bar) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow, tonalElevation = 0.dp) {
                        tabs.forEach { tab ->
                            NavigationBarItem(editor.session.area == tab, { editor.navigator.turn(tab) },
                                { AreaIcon(tab) }, enabled = !editor.busy, label = { Text(stringResource(tab.titleRes)) })
                        }
                    }
                }
            }
            if (panes) {
                VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Box(Modifier.weight(1f).fillMaxHeight(), Alignment.Center) {
                    if (doc != null) NoteEditor(editor, doc, beside = true)
                    else EmptyState(R.drawable.file, stringResource(R.string.vault_select_note_prompt))
                }
            }
        }
    }
}

@Composable
private fun VaultChoices(editor: Editor, actions: VaultActions, close: () -> Unit) {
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
        if (choice == working?.identity || (choice == "demo" && editor.session.storage is Demo)) close()
        else switch(choice)
    }
    LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 20.dp)) {
        if (working != null) item {
            Heading(working.label)
            Choice(R.drawable.folder, stringResource(R.string.area_files), stringResource(R.string.vault_files_desc)) {
                close()
                editor.navigator.turn(Area.FILES)
            }
            Choice(R.drawable.trash, stringResource(R.string.vault_trash), stringResource(R.string.vault_trash_desc)) {
                close()
                editor.navigator.openTrash()
            }
            if (working.location == null) Choice(R.drawable.up, stringResource(R.string.vault_save_copy),
                stringResource(R.string.vault_save_copy_desc)) {
                close()
                actions.create(true)
            }
            Choice(R.drawable.up, stringResource(R.string.vault_export), stringResource(R.string.vault_export_desc)) {
                close()
                actions.export()
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
        }
        item { Heading(stringResource(R.string.vault_heading_vaults)) }
        known(editor, ::choose) {
            close()
            editor.vaults.askRemoval(it)
        }
        item {
            HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
            Choice(R.drawable.plus, stringResource(R.string.welcome_create_new), stringResource(R.string.vault_create_new_desc)) {
                close()
                actions.create(false)
            }
            Choice(R.drawable.folder, stringResource(R.string.welcome_open_existing), stringResource(R.string.vault_open_existing_desc)) {
                close()
                actions.open()
            }
            if (working?.location != null) Notice(stringResource(R.string.welcome_keeping))
            HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
            Heading(stringResource(R.string.vault_heading_testing))
            Choice(R.drawable.file, stringResource(R.string.vault_demo), stringResource(R.string.vault_demo_desc), editor.session.storage is Demo) { choose("demo") }
            Choice(R.drawable.projects, stringResource(R.string.welcome_create_sample), stringResource(R.string.vault_sample_desc)) { choose("sample") }
            Choice(R.drawable.down, stringResource(R.string.welcome_import_copy), stringResource(R.string.vault_import_desc)) { choose("import") }
        }
    }
}

/** Vaults of this device, wherever they lie. */
private fun LazyListScope.known(editor: Editor, choose: (String) -> Unit, remove: (String) -> Unit) {
    val open = editor.session.own?.identity
    items(editor.vaults.links.entries.toList(), key = { "folder ${it.key}" }) { (id, link) ->
        Choice(R.drawable.folder, link.name, link.path, open == id, { remove(id) }, true) { choose(id) }
    }
    items(editor.vaults.ids, key = { it }) { id ->
        Choice(R.drawable.layers, privateName(id), stringResource(R.string.vault_private_location), open == id, { remove(id) }, false) { choose(id) }
    }
}

@Composable
private fun Choice(icon: Int, title: String, description: String, active: Boolean = false,
                   remove: (() -> Unit)? = null, linked: Boolean = false, action: () -> Unit) {
    ListItem(
        onClick = action,
        supportingContent = { Text(description) },
        leadingContent = { AppIcon(icon, tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (active) AppIcon(R.drawable.check, tint = MaterialTheme.colorScheme.primary)
                if (remove != null) RemoveVault(title, linked, remove)
            }
        },
        colors = ListItemDefaults.colors(containerColor = if (active) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f) else MaterialTheme.colorScheme.surfaceContainerLow),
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
        contentPadding = PaddingValues(bottom = 104.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Row(inset.padding(top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(area.titleRes), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineLarge)
                if (area != Area.FILES && board != null) {
                    val count = if (area == Area.INBOX) board.inbox.size else board.projects.count(board::hasDescription)
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ) {
                        Text(
                            count.toString(),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
        }
        when {
            area == Area.FILES -> notes(editor, focus)
            board == null && editor.session.reading != null -> item { ReadingNotice(editor) }
            board == null -> item {
                Row(inset, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ editor.navigator.turn(area) }, enabled = enabled) { Text(stringResource(R.string.action_retry_read)) }
                    editor.session.problem?.let { path ->
                        OutlinedButton({ editor.navigator.open(path) }, enabled = enabled) { Text("${stringResource(R.string.inbox_open_action)} $path") }
                    }
                }
            }
            else -> {
                if (area == Area.INBOX) {
                    if (board.blank) item { FirstStep(editor) }
                    else if (board.inbox.isEmpty()) item { EmptyState(R.drawable.inbox, stringResource(R.string.inbox_all_sorted)) }
                    inboxRows(board.inbox, enabled) { editor.navigator.openEntry(it.expected.noteId) }
                } else projects(editor, board)
                if (board.problems.isNotEmpty()) item { Heading(stringResource(R.string.vault_problems_heading)) }
                items(board.problems) { row ->
                    Surface(
                        onClick = { editor.navigator.open(row.path) },
                        enabled = enabled && row.opens,
                        modifier = inset.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f),
                    ) {
                        Row(
                            Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(painterResource(R.drawable.warning), null, tint = MaterialTheme.colorScheme.error)
                            Column(Modifier.weight(1f)) {
                                Text(row.title, style = MaterialTheme.typography.titleSmall)
                                Text(row.text + "\n" + row.path, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
                            }
                            if (row.opens) AppIcon(R.drawable.next, tint = MaterialTheme.colorScheme.onErrorContainer)
                        }
                    }
                }
            }
        }
        end()
    }
}
