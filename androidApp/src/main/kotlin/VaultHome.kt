package com.ifyou.axonory

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.views.*
import com.ifyou.axonory.vault.Paths

internal fun axonoryColors(dark: Boolean) = if (dark) darkColorScheme(
    primary = Color(0xFFAFC5FF), onPrimary = Color(0xFF0A2665),
    surface = Color(0xFF12141C), onSurface = Color(0xFFEDEEF9),
    surfaceContainer = Color(0xFF1E212D), onSurfaceVariant = Color(0xFFB8C0D3),
    secondaryContainer = Color(0xFF2C417A), onSecondaryContainer = Color(0xFFAFC5FF)
) else lightColorScheme(
    primary = Color(0xFF264BC6), onPrimary = Color.White,
    surface = Color(0xFFFCFCFF), onSurface = Color(0xFF191C25),
    surfaceContainer = Color(0xFFEFF2FA), onSurfaceVariant = Color(0xFF545B6C),
    secondaryContainer = Color(0xFFDCE4FF), onSecondaryContainer = Color(0xFF264BC6)
)

@Composable
private fun Symbol(id: Int) = Icon(painterResource(id), contentDescription = null)

@Composable
private fun SectionIcon(section: Section) = Symbol(when (section) {
    Section.INBOX -> R.drawable.inbox
    Section.PROJECTS -> R.drawable.projects
    Section.NOTES -> R.drawable.folder
})

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VaultHome(
    editor: Editor, lists: SaveableStateHolder, onImport: () -> Unit,
    onExport: () -> Unit, onCreate: () -> Unit
) {
    val store = editor.storage
    if (store == null) {
        if (!editor.busy) VaultChoices(editor, onImport, onExport) {}
        return
    }
    var menu by rememberSaveable { mutableStateOf(false) }
    if (menu) ModalBottomSheet(
        onDismissRequest = { menu = false },
        containerColor = MaterialTheme.colorScheme.surface,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
    ) {
        VaultChoices(editor, onImport, onExport) { menu = false }
    }
    val managed = store is WorkingBrowser
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val rail = maxWidth >= 600.dp
        Row {
            if (managed && rail) NavigationRail(windowInsets = WindowInsets(0)) {
                Section.entries.forEach { tab ->
                    NavigationRailItem(editor.section == tab, { editor.navigate(tab) },
                        { SectionIcon(tab) }, enabled = !editor.busy, label = { Text(tab.title) })
                }
            }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).clickable(enabled = !editor.busy, role = Role.Button,
                        onClickLabel = "Выбрать хранилище") { menu = true }
                        .padding(horizontal = 20.dp).heightIn(min = 56.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Symbol(R.drawable.layers)
                        Text(store.label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        Symbol(R.drawable.expand)
                    }
                    if (managed && editor.section != Section.INBOX) {
                        IconButton({ editor.startThought() }, enabled = !editor.busy) {
                            Icon(painterResource(R.drawable.write), "Новая мысль")
                        }
                    }
                }
                Box(Modifier.weight(1f)) {
                    lists.SaveableStateProvider(editor.section.name + "/" +
                        if (editor.section == Section.NOTES) editor.folder else "") {
                        SectionList(editor, onCreate)
                    }
                    if (managed && editor.section == Section.INBOX && !editor.busy) {
                        ExtendedFloatingActionButton(
                            onClick = { editor.startThought() },
                            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)
                                .semantics { contentDescription = "Записать" },
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            icon = { Symbol(R.drawable.write) }, text = { Text("Записать") }
                        )
                    }
                    Box(Modifier.align(Alignment.BottomCenter)
                        .padding(bottom = if (editor.section == Section.INBOX) 84.dp else 0.dp)) {
                        CaptureNotice(editor)
                    }
                }
                if (managed && !rail) NavigationBar(windowInsets = WindowInsets(0),
                    containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                    Section.entries.forEach { tab ->
                        NavigationBarItem(editor.section == tab, { editor.navigate(tab) },
                            { SectionIcon(tab) }, enabled = !editor.busy, label = { Text(tab.title) })
                    }
                }
            }
        }
    }
}

