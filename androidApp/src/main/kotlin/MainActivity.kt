package dev.secondbrain.prototype

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

class MainActivity : ComponentActivity() {
    private val editor by viewModels<Editor>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { MaterialTheme { Surface { VaultScreen(editor) } } }
    }
}

class Editor(app: Application) : AndroidViewModel(app) {
    var files by mutableStateOf(emptyList<Entry>())
    var selected by mutableStateOf<File?>(null)
    var draft by mutableStateOf("")
    var message by mutableStateOf("")
    var busy by mutableStateOf(false)
    private var note: Note? = null
    private var savedBody by mutableStateOf("")
    val dirty get() = savedBody != draft && selected != null

    init { refresh() }

    private fun perform(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = ""
        viewModelScope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message = "Не удалось прочитать хранилище"
            } finally {
                busy = false
            }
        }
    }

    fun refresh() = perform {
        files = withContext(Dispatchers.IO) { demoFiles(getApplication()) }
    }

    fun open(file: File) = perform {
        val loaded = withContext(Dispatchers.IO) { DemoFile(file).open() }
        note = loaded.note
        savedBody = loaded.note.body
        draft = loaded.draft
        selected = file
        message = when {
            loaded.damagedDraft -> "Повреждённый черновик сохранён отдельно (.invalid). Открыт оригинал."
            loaded.conflict -> "Черновик восстановлен. Файл изменён, правки сохранятся отдельно."
            loaded.recovered -> "Черновик восстановлен"
            else -> ""
        }
    }

    private val writes = Mutex()
    private var pending: Job? = null

    fun edit(value: String) {
        if (busy) return
        val file = DemoFile(selected ?: return)
        val session = note ?: return
        draft = value
        val data = if (dirty) session.checkpoint(value) else null
        pending?.cancel()
        message = "Запись черновика…"
        pending = viewModelScope.launch {
            try {
                writes.withLock { withContext(Dispatchers.IO) { file.persist(data) } }
                message = if (data == null) "" else "Черновик записан"
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message = "Не удалось обновить черновик. Сохраните заметку перед выходом."
            }
        }
    }

    fun close() = perform {
        pending?.join()
        if (dirty) {
            val file = DemoFile(requireNotNull(selected))
            if (!withContext(Dispatchers.IO) { runCatching { file.persist(null) }.isSuccess }) {
                message = "Не удалось удалить черновик"
                return@perform
            }
        }
        selected = null
        note = null
        savedBody = ""
        draft = ""
        message = ""
        files = withContext(Dispatchers.IO) { demoFiles(getApplication()) }
    }

    fun save() = perform {
        pending?.join()
        val session = requireNotNull(note)
        val file = DemoFile(requireNotNull(selected))
        val text = draft
        val result = withContext(Dispatchers.IO) { session.save(text, file) }
        when (result) {
            SaveResult.SAVED -> message = "Сохранено"
            SaveResult.CONFLICT -> {
                val local = session.render(text)
                val copy = withContext(Dispatchers.IO) { runCatching { file.conflictCopy(local) }.getOrNull() }
                if (copy == null) {
                    message = "Конфликт. Не удалось создать копию. Правки остались в редакторе."
                    return@perform
                }
                selected = copy
                note = Note(local)
                message = "Конфликт. Открыта отдельная копия, исходный файл не изменён."
            }
            SaveResult.FAILED -> {
                message = "Ошибка записи. Правки остались в редакторе."
                return@perform
            }
        }
        savedBody = requireNotNull(note).body
        draft = savedBody
        if (!withContext(Dispatchers.IO) { runCatching { file.persist(null) }.isSuccess }) {
            message += " Не удалось удалить черновик."
        }
    }
}

@Composable
private fun VaultScreen(editor: Editor) {
    val selected = editor.selected
    var confirm by remember { mutableStateOf(false) }
    fun back() {
        if (!editor.busy) {
            if (editor.dirty) confirm = true else editor.close()
        }
    }
    BackHandler(enabled = selected != null) { back() }
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (selected == null) {
            Text("SecondBrain", style = MaterialTheme.typography.headlineLarge)
            Text("Тестовое хранилище", color = MaterialTheme.colorScheme.primary)
            LazyColumn {
                items(editor.files) { (file, hasDraft) ->
                    HorizontalDivider()
                    TextButton(onClick = { editor.open(file) }, enabled = !editor.busy,
                        modifier = Modifier.fillMaxWidth()) {
                        Text(if (hasDraft) "• ${file.name}" else file.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        Text("›")
                    }
                }
            }
            if (!editor.busy && editor.files.isEmpty()) {
                TextButton(onClick = editor::refresh) { Text("Обновить список") }
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = ::back, enabled = !editor.busy) { Text("‹ Заметки") }
                Button(onClick = editor::save, enabled = !editor.busy && editor.dirty) { Text("Сохранить") }
            }
            Text(selected.name, style = MaterialTheme.typography.titleLarge)
        }
        if (editor.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (editor.message.isNotEmpty()) Text(editor.message)
        if (selected != null) {
            OutlinedTextField(
                value = editor.draft,
                onValueChange = editor::edit,
                readOnly = editor.busy,
                textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                modifier = Modifier.fillMaxWidth().weight(1f)
            )
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Удалить черновик и выйти?") },
        confirmButton = { TextButton(onClick = { confirm = false; editor.close() }) { Text("Отбросить правки") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Остаться") } }
    )
}
