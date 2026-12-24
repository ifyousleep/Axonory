package com.ifyou.axonory

import android.app.Application
import java.io.File
import java.util.UUID
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ifyou.axonory.vault.*
import kotlinx.coroutines.launch
import com.ifyou.axonory.sample.Sample
import com.ifyou.axonory.views.*
import com.ifyou.axonory.workflow.*
import com.ifyou.axonory.knowledge.Priority

class MainActivity : ComponentActivity() {
    private val editor by viewModels<Editor>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { MaterialTheme { Surface { VaultScreen(editor) } } }
    }
}

private val worker = java.util.concurrent.Executors.newSingleThreadExecutor()

private class DraftError : Exception()

class Editor(private val app: Application) : AndroidViewModel(app) {
    var files by mutableStateOf(emptyList<Item>())
    var folder by mutableStateOf("")
    var storage by mutableStateOf<Browser?>(null)
    var selected by mutableStateOf<Document?>(null)
    var draft by mutableStateOf("")
    var message by mutableStateOf("")
    var busy by mutableStateOf(false)
    /** Typing stays possible while a save runs. */
    var saving by mutableStateOf(false)
    /** The draft cannot be written, so leaving the editor needs an explicit choice. */
    var stuck by mutableStateOf(false)
    /** Identity of the text field. A save keeps it, together with the cursor and focus. */
    var opened by mutableIntStateOf(0)
    @Volatile private var revision = 0
    private var pendingTree: Uri? = null
    private var pendingExport: Uri? = null
    private val prefs get() = app.getSharedPreferences("vault", 0)

    var ids by mutableStateOf(emptyList<String>())
    private val roots get() = app.noBackupFilesDir.canonicalFile.resolve("Working")
    init { switch(null, restore = true) }

    private fun <T> perform(error: String, work: () -> T, failed: () -> Unit = {}, apply: (T) -> Unit) {
        if (busy) return
        busy = true
        message = ""
        revision++
        worker.execute {
            val result = runCatching(work)
            viewModelScope.launch {
                busy = false
                saving = false
                result.fold(apply) {
                    stuck = it is DraftError
                    val problem = (it as? VaultError)?.result?.problem
                    message = when {
                        stuck -> "Черновик не записан. Сохраните текст отдельной заметкой или закройте без записи."
                        problem != null -> "$error $problem"
                        else -> error
                    }
                    failed()
                }
                pendingTree?.let {
                    pendingTree = null
                    switch(it)
                }
                pendingExport?.takeIf { !busy }?.let {
                    pendingExport = null
                    export(it)
                }
            }
        }
    }

    private fun leave(doc: Document?, value: String) {
        if (doc?.checkpoint(value) == false) throw DraftError()
    }

    private fun show(doc: Document, text: String) {
        selected = doc
        folder = doc.id.folder
        draft = doc.initial
        message = text
        stuck = false
        opened++
    }

    private fun vaults() = roots.listFiles().orEmpty().filter {
        Paths.validName(it.name) && it.resolve("index").isFile
    }.map { it.name }.sorted()

    /** A vault that was not filled completely is unusable and must not keep a copy of the data. */
    private fun build(root: File, source: ImportSource): Pair<WorkingVault, String> {
        check(root.mkdirs())
        try {
            val vault = WorkingVault(PrivateFiles(root))
            return vault to vault.initialize(source).checked().report
        } catch (e: Exception) {
            root.deleteRecursively()
            throw e
        }
    }

    private var controller: BoardController? = null
    var actions by mutableStateOf(emptyList<BoardAction>())
    var board by mutableStateOf<Backlog?>(null)

    var thought by mutableStateOf("")
    fun capture() {
        val current = controller ?: return
        if (!busy) backlog(board?.project, current.capture(thought))
    }

    fun backlog(project: String? = null, change: WorkflowCommand? = null) {
        val current = controller ?: return
        val store = storage ?: return
        if (selected != null) return
        val path = folder
        perform("Ошибка чтения задач", {
            // A failed command may close the board, so the list behind it must show earlier creations.
            current.show(project, change) to runCatching { store.list(path) }.getOrNull()
        }) { (it, listing) ->
            if (listing != null) files = listing
            if (it.captured && thought == (change as? Capture)?.text) thought = ""
            board = it.board
            actions = it.actions
            message = it.message
        }
    }