@Composable
private fun VaultChoices(editor: Editor, onImport: () -> Unit, onExport: () -> Unit, close: () -> Unit) {
    val working = editor.storage as? WorkingBrowser
    fun switch(choice: String) {
        close()
        when (choice) {
            "import" -> onImport()
            "demo" -> editor.switch(null)
            else -> editor.switch(null, id = choice)
        }
    }
    fun choose(choice: String) {
        if (choice == working?.vault?.identity || (choice == "demo" && editor.storage is Demo)) close()
        else switch(choice)
    }
    LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 20.dp)) {
        if (editor.storage == null) item {
            Text("Axonory", Modifier.padding(20.dp), style = MaterialTheme.typography.headlineLarge)
            Notice("Выберите хранилище или откройте демо, чтобы попробовать Axonory.")
            if (editor.message.isNotEmpty()) Notice(editor.message)
        }
        item { Heading("Хранилища") }
        items(editor.ids, key = { it }) { id ->
            Choice(R.drawable.layers, "Рабочий · " + id.take(8), "На этом устройстве",
                working?.vault?.identity == id) { choose(id) }
        }
        item {
            Choice(R.drawable.file, "Демо", "Заметки и пример задач", editor.storage is Demo) { choose("demo") }
            HorizontalDivider()
            Choice(R.drawable.down, "Импортировать папку", "Создаст отдельную локальную копию") { choose("import") }
            if (working != null) Choice(R.drawable.up, "Экспортировать", "В пустую папку, без черновиков") {
                close()
                onExport()
            }
        }
    }
}

@Composable
private fun Choice(icon: Int, title: String, description: String, active: Boolean = false, action: () -> Unit) {
    ListItem(onClick = action, supportingContent = { Text(description) },
        leadingContent = { Symbol(icon) },
        trailingContent = { if (active) Symbol(R.drawable.check) },
        modifier = Modifier.semantics { selected = active }) { Text(title) }
}

private val inset = Modifier.padding(horizontal = 20.dp)

@Composable
private fun Heading(title: String) {
    Text(title, inset.padding(vertical = 12.dp).semantics { heading() },
        style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun Notice(text: String) {
    Text(text, inset.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun SectionList(editor: Editor, onCreate: () -> Unit) {
    val board = editor.board
    val enabled = !editor.busy
    val section = editor.section
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = if (section == Section.INBOX) 104.dp else 24.dp)) {
        item {
            Row(inset.padding(top = 8.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(section.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.Medium)
                if (section == Section.INBOX && board != null) Text("  " + board.inbox.size,
                    style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (editor.message.isNotEmpty()) Notice(editor.message)
        }
        when {
            section == Section.NOTES -> notes(editor, onCreate)
            board == null -> item {
                Button({ editor.navigate(section) }, inset, enabled = enabled) { Text("Повторить чтение") }
            }
            else -> {
                if (section == Section.INBOX) {
                    if (board.inbox.isEmpty()) item { Notice("Все записи разобраны. Новую мысль можно записать здесь.") }
                    inboxRows(board.inbox, enabled) { editor.reviewEntry(it) }
                } else projects(editor, board)
                if (board.problems.isNotEmpty()) item { Heading("Проблемы хранилища") }
                items(board.problems) { Text(it, inset, color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

private fun LazyListScope.notes(editor: Editor, onCreate: () -> Unit) {
    val enabled = !editor.busy
    item {
        if (editor.storage is Demo) Button({ editor.switch(null, sample = true) }, inset, enabled) {
            Text("Создать пример задач")
        } else {
            if (editor.folder.isNotEmpty()) {
                TextButton({ editor.browse(Paths.parent(editor.folder)) }, inset, enabled) {
                    Text("‹ Вверх · " + editor.folder)
                }
            }
            OutlinedButton(onCreate, inset, enabled) { Text("Создать заметку") }
        }
        if (editor.files.isEmpty()) Notice("В этой папке пока нет заметок")
    }
    items(editor.files, key = { it.name }) { file ->
        ListItem(onClick = { editor.open(file) }, enabled = enabled,
            leadingContent = { Symbol(if (file.directory) R.drawable.folder else R.drawable.file) },
            trailingContent = { if (file.hasDraft) Text("Черновик") }) { Text(file.name) }
    }
}

@Composable
private fun ProjectSelector(editor: Editor, board: Backlog) {
    var expanded by remember { mutableStateOf(false) }
    Box(inset) {
        OutlinedButton({ expanded = true }, enabled = !editor.busy && board.projects.isNotEmpty()) {
            Text(board.project ?: "Нет проектов")
            Symbol(R.drawable.expand)
        }
        DropdownMenu(expanded, { expanded = false }) {
            board.projects.forEach { project ->
                DropdownMenuItem({ Text(project) }, { expanded = false; editor.backlog(project) })
            }
        }
    }
}

private fun LazyListScope.projects(editor: Editor, board: Backlog) {
    val enabled = !editor.busy
    item {
        ProjectSelector(editor, board)
        if (editor.actions.isNotEmpty()) Heading("Примеры действий")
    }
    items(editor.actions) { action ->
        TextButton({ editor.backlog(action.project, action.command) }, inset, enabled) { Text(action.label) }
    }
    if (board.project == null) return
    fun group(title: String, rows: List<TaskRow>, action: String) {
        item { Heading("$title · " + rows.size) }
        items(rows) { row ->
            TextButton({ editor.backlog(board.project, row.change) }, inset, enabled) {
                Text("$action · " + row.label)
            }
        }
    }
    group("Открытые", board.openTasks, "Закрыть")
    group("Готово", board.doneTasks, "Вернуть")
}
