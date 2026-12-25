package com.ifyou.axonory.ui.forms

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.forms.Form
import com.ifyou.axonory.forms.FormKind
import com.ifyou.axonory.forms.ProjectFlaw
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.texts.text
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.common.ConfirmLeave
import com.ifyou.axonory.ui.common.InboxBar
import com.ifyou.axonory.ui.common.Notice
import com.ifyou.axonory.ui.common.Options
import com.ifyou.axonory.ui.common.Symbol
import com.ifyou.axonory.ui.common.aboveBar
import com.ifyou.axonory.ui.projects.Picker
import com.ifyou.axonory.ui.projects.receivers

/** A file without properties: a new note or another path for the open one. */
@Composable
internal fun PathScreen(editor: Editor, form: Form) {
    val moving = form.kind is FormKind.Move
    val enabled = !editor.busy
    val filling = editor.forms.filling(form)
    val refused = editor.forms.refused
    val problem = refused ?: filling.flaws.file?.text
    val proposed = rememberSaveable(form.id) { form.name }
    var confirm by rememberSaveable { mutableStateOf(false) }
    fun close() {
        if (enabled) if (form.name != proposed) confirm = true else editor.forms.close()
    }
    BackHandler { close() }
    if (confirm) ConfirmLeave("Введённый путь исчезнет из формы.", { confirm = false }, editor.forms::close)
    val focus = remember { FocusRequester() }
    LaunchedEffect(refused) { focus.requestFocus() }
    Column(Modifier.fillMaxSize().aboveBar()) {
        InboxBar(if (moving) "Имя и папка" else "Новая заметка", enabled, close = true, back = ::close)
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            OutlinedTextField(editor.forms.path, { editor.forms.type(form, it) },
                Modifier.fillMaxWidth().focusRequester(focus), readOnly = !enabled, label = { Text("Путь от корня") },
                isError = problem != null, singleLine = true,
                supportingText = problem?.let { { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) } },
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { editor.forms.submit() }))
            Button(editor.forms::submit, enabled = enabled && filling.ready) {
                Text(if (moving) "Применить" else "Создать заметку")
            }
            Text(if (moving) "Переименуется файл заметки, её текст останется прежним. Ссылки на неё в других файлах автоматически не изменятся."
                else "Папка должна существовать. Имя файла можно изменить позже.",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** A new task, note or project. It stays until the core has confirmed the file. */
@Composable
internal fun CreationScreen(editor: Editor, form: Form) {
    val task = form.kind == FormKind.Task
    val note = form.kind == FormKind.Note
    var confirm by rememberSaveable { mutableStateOf(false) }
    fun close() {
        if (editor.busy) return
        if (form.title.isNotEmpty() || form.custom != null) confirm = true else editor.forms.close()
    }
    BackHandler { close() }
    if (confirm) ConfirmLeave("Данные формы будут потеряны.", { confirm = false }) {
        confirm = false
        editor.forms.close()
    }
    val filling = editor.forms.filling(form)
    val made = filling.made
    val flaws = filling.flaws
    val refused = editor.forms.refused.orEmpty()
    val enabled = !editor.busy && made == null
    val board = editor.session.board
    val receivers = remember(board) { board?.receivers.orEmpty() }
    var choose by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    if (choose) Picker("Проект", receivers, form.project, { it }, { choose = false }) { project ->
        editor.forms.edit(form) { it.copy(project = project) }
    }
    val submit: @Composable (Modifier) -> Unit = { modifier ->
        if (made != null) Button({ editor.forms.open(made) }, modifier, enabled = !editor.busy) {
            Text(if (task) "Открыть задачу" else if (note) "Открыть заметку" else if (form.assign != null) "Добавить заметку в проект" else "Открыть проект")
        } else Button({
            focus.clearFocus()
            editor.forms.submit()
        }, modifier, enabled = enabled && filling.ready) {
            Text(if (task) "Создать задачу" else if (note) "Создать заметку" else "Создать проект")
        }
    }
    val scroll = rememberScrollState()
    LaunchedEffect(refused) {
        if (refused.isNotEmpty()) {
            focus.clearFocus()
            scroll.scrollTo(0)
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxHeight < 250.dp
        Column(Modifier.fillMaxSize().aboveBar()) {
            if (!compact) InboxBar(if (task) "Новая задача" else if (note) "Новая заметка" else "Новый проект", !editor.busy, close = true, back = ::close)
            if (!compact && refused.isNotEmpty()) Text(refused, Modifier.fillMaxWidth().heightIn(max = 112.dp)
                .verticalScroll(rememberScrollState()).padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.error)
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                if (compact) {
                    TextButton(::close) { Text("Назад") }
                    if (refused.isNotEmpty()) Text(refused, color = MaterialTheme.colorScheme.error)
                }
                if (task || note) {
                    OutlinedButton({ choose = true }, Modifier.fillMaxWidth(), enabled && receivers.isNotEmpty()) {
                        Text("Проект   ·   " + (form.project ?: "Выберите проект"), Modifier.weight(1f))
                        Symbol(R.drawable.expand)
                    }
                    flaws.project?.let {
                        Text(if (it == ProjectFlaw.CLOSED) "Проект не принимает новые записи. Проверьте, что описание у него одно."
                            else "Сначала создайте проект с описанием.", color = MaterialTheme.colorScheme.error)
                    }
                }
                OutlinedTextField(form.title, { text -> editor.forms.edit(form) { it.copy(title = text) } }, Modifier.fillMaxWidth(),
                    enabled = enabled, singleLine = true, label = { Text(if (task || note) "Заголовок" else "Название") },
                    isError = flaws.title != null, supportingText = flaws.title?.let { { Text(it.text) } })
                if (task) {
                    Text("Приоритет", color = MaterialTheme.colorScheme.primary)
                    Options(Priority.entries.map { it.token }, form.priority?.ordinal ?: -1, enabled) { index ->
                        editor.forms.edit(form) { it.copy(priority = Priority.entries[index]) }
                    }
                }
                OutlinedTextField(form.name, { text -> editor.forms.edit(form) { it.copy(custom = text) } }, Modifier.fillMaxWidth(),
                    enabled = enabled, singleLine = true, label = { Text("Путь от корня") },
                    isError = flaws.file != null, supportingText = flaws.file?.let { { Text(it.text) } })
                if (compact) submit(Modifier)
                Notice(if (task) "Задача появится в группе «Открытые»."
                    else if (note) "Заметка откроется в редакторе. Папка должна существовать."
                    else if (form.assign != null) "Этот файл станет описанием проекта. Выбранная заметка сразу попадёт в него, её файл останется на месте."
                    else "Этот файл станет описанием проекта. Выберите существующую папку или оставьте файл в корне.")
            }
            if (!compact) submit(Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
        }
    }
}
