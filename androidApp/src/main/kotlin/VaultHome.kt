package com.ifyou.axonory

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.files.Demo
import com.ifyou.axonory.files.WorkingBrowser
import com.ifyou.axonory.files.privateName
import com.ifyou.axonory.views.*
import com.ifyou.axonory.texts.problems
import com.ifyou.axonory.texts.readingText

internal fun axonoryColors(dark: Boolean) = if (dark) darkColorScheme(
    primary = Color(0xFFAFC5FF), onPrimary = Color(0xFF0A2665), inversePrimary = Color(0xFF264BC6),
    surface = Color(0xFF12141C), onSurface = Color(0xFFEDEEF9),
    surfaceContainer = Color(0xFF1E212D), surfaceContainerHigh = Color(0xFF1E212D), onSurfaceVariant = Color(0xFFB8C0D3),
    secondaryContainer = Color(0xFF2C417A), onSecondaryContainer = Color(0xFFAFC5FF),
    errorContainer = Color(0xFF48291F), onErrorContainer = Color(0xFFFFB794), outlineVariant = Color(0xFF333745)
) else lightColorScheme(
    primary = Color(0xFF264BC6), onPrimary = Color.White, inversePrimary = Color(0xFFAFC5FF),
    surface = Color(0xFFFCFCFF), onSurface = Color(0xFF191C25),
    surfaceContainer = Color(0xFFEFF2FA), surfaceContainerHigh = Color(0xFFEFF2FA), onSurfaceVariant = Color(0xFF545B6C),
    secondaryContainer = Color(0xFFDCE4FF), onSecondaryContainer = Color(0xFF264BC6),
    errorContainer = Color(0xFFFFEBDF), onErrorContainer = Color(0xFF99401E), outlineVariant = Color(0xFFDFE3ED)
)

@Composable
internal fun Symbol(id: Int) = Icon(painterResource(id), contentDescription = null)

@Composable
private fun SectionIcon(section: Section) = Symbol(when (section) {
    Section.INBOX -> R.drawable.inbox
    Section.PROJECTS -> R.drawable.projects
    Section.FILES -> R.drawable.folder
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
        containerColor = MaterialTheme.colorScheme.surface,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
    ) {
        VaultChoices(editor, actions) { menu = false }
    }
    val managed = store is WorkingBrowser
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val rail = maxWidth >= 600.dp
        Row {
            if (managed && rail) NavigationRail(windowInsets = WindowInsets(0)) {
                Section.tabs.forEach { tab ->
                    NavigationRailItem(editor.session.section == tab, { editor.navigator.navigate(tab) },
                        { SectionIcon(tab) }, enabled = !editor.busy, label = { Text(tab.title) })
                }
            }
            val doc = editor.notes.document
            Column(if (panes) Modifier.width(360.dp) else Modifier.weight(1f)) {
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
                    if (managed && editor.session.section != Section.INBOX && doc == null) {
                        IconButton({ editor.inbox.startThought() }, enabled = !editor.busy) {
                            Icon(painterResource(R.drawable.write), "Новая мысль")
                        }
                    }
                }
                // Outside the list, so that a scrolled list cannot hide it.
                if (editor.message.isNotEmpty() && doc == null) Box(Modifier.fillMaxWidth().heightIn(max = 112.dp)
                    .verticalScroll(rememberScrollState()).semantics { liveRegion = LiveRegionMode.Polite }) {
                    Notice(editor.message)
                }
                Box(Modifier.weight(1f)) {
                    lists.SaveableStateProvider(editor.session.section.name + "/" +
                        if (editor.session.section == Section.FILES) editor.session.folder else "") {
                        SectionList(editor)
                    }
                    if (managed && editor.session.section == Section.INBOX && !editor.busy) {
                        ExtendedFloatingActionButton(
                            onClick = { editor.inbox.startThought() },
                            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)
                                .semantics { contentDescription = "Записать" },
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            icon = { Symbol(R.drawable.write) }, text = { Text("Записать") }
                        )
                    }
                    if (managed && editor.session.section == Section.PROJECTS && editor.session.board != null && !editor.busy) {
                        AddButton("Проект") { editor.projects.beginCreation(NewCard()) }
                    }
                    if (managed && editor.session.section == Section.FILES && !editor.busy) AddButton("Заметка", editor.notes::createNote)
                    Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 84.dp)) {
                        CaptureNotice(editor)
                        FiledNotice(editor)
                    }
                }
                if (managed && !rail) NavigationBar(windowInsets = WindowInsets(0),
                    containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                    Section.tabs.forEach { tab ->
                        NavigationBarItem(editor.session.section == tab, { editor.navigator.navigate(tab) },
                            { SectionIcon(tab) }, enabled = !editor.busy, label = { Text(tab.title) })
                    }
                }
            }
            if (panes) {
                VerticalDivider()
                Box(Modifier.weight(1f).fillMaxHeight(), Alignment.Center) {
                    if (doc != null) NoteEditor(editor, doc) else Notice("Выберите заметку в списке")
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
            Choice(R.drawable.folder, "Файлы", "Все папки и Markdown-файлы") {
                close()
                editor.navigator.navigate(Section.FILES)
            }
            Choice(R.drawable.trash, "Корзина", "Удалённые заметки, задачи и проекты") {
                close()
                editor.trash.open()
            }
            if (working.location == null) Choice(R.drawable.up, "Сохранить копию в папке",
                "Это хранилище исчезнет вместе с приложением, копия останется") {
                close()
                actions.create(true)
            }
            Choice(R.drawable.up, "Экспортировать", "В пустую папку, без черновиков") {
                close()
                actions.export()
            }
            HorizontalDivider()
        }
        item { Heading("Хранилища") }
        known(editor, ::choose) {
            close()
            editor.vaults.askRemoval(it)
        }
        item {
            HorizontalDivider()
            Choice(R.drawable.plus, "Создать новое", "Папка с заметками на этом устройстве") {
                close()
                actions.create(false)
            }
            Choice(R.drawable.folder, "Открыть существующее", "Папка, созданная в Axonory") {
                close()
                actions.open()
            }
            if (working?.location != null) Notice(KEEPING)
            HorizontalDivider()
            Heading("Для испытаний")
            Choice(R.drawable.file, "Демо", "Заметки для пробы редактора", editor.session.storage is Demo) { choose("demo") }
            Choice(R.drawable.projects, "Создать пример задач", "Новое хранилище внутри приложения") { choose("sample") }
            Choice(R.drawable.down, "Импортировать копию папки", "Исходная папка не меняется") { choose("import") }
        }
    }
}

