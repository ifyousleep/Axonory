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
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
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
import com.ifyou.axonory.workflow.*

class MainActivity : ComponentActivity() {
    private val editor by viewModels<Editor>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(axonoryColors(isSystemInDarkTheme())) {
                Surface { VaultScreen(editor) }
            }
        }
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
        if (review == null && task == null) folder = doc.id.folder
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
    internal var projectName by mutableStateOf<String?>(null)
        private set
    internal var task by mutableStateOf<TaskDetails?>(null)
        private set
    internal var creation by mutableStateOf<NewCard?>(null)
    var board by mutableStateOf<Backlog?>(null)

    var section by mutableStateOf(Section.INBOX)
        private set
    private var lastProject: String? = null

    fun navigate(target: Section) {
        if (busy || selected != null || controller == null) return
        if (target == Section.NOTES) browse(folder) else backlog(lastProject, target = target)
    }

    internal var thought by mutableStateOf<Thought?>(null)
    internal var review by mutableStateOf<ReviewEntry?>(null)
    internal var capturedId by mutableStateOf<String?>(null)
        private set

    fun startThought() {
        if (busy || selected != null || controller == null) return
        capturedId = null
        thought = Thought()
    }

    fun finishNotice(id: String, open: Boolean) {
        if (id != capturedId) return
        capturedId = null
        if (!open || busy || selected != null || thought != null) return
        val row = board?.inbox?.find { it.expected.noteId == id } ?: return
        section = Section.INBOX
        review = ReviewEntry(row, board?.project)
    }

    internal fun reviewEntry(row: InboxRow) {
        capturedId = null
        review = ReviewEntry(row, board?.project)
        message = ""
    }

    fun capture() {
        val form = thought ?: return
        val current = controller ?: return
        if (busy || !form.ready || form.checking) return
        val store = storage as? WorkingBrowser ?: return
        val command = form.command(store.vault.identity)
        val attempt = form.copy(pending = command, attempts = form.attempts + 1)
        val project = lastProject
        val path = folder
        val refreshFiles = section == Section.NOTES
        perform("Запись не подтверждена", {
            val result = current.show(project, command)
            val listing = if (refreshFiles) runCatching { store.list(path) }.getOrNull() else null
            result to listing
        }, failed = {
            board = null
            thought = attempt.copy(failure = message)
        }) { (result, listing) ->
            if (refreshFiles) {
                files = listing.orEmpty()
                if (listing == null) message = "Не удалось обновить папку. Откройте «Заметки» ещё раз."
            }
            board = result.board
            if (form.confirmed(command, result.captured)) {
                thought = null
                capturedId = command.noteId
            } else {
                thought = attempt.copy(failure = result.message.ifBlank { "Запись не подтверждена" })
            }
        }
    }

    fun checkInbox() {
        val current = controller ?: return
        val form = thought ?: return
        val project = lastProject
        perform("Не удалось проверить Inbox", { current.show(project, null) }, failed = {
            thought = form.copy(failure = message)
        }) { result ->
            board = result.board
            thought = if (result.board != null) form.copy(checking = true)
                else form.copy(failure = result.message)
        }
    }

    fun openEntry() {
        val row = review?.row ?: return
        val store = storage ?: return
        perform("Не удалось открыть запись", { store.open(row.expected.address.path) }) { show(it, it.notice) }
    }

    fun returnFromEntry(discard: Boolean = false) {
        val doc = selected ?: return
        val value = draft
        val current = controller ?: return
        val project = review?.projectName
        perform("Не удалось обновить Inbox", {
            if (!discard) leave(doc, value)
            current.show(project, null)
        }) { result ->
            selected = null
            draft = ""
            stuck = false
            board = result.board
            message = result.message
            review = review?.refreshed(result.board)
            val id = review?.row?.expected?.noteId
            if (result.board?.inbox?.none { it.expected.noteId == id } == true)
                message = "Запись больше не в Inbox. Проверьте файл."
        }
    }

    /** The notice reports an action that already finished. It stays visible after the reload. */
    fun backlog(
        project: String? = null, change: WorkflowCommand? = null, target: Section = section, notice: String = ""
    ) {
        val current = controller ?: return
        if (selected != null || busy) return
        capturedId = null
        perform("Ошибка чтения задач", {
            // Notes always reloads the folder on entry, including after failed commands.
            current.show(project, change)
        }) {
            review = if (change is Triage && it.board != null && it.message.isEmpty()) null
                else review?.refreshed(it.board)
            section = target
            board = it.board
            lastProject = it.board?.project ?: project
            message = joined(notice, it.message)
        }
    }

    private fun joined(vararg parts: String) = parts.filter { it.isNotBlank() }.joinToString("\n")

    internal fun beginCreation(form: NewCard) {
        if (busy) return
        capturedId = null
        message = ""
        creation = form
    }

    internal fun projectBack() {
        if (busy) return
        message = ""
        when {
            creation != null -> creation = null
            task != null -> task = null
            else -> projectName = null
        }
        if (creation == null && (board == null || projectName != null && board?.project != projectName)) {
            val name = projectName
            if (name != null) project(name) else navigate(Section.PROJECTS)
        }
    }

    internal fun project(
        name: String, taskId: String? = null, command: WorkflowCommand? = null, discard: Boolean = false,
        notice: String = ""
    ) {
        val current = controller ?: return
        val store = storage as? WorkingBrowser ?: return
        val doc = selected
        val value = draft
        val previous = projectName
        capturedId = null
        perform("Не удалось обновить проект. Проверьте файлы и повторите чтение.", {
            if (doc != null && !discard) leave(doc, value)
            current.loadProject(store, name, taskId, command)
        }) { result ->
            if (doc != null) {
                selected = null
                draft = ""
                stuck = false
            }
            board = result.board
            task = result.task
            message = joined(notice, result.error)
            if (creation != null && !result.confirmed) return@perform
            creation = null
            projectName = when {
                result.task != null -> result.task.note.project
                result.board == null -> previous ?: name
                result.board.project == name -> name
                else -> {
                    if (message.isEmpty()) message = "Проект больше не доступен."
                    null
                }
            }
            lastProject = projectName ?: board?.project
        }
    }

    internal fun openTaskFile() {
        val note = task?.note ?: return
        val store = storage ?: return
        perform("Карточка изменилась. Откройте её заново.", {
            store.open(note.path).also { check(it.version == note.version) }
        }) { show(it, it.notice) }
    }

    private fun resetProject() {
        task = null
        projectName = null
        creation = null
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
            restore -> "Последнее хранилище не открылось. Выберите другое."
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
            if (restore && chosen == null && !prefs.getBoolean("demo", false)) return@perform null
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
            val nextController = (next as? WorkingBrowser)?.let { BoardController(it.vault) }
            val initial = nextController?.show(null, null)
            check(prefs.edit().putString("working", chosen).putBoolean("demo", chosen == null).commit())
            OpenedVault(next, items, report, nextController, initial)
        }, failed = { known?.let { ids = it } }) { opened ->
            ids = known.orEmpty()
            if (opened != null) {
                resetProject()
                thought = null
                review = null
                capturedId = null
                controller = opened.controller
                storage = opened.browser
                show("", opened.files)
                val initial = opened.initial
                if (initial != null) section = Section.INBOX
                board = initial?.board
                lastProject = board?.project
                message = joined(opened.report, initial?.message.orEmpty())
            }
        }
    }

    private data class OpenedVault(
        val browser: Browser, val files: List<Item>, val report: String,
        val controller: BoardController?, val initial: BoardResult?
    )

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
        capturedId = null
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
                result.removed && task != null -> {
                    selected = null
                    task = null
                    draft = ""
                    stuck = false
                    project(requireNotNull(projectName), notice = result.message)
                }
                result.removed && review != null -> {
                    review = null
                    selected = null
                    draft = ""
                    stuck = false
                    backlog(lastProject, notice = result.message)
                }
                result.removed -> show(doc.id.folder, items)
                result.success -> show(result.document, "")
            }
            message = result.message
        }
    }

    fun acceptDisk() = settle { doc, _ -> doc.acceptDisk() }
    fun saveCopy() = settle { doc, value -> doc.saveCopy(value) }

    fun discard() {
        task?.let { return project(requireNotNull(projectName), it.note.version.noteId, discard = true) }
        if (review != null) return returnFromEntry(discard = true)
        selected = null
        browse(folder)
    }

    private fun show(path: String, items: List<Item>) {
        section = Section.NOTES
        board = null
        selected = null
        draft = ""
        stuck = false
        folder = path
        files = items
    }

    fun browse(path: String) {
        capturedId = null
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
        capturedId = null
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
    var path by remember { mutableStateOf<String?>(null) }
    val managed = editor.storage is WorkingBrowser
    if (path != null) AlertDialog(
        onDismissRequest = { path = null },
        title = { Text("Путь от корня с .md") },
        text = { OutlinedTextField(path.orEmpty(), { path = it }, singleLine = true) },
        confirmButton = { TextButton({ editor.changePath(path.orEmpty()); path = null }) { Text("Применить") } }
    )
    val target = backTarget(editor.section, managed, editor.folder, doc != null)
    fun back() {
        if (doc != null && editor.task != null) {
            return editor.project(requireNotNull(editor.projectName), editor.task?.note?.version?.noteId)
        }
        if (doc != null && editor.review != null) return editor.returnFromEntry()
        when (target) {
            is BackTarget.Folder -> editor.browse(target.path)
            BackTarget.Inbox -> editor.navigate(Section.INBOX)
            BackTarget.Exit -> Unit
        }
    }
    BackHandler(target != BackTarget.Exit || editor.busy) { if (enabled) back() }
    val lists = key((editor.storage as? WorkingBrowser)?.vault?.identity) { rememberSaveableStateHolder() }
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
        if (!enabled && !editor.saving) LinearProgressIndicator(Modifier.fillMaxWidth())
        val thought = editor.thought
        val entry = editor.review
        if (thought != null) {
            CaptureScreen(editor, thought)
        } else if (doc == null && entry != null) {
            ReviewScreen(editor, entry)
        } else if (doc == null && (editor.projectName != null || editor.creation != null)) {
            ProjectScreen(editor, lists)
        } else if (doc == null) {
            VaultHome(editor, lists, { picker.launch(null) }, { exportPicker.launch(null) }) {
                path = if (editor.folder.isEmpty()) "" else editor.folder + "/"
            }
        } else {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(doc.id.path, style = MaterialTheme.typography.titleMedium)
                if (editor.message.isNotEmpty()) Text(editor.message)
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
}
