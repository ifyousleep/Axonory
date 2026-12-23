package dev.secondbrain.prototype

import android.app.Application
import android.content.Intent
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
import dev.secondbrain.vault.*
import kotlinx.coroutines.launch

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
    var storage by mutableStateOf<Storage?>(null)
    var selected by mutableStateOf<Document?>(null)
    var draft by mutableStateOf("")
    var message by mutableStateOf("")
    var busy by mutableStateOf(false)
    @Volatile private var revision = 0
    private var pendingTree: Uri? = null
    private val prefs get() = app.getSharedPreferences("vault", 0)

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

    fun switch(uri: Uri?, restore: Boolean = false) {
        if (busy && uri != null) {
            pendingTree = uri
            return
        }
        val old = selected
        val value = draft
        perform("Не удалось открыть папку или записать черновик. Выберите локальную папку заново.", {
            check(old?.checkpoint(value) != false)
            val previous = prefs.getString("tree", null)?.let(Uri::parse)
            val chosen = if (restore) previous else uri
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            val drafts = app.noBackupFilesDir.resolve("Drafts")
            val next = if (chosen == null) Demo(demoRoot(app), drafts) else {
                Tree(app.contentResolver, chosen, drafts)
            }
            val items = next.list("")
            if (!restore && chosen != null) app.contentResolver.takePersistableUriPermission(chosen, flags)
            check(prefs.edit().putString("tree", chosen?.toString()).commit())
            if (previous != null && previous != chosen) {
                runCatching { app.contentResolver.releasePersistableUriPermission(previous, flags) }
            }
            next to items
        }) { (next, items) ->
            storage = next
            show("", items)
        }
    }

    private fun show(path: String, items: List<Item>) {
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
    fun back() = editor.browse(if (doc == null) Paths.parent(editor.folder) else editor.folder)
    BackHandler(doc != null || editor.folder.isNotEmpty() || editor.busy) { if (enabled) back() }
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ picker.launch(null) }, enabled = enabled) { Text("Выбрать папку") }
            TextButton({ editor.switch(null) }, enabled = enabled) { Text("Демо") }
        }
        Text(editor.storage?.label ?: "SecondBrain", color = MaterialTheme.colorScheme.primary)
        Text(doc?.id?.path ?: editor.folder.ifEmpty { "/" }, style = MaterialTheme.typography.titleMedium)
        if (!enabled) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (editor.message.isNotEmpty()) Text(editor.message)
        if (doc == null) {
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
                Button(editor::save, enabled = enabled && doc.body != editor.draft) {
                    Text(if (editor.storage is Tree) "Сохранить копию" else "Сохранить")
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