    fun switch(uri: Uri?, restore: Boolean = false, id: String? = null, sample: Boolean = false) {
        if (busy && uri != null) {
            pendingTree = uri
            return
        }
        val old = selected
        val value = draft
        var known: List<String>? = null
        val error = when {
            uri != null -> "Импорт отменён. Нужна папка основного тома с Markdown в UTF-8."
            restore -> "Последнее хранилище не открылось. Выберите другое в меню «Хранилища»."
            else -> "Не удалось открыть хранилище."
        }
        perform(error, {
            leave(old, value)
            known = vaults()
            var report = ""
            val chosen = when {
                restore -> prefs.getString("working", null)
                uri != null || sample -> UUID.randomUUID().toString()
                else -> id
            }
            val next = if (chosen == null) Demo(demoRoot(app), app.noBackupFilesDir.resolve("Drafts")) else {
                require(UUID.fromString(chosen).toString() == chosen)
                check(roots == roots.canonicalFile)
                val root = roots.resolve(chosen)
                val source = if (sample) Sample else uri?.let {
                    Tree(app.contentResolver, it, app.noBackupFilesDir.resolve("Drafts"))
                }
                WorkingBrowser(if (source == null) WorkingVault(PrivateFiles(root)) else {
                    build(root, source).also { report = it.second }.first
                })
            }
            val items = next.list("")
            known = vaults()
            check(prefs.edit().putString("working", chosen).commit())
            Triple(next, items, report)
        }, failed = { known?.let { ids = it } }) { (next, items, report) ->
            thought = ""
            controller = (next as? WorkingBrowser)?.let { BoardController(it.vault) }
            storage = next
            ids = known.orEmpty()
            show("", items)
            message = report
        }
    }

    fun export(uri: Uri) {
        // The process may have been recreated while the picker was open.
        if (busy) {
            pendingExport = uri
            return
        }
        val vault = (storage as? WorkingBrowser)?.vault
        if (vault == null) {
            message = "Экспорт не начат. Откройте рабочее хранилище и повторите."
            return
        }
        perform("Ошибка экспорта. Проверьте доступ и выберите пустую локальную папку.", {
            val tree = Tree(app.contentResolver, uri, app.noBackupFilesDir.resolve("Drafts"))
            check(tree.childrenAt("").isEmpty())
            val report = vault.exportTo(tree).checked().report
            val renamed = tree.renamed
            val names = if (renamed.isEmpty()) "" else "Система заменила имена: ${renamed.size}. " +
                renamed.take(5).joinToString("; ") + if (renamed.size > 5) "; …" else ""
            listOf(report, names).filter { it.isNotEmpty() }.joinToString(". ")
        }) { message = if (it.isEmpty()) "Экспорт завершён" else "Экспорт завершён не полностью или с заменами. $it" }
    }

    fun changePath(path: String) {
        val vault = (storage as? WorkingBrowser)?.vault ?: return
        val old = selected
        val value = draft
        perform("Проверьте ревизию, свободное имя и существование папки.", {
            leave(old, value)
            val result = if (old == null) vault.create(path, "") else vault.rename(requireNotNull(old.version), path)
            requireNotNull(result.checked().document)
        }) { show(it, "Готово") }
    }

    /** Switch between the text alone and the whole file with its header. */
    fun toggleSource() {
        val vault = (storage as? WorkingBrowser)?.vault ?: return
        val doc = selected ?: return
        val value = draft
        perform("Не удалось открыть заметку заново.", {
            leave(doc, value)
            val result = if (doc.source) vault.read(doc.id.path) else vault.readSource(doc.id.path)
            requireNotNull(result.checked().document)
        }) { show(it, it.notice) }
    }

    private fun settle(action: (Document, String) -> Outcome) {
        val store = storage ?: return
        val doc = selected ?: return
        val value = draft
        perform("Не удалось завершить действие.", {
            action(doc, value).let { it to if (it.removed) store.list(doc.id.folder) else emptyList() }
        }) { (result, items) ->
            when {
                result.removed -> show(doc.id.folder, items)
                result.success -> show(result.document, "")
            }
            message = result.message
        }
    }

    fun acceptDisk() = settle { doc, _ -> doc.acceptDisk() }
    fun saveCopy() = settle { doc, value -> doc.saveCopy(value) }

    fun discard() {
        selected = null
        browse(folder)
    }

    private fun show(path: String, items: List<Item>) {
        board = null
        selected = null
        draft = ""
        stuck = false
        folder = path
        files = items
    }