/** Vaults of this device, wherever they lie. */
private fun LazyListScope.known(editor: Editor, choose: (String) -> Unit, remove: (String) -> Unit) {
    val open = editor.session.own?.identity
    items(editor.vaults.links.entries.toList(), key = { it.key }) { (id, link) ->
        Choice(R.drawable.folder, link.name, link.path, open == id, { remove(id) }, "Отключить") { choose(id) }
    }
    items(editor.vaults.ids, key = { it }) { id ->
        Choice(R.drawable.layers, privateName(id), "Внутри приложения", open == id, { remove(id) }, "Удалить") { choose(id) }
    }
}

@Composable
private fun Choice(icon: Int, title: String, description: String, active: Boolean = false,
                   remove: (() -> Unit)? = null, verb: String = "", action: () -> Unit) {
    ListItem(onClick = action, supportingContent = { Text(description) },
        leadingContent = { Symbol(icon) },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (active) Symbol(R.drawable.check)
                if (remove != null) RemoveVault(title, verb, remove)
            }
        },
        modifier = Modifier.semantics { selected = active }) { Text(title) }
}

/** A vault in a folder is disconnected, a private one deleted. The question follows. */
@Composable
internal fun RemoveVault(title: String, verb: String, action: () -> Unit) = IconButton(action) {
    Icon(painterResource(if (verb == "Удалить") R.drawable.trash else R.drawable.close), "$verb «$title»…")
}

@Composable
internal fun Heading(title: String) {
    Text(title, inset.padding(vertical = 12.dp).semantics { heading() },
        style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
}

@Composable
internal fun Notice(text: String) {
    Text(text, inset.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** The lists come only as a whole. Until then the files, a new thought and the other vaults are at hand. */
@Composable
internal fun ReadingNotice(editor: Editor) {
    val reading = editor.session.reading ?: return
    Column(inset.padding(vertical = 8.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(readingText(reading.done, reading.total, reading.stopped), color = MaterialTheme.colorScheme.onSurfaceVariant)
        val part = if (reading.total > 0) reading.done.toFloat() / reading.total else 0f
        if (reading.total > 0 || reading.stopped) LinearProgressIndicator({ part }, Modifier.fillMaxWidth())
        else LinearProgressIndicator(Modifier.fillMaxWidth())
        if (reading.stopped) Button({ editor.checker.resume() }) { Text("Продолжить") }
        else OutlinedButton({ editor.checker.stop() }) { Text("Остановить") }
    }
}

@Composable
private fun SectionList(editor: Editor) {
    val board = editor.session.board
    val enabled = !editor.busy
    val section = editor.session.section
    val list = rememberLazyListState()
    val focus = remember { FocusRequester() }
    if (section == Section.FILES) ReturnFocus(editor, list, focus)
    LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(bottom = 104.dp)) {
        item {
            Row(inset.padding(top = 8.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(section.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.Medium)
                if (section != Section.FILES && board != null) Text("  " +
                    (if (section == Section.INBOX) board.inbox.size else board.projects.count(board::hasDescription)),
                    style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        when {
            section == Section.FILES -> notes(editor, focus)
            board == null && editor.session.reading != null -> item { ReadingNotice(editor) }
            board == null -> item {
                Button({ editor.navigator.navigate(section) }, inset, enabled = enabled) { Text("Повторить чтение") }
                editor.session.problem?.let { path ->
                    TextButton({ editor.notes.open(path) }, Modifier.padding(horizontal = 8.dp), enabled) { Text("Открыть $path") }
                }
            }
            else -> {
                if (section == Section.INBOX) {
                    if (board.blank) item { FirstStep(editor) }
                    else if (board.inbox.isEmpty()) item { Notice("Все записи разобраны. Новую мысль можно записать здесь.") }
                    inboxRows(board.inbox, enabled) { editor.inbox.reviewEntry(it) }
                } else projects(editor, board)
                if (board.problems.isNotEmpty()) item { Heading("Проблемы хранилища") }
                items(board.problems) { Text(it, inset, color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}
