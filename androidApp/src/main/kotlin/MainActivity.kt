package com.ifyou.axonory

import android.app.Application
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ifyou.axonory.vault.*
import kotlinx.coroutines.launch
import com.ifyou.axonory.sample.Sample
import com.ifyou.axonory.views.*
import com.ifyou.axonory.workflow.ChangeStatus

class MainActivity : ComponentActivity() {
    private val editor by viewModels<Editor>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { MaterialTheme { Surface { VaultScreen(editor) } } }
    }
}

private val worker = java.util.concurrent.Executors.newSingleThreadExecutor()

class Editor(private val app: Application) : AndroidViewModel(app) {
    var files by mutableStateOf(emptyList<Item>())
    var folder by mutableStateOf("")
    var storage by mutableStateOf<Browser?>(null)
    var selected by mutableStateOf<Document?>(null)
    var draft by mutableStateOf("")
    var message by mutableStateOf("")
    var busy by mutableStateOf(false)
    @Volatile private var revision = 0
    private var pendingTree: Uri? = null
    private val prefs get() = app.getSharedPreferences("vault", 0)

    var ids by mutableStateOf(emptyList<String>())
    private val roots get() = app.noBackupFilesDir.canonicalFile.resolve("Working")
    init { switch(null, restore = true) }

    private fun <T> perform(error: String, work: () -> T, apply: (T) -> Unit) {
        if (busy) return
        busy = true
        message = ""
        revision++
        worker.execute {
            val result = runCatching(work)
            viewModelScope.launch {
                busy = false
                result.fold(apply) { message = error }
                pendingTree?.let {
                    pendingTree = null
                    switch(it)
                }
            }
        }
    }

    private var controller: BoardController? = null
    var board by mutableStateOf<Backlog?>(null)

    fun backlog(project: String? = null, change: ChangeStatus? = null) {
        val current = controller ?: return
        if (selected != null) return
        perform("Ошибка чтения задач", { current.show(project, change) }) {
            board = it.board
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
        perform("Не удалось открыть хранилище. Для импорта выберите локальную папку основного тома с UTF-8 Markdown.", {
            check(old?.checkpoint(value) != false)
            val chosen = when {
                restore -> prefs.getString("working", null)
                uri != null || sample -> UUID.randomUUID().toString()
                else -> id
            }
            val next = if (chosen == null) Demo(demoRoot(app), app.noBackupFilesDir.resolve("Drafts")) else {
                require(UUID.fromString(chosen).toString() == chosen)
                check(roots == roots.canonicalFile)
                val root = roots.resolve(chosen)
                if (uri != null || sample) check(root.mkdirs())
                val vault = WorkingVault(PrivateFiles(root))
                if (uri != null) vault.initialize(Tree(app.contentResolver, uri, app.noBackupFilesDir.resolve("Drafts"))).checked()
                if (sample) vault.initialize(Sample).checked()
                WorkingBrowser(vault)
            }
            val items = next.list("")
            val available = roots.listFiles().orEmpty().filter {
                Paths.validName(it.name) && it.resolve("index").isFile
            }.map { it.name }.sorted()
            check(prefs.edit().putString("working", chosen).commit())
            Triple(next, items, available)
        }) { (next, items, available) ->
            controller = (next as? WorkingBrowser)?.let { BoardController(it.vault) }
            storage = next
            ids = available
            show("", items)
        }
    }

    fun export(uri: Uri) {
        val vault = (storage as? WorkingBrowser)?.vault ?: return
        perform("Ошибка экспорта. Проверьте доступ и выберите пустую локальную папку.", {
            val tree = Tree(app.contentResolver, uri, app.noBackupFilesDir.resolve("Drafts"))
            check(tree.childrenAt("").isEmpty())
            vault.exportTo(tree).checked()
        }) { message = "Экспорт завершён" }
    }

    fun changePath(path: String) {
        val vault = (storage as? WorkingBrowser)?.vault ?: return
        val version = selected?.version
        perform("Проверьте ревизию, свободное имя и существование папки.", {
            val result = if (version == null) vault.create(path, "") else vault.rename(version, path)
            requireNotNull(result.checked().document)
        }) {
            folder = it.id.folder
            selected = it
            draft = it.initial
            message = "Готово"
        }
    }

    private fun show(path: String, items: List<Item>) {
        board = null
        selected = null
        draft = ""
        folder = path
        files = items
    }

    fun browse(path: String) {
        val store = storage ?: return
        val old = selected
        val value = draft
        perform("Папка недоступна или ошибка черновика. Повторите выбор.", {
            check(old?.checkpoint(value) != false)
            store.list(path)
        }) { show(path, it) }
    }

    fun open(item: Item) {
        val store = storage ?: return
        val path = Paths.child(folder, item.name)
        if (item.directory) return browse(path)
        perform("Проверьте доступ, UTF-8 и черновик. Имя до 120 байт.", { store.open(path) }) {
            selected = it
            draft = it.initial
            message = it.notice
        }
    }

    fun edit(doc: Document, value: String) {
        if (busy || selected !== doc) return
        draft = value
        val version = ++revision
        message = "Запись черновика…"
        worker.execute {
            if (version != revision) return@execute
            val success = doc.checkpoint(value)
            viewModelScope.launch {
                if (revision == version) message = when {
                    !success -> "Ошибка черновика. Не закрывайте редактор."
                    value == doc.body -> ""
                    else -> "Черновик записан"
                }
            }
        }
    }

    fun save() {
        val doc = selected ?: return
        val value = draft
        perform("Ошибка записи. Правки остались в редакторе.", { doc.save(value) }) {
            if (it.success) {
                selected = it.document
                draft = it.document.initial
            }
            message = it.message
        }
    }
}

@Composable
private fun VaultScreen(editor: Editor) {
    val doc = editor.selected
    val enabled = !editor.busy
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
        if (!enabled) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (editor.message.isNotEmpty()) Text(editor.message)
        if (board != null) {
            TextButton(::back, enabled = enabled) { Text("‹ Файлы") }
            LazyColumn {
                items(board.projects) { project ->
                    TextButton({ editor.backlog(project) }, enabled = enabled && board.project != project) {
                        Text(project)
                    }
                }
                if (board.projects.isEmpty()) item { Text("Нет проектов с задачами") }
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
            key(doc) {
                OutlinedTextField(editor.draft, { editor.edit(doc, it) }, readOnly = !enabled,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.fillMaxWidth().weight(1f))
            }
        }
    }
}