    fun browse(path: String) {
        val store = storage ?: return
        val old = selected
        val value = draft
        perform("Папка недоступна. Повторите выбор.", {
            leave(old, value)
            store.list(path)
        }) { show(path, it) }
    }

    fun open(item: Item) {
        val store = storage ?: return
        val path = Paths.child(folder, item.name)
        if (item.directory) return browse(path)
        perform("Проверьте доступ, UTF-8 и черновик. Имя до 120 байт.", { store.open(path) }) { show(it, it.notice) }
    }

    fun edit(session: Int, value: String) {
        val doc = selected ?: return
        if (session != opened || busy && !saving) return
        draft = value
        if (!saving) keepDraft(doc, value) // otherwise the finished save does it
    }

    private fun keepDraft(doc: Document, value: String) {
        val version = ++revision
        message = "Запись черновика…"
        worker.execute {
            if (version != revision) return@execute
            val success = doc.checkpoint(value)
            viewModelScope.launch {
                if (revision == version) {
                    if (success) stuck = false
                    message = when {
                        !success -> "Ошибка черновика. Не закрывайте редактор."
                        value == doc.body -> ""
                        else -> "Черновик записан"
                    }
                }
            }
        }
    }

    fun save() {
        val doc = selected ?: return
        val value = draft
        if (busy) return
        saving = true
        perform("Ошибка записи. Правки остались в редакторе.", { doc.save(value) }) {
            if (it.success) {
                selected = it.document
                stuck = false
                if (draft == value) draft = it.document.initial
            }
            message = it.message
            if (draft != value) keepDraft(selected ?: doc, draft)
        }
    }
}

@Composable
private fun VaultScreen(editor: Editor) {
    val doc = editor.selected
    val enabled = !editor.busy
    var dropping by remember { mutableStateOf(false) }
    if (dropping) AlertDialog(
        onDismissRequest = { dropping = false },
        title = { Text("Взять версию с диска?") },
        text = { Text("Ваш черновик этой заметки будет удалён. Чтобы оставить оба текста, сохраните свой отдельно.") },
        confirmButton = { TextButton({ dropping = false; editor.acceptDisk() }) { Text("Взять с диска") } },
        dismissButton = { TextButton({ dropping = false }) { Text("Отмена") } }
    )
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        if (it != null) editor.switch(it) else editor.message = "Выбор отменён"
    }
    val exportPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        if (it != null) editor.export(it)
    }
    var menu by remember { mutableStateOf(false) }
    var path by remember { mutableStateOf<String?>(null) }
    val managed = editor.storage is WorkingBrowser
    if (path != null) AlertDialog(
        onDismissRequest = { path = null },
        title = { Text("Путь от корня с .md") },
        text = { OutlinedTextField(path.orEmpty(), { path = it }, singleLine = true) },
        confirmButton = { TextButton({ editor.changePath(path.orEmpty()); path = null }) { Text("Применить") } }
    )
    val board = editor.board
    fun back() = editor.browse(if (doc == null && board == null) Paths.parent(editor.folder) else editor.folder)
    BackHandler(board != null || doc != null || editor.folder.isNotEmpty() || editor.busy) { if (enabled) back() }
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ picker.launch(null) }, enabled = enabled) { Text("Импорт") }
            Box {
                TextButton({ menu = true }, enabled = enabled) { Text("Хранилища") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem({ Text("Демо") }, { menu = false; editor.switch(null) })
                    for (id in editor.ids) DropdownMenuItem({ Text("Рабочий · " + id.take(8)) },
                        { menu = false; editor.switch(null, id = id) })
                }
            }
            if (managed && doc == null) TextButton({
                editor.message = "Выберите пустую папку для экспорта"
                exportPicker.launch(null)
            }, enabled = enabled) { Text("Экспорт") }
        }
        Text(editor.storage?.label ?: "Axonory", color = MaterialTheme.colorScheme.primary)
        Text(doc?.id?.path ?: editor.folder.ifEmpty { "/" }, style = MaterialTheme.typography.titleMedium)
        if (!enabled && !editor.saving) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (editor.message.isNotEmpty()) Text(editor.message)
        if (board != null) {
            TextButton(::back, enabled = enabled) { Text("‹ Файлы") }
            LazyColumn {
                item {
                    OutlinedTextField(editor.thought, { editor.thought = it }, Modifier.fillMaxWidth(),
                        enabled = enabled, label = { Text("Мысль") }, maxLines = 4)
                    Button(editor::capture, enabled = enabled && editor.thought.isNotBlank()) { Text("В Inbox") }
                }
                items(editor.actions) { action ->
                    TextButton({ editor.backlog(action.project, action.command) }, enabled = enabled) {
                        Text(action.label)
                    }
                }
                items(board.projects) { project ->
                    TextButton({ editor.backlog(project) }, enabled = enabled && board.project != project) {
                        Text(project)
                    }
                }
                if (board.projects.isEmpty()) item { Text("Нет проектов с задачами") }
                item { Text("Inbox · ${board.inbox.size}", style = MaterialTheme.typography.titleLarge) }
                board.destinationHint?.takeIf { board.inbox.isNotEmpty() }?.let { hint -> item { Text(hint) } }
                items(board.inbox, key = { it.expected.revision }) { row ->
                    InboxItem(row, board, enabled, editor)
                }
                items(board.problems) { Text(it, color = MaterialTheme.colorScheme.error) }
                fun group(title: String, rows: List<TaskRow>, action: String) {
                    item { Text(title, style = MaterialTheme.typography.titleLarge) }
                    items(rows) { row ->
                        TextButton({ editor.backlog(board.project, row.change) }, enabled = enabled) {
                            Text("$action · ${row.label}")
                        }
                    }
                }
                group("Открытые", board.openTasks, "Закрыть")
                group("Готово", board.doneTasks, "Вернуть")
            }
        } else if (doc == null) {
            if (managed) TextButton({ editor.backlog() }, enabled = enabled) { Text("Бэклог") }
            else TextButton({ editor.switch(null, sample = true) }, enabled = enabled) { Text("Создать пример задач") }
            if (managed) TextButton({ path = if (editor.folder.isEmpty()) "" else editor.folder + "/" },
                enabled = enabled) { Text("Создать") }
            if (editor.folder.isNotEmpty()) TextButton(::back, enabled = enabled) { Text("‹ Вверх") }
            LazyColumn {
                items(editor.files) { item ->
                    HorizontalDivider()
                    TextButton({ editor.open(item) }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                        Text(item.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        Text(if (item.directory) "›" else if (item.hasDraft) "Черновик" else "MD")
                    }
                }
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(::back, enabled = enabled) { Text("‹ Назад") }
                if (managed) TextButton({ path = doc.id.path },
                    enabled = enabled && doc.body == editor.draft) { Text("Перенести") }
                Button(editor::save, enabled = enabled && doc.body != editor.draft) {
                    Text("Сохранить")
                }
            }
            if (managed && !doc.conflict) TextButton(editor::toggleSource,
                enabled = enabled && doc.body == editor.draft) {
                Text(if (doc.source) "Скрыть свойства" else "Править свойства")
            }
            if (doc.conflict) TextButton({ dropping = true }, enabled = enabled) { Text("Взять версию с диска") }
            if (managed && (doc.conflict || editor.stuck)) TextButton(editor::saveCopy, enabled = enabled) {
                Text("Сохранить мой текст отдельно")
            }
            if (editor.stuck) TextButton(editor::discard, enabled = enabled) { Text("Закрыть без записи") }
            val session = editor.opened
            key(session) {
                OutlinedTextField(editor.draft, { editor.edit(session, it) }, readOnly = !enabled && !editor.saving,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.fillMaxWidth().weight(1f))
            }
        }
    }
}

@Composable
private fun InboxItem(row: InboxRow, board: Backlog, enabled: Boolean, editor: Editor) {
    Text(row.expected.address.path, style = MaterialTheme.typography.labelSmall)
    Text(row.text)
    val project = board.destination ?: return
    var title by rememberSaveable { mutableStateOf("") }
    OutlinedTextField(title, { title = it }, enabled = enabled, singleLine = true,
        label = { Text("Заголовок · ${board.project}") })
    val ready = enabled && title.isNotBlank()
    fun submit(kind: Classification, priority: Priority? = null) =
        editor.backlog(board.project, Triage(row.expected, project, kind, title, priority))
    Row {
        TextButton({ submit(Classification.NOTE) }, enabled = ready) { Text("Заметка") }
        TextButton({ submit(Classification.TASK) }, enabled = ready) { Text("Задача") }
    }
    Row {
        for (priority in Priority.entries) {
            TextButton({ submit(Classification.TASK, priority) }, enabled = ready) {
                Text("Задача ${priority.token}")
            }
        }
    }
    HorizontalDivider()
}
