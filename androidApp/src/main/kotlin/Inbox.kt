package com.ifyou.axonory

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.texts.destinationHint
import com.ifyou.axonory.texts.filedText
import com.ifyou.axonory.views.InboxRow
import com.ifyou.axonory.workflow.Classification

internal fun LazyListScope.inboxRows(rows: List<InboxRow>, enabled: Boolean, open: ((InboxRow) -> Unit)? = null) {
    val previews = rows.map { Preview.from(it.text) }
    val counts = previews.groupingBy { it }.eachCount()
    itemsIndexed(rows, key = { _, row -> row.expected.noteId }) { i, row ->
        val preview = previews[i]
        val click = if (open == null) Modifier else Modifier.clickable(enabled, "Разобрать", Role.Button) { open(row) }
        Column(click.fillMaxWidth().padding(horizontal = 20.dp)) {
            Column(Modifier.padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(preview.first, fontSize = 17.sp, lineHeight = 24.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (preview.rest.isNotEmpty()) Text(preview.rest, style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (counts.getValue(preview) > 1 || open == null) Text(row.expected.address.path,
                    style = MaterialTheme.typography.labelSmall)
            }
            HorizontalDivider()
        }
    }
}

@Composable
internal fun CaptureNotice(editor: Editor) {
    val id = editor.session.capturedId ?: return
    val host = remember { SnackbarHostState() }
    LaunchedEffect(id) {
        val result = host.showSnackbar("Добавлено в Inbox", "Открыть", duration = SnackbarDuration.Short)
        editor.inbox.finishNotice(id, result == SnackbarResult.ActionPerformed)
    }
    SnackbarHost(host)
}

@Composable
internal fun FiledNotice(editor: Editor) {
    val filed = editor.session.filed ?: return
    val host = remember { SnackbarHostState() }
    LaunchedEffect(filed) {
        val result = host.showSnackbar(filedText(filed.task, filed.project), "Открыть", duration = SnackbarDuration.Long)
        editor.navigator.finishFiled(filed, result == SnackbarResult.ActionPerformed)
    }
    SnackbarHost(host)
}

@Composable
internal fun InboxBar(
    title: String, enabled: Boolean, close: Boolean = false, actions: @Composable () -> Unit = {}, back: () -> Unit
) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        IconButton(back, enabled = enabled) {
            Icon(painterResource(if (close) R.drawable.close else R.drawable.back),
                if (close) "Закрыть" else "Назад")
        }
        Text(title, Modifier.weight(1f).padding(start = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        actions()
    }
}

@Composable
internal fun ConfirmLeave(text: String, stay: () -> Unit, leave: () -> Unit) {
    AlertDialog(onDismissRequest = stay, title = { Text("Закрыть без сохранения?") },
        text = { Text(text) },
        confirmButton = { TextButton(leave) { Text("Закрыть") } },
        dismissButton = { TextButton(stay) { Text("Остаться") } })
}

@Composable
internal fun CaptureScreen(editor: Editor, form: Thought) {
    var confirm by rememberSaveable { mutableStateOf(false) }
    val enabled = !editor.busy
    fun close() {
        when {
            !enabled -> return
            form.checking -> editor.inbox.thought = form.copy(checking = false)
            form.input.text.isNotEmpty() -> confirm = true
            else -> editor.inbox.thought = null
        }
    }
    BackHandler { close() }
    if (confirm) ConfirmLeave("Введённый текст исчезнет из формы.", { confirm = false }) { editor.inbox.thought = null }
    if (form.checking) {
        Column(Modifier.fillMaxSize()) {
            InboxBar("Проверить Inbox", enabled, back = ::close)
            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                val rows = editor.session.board?.inbox.orEmpty()
                if (rows.isEmpty()) item { Text("В Inbox нет записей", Modifier.padding(20.dp)) }
                inboxRows(rows, false)
                end()
            }
        }
        return
    }
    val focus = remember { FocusRequester() }
    val scroll = rememberScrollState()
    val manager = LocalFocusManager.current
    LaunchedEffect(form.attempts, form.failure) {
        if (form.failure == null) focus.requestFocus()
        else {
            manager.clearFocus()
            scroll.scrollTo(0)
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().aboveBar().onPreviewKeyEvent {
        when {
            // A thought has no use for a tab, and without a mouse the buttons would be out of reach.
            it.key == Key.Tab && !it.isCtrlPressed && !it.isAltPressed -> {
                if (it.type == KeyEventType.KeyDown) manager.moveFocus(if (it.isShiftPressed) FocusDirection.Previous else FocusDirection.Next)
                true
            }
            it.key == Key.Enter && it.isCtrlPressed -> {
                if (it.type == KeyEventType.KeyDown) editor.inbox.capture()
                true
            }
            else -> false
        }
    }) {
        val compact = maxHeight < 250.dp
        Column(Modifier.fillMaxSize()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (compact) {
                    IconButton(::close, enabled = enabled) { Icon(painterResource(R.drawable.close), "Закрыть") }
                    Text(editor.session.storage?.label.orEmpty(), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Button(editor.inbox::capture, Modifier.padding(end = 12.dp), enabled = enabled && form.ready) { Text("В Inbox") }
                } else InboxBar("Новая мысль", enabled, close = true, back = ::close)
            }
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(horizontal = 20.dp)) {
                if (!compact) Text("Inbox  /  " + editor.session.storage?.label.orEmpty(), color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(vertical = 12.dp))
                if (form.failure != null) {
                    Text("Запись не подтверждена", style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    Text("Проверьте Inbox перед повтором. Если изменить текст, он будет отправлен как новая мысль.")
                    var details by remember { mutableStateOf(false) }
                    if (details) Text(form.failure, style = MaterialTheme.typography.bodyMedium)
                    TextButton({ details = !details }) { Text(if (details) "Скрыть подробности" else "Подробности") }
                    TextButton(editor.inbox::checkInbox, enabled = enabled) { Text("Проверить Inbox") }
                }
                BasicTextField(form.input, { if (!editor.busy && editor.inbox.thought != null) editor.inbox.thought = form.copy(input = it) },
                    Modifier.fillMaxWidth().padding(top = if (compact) 0.dp else 12.dp).focusRequester(focus)
                        .semantics { contentDescription = "Мысль" },
                    readOnly = !enabled, minLines = 6,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 18.sp, lineHeight = 28.sp,
                        color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    decorationBox = { field ->
                        Box {
                            if (form.input.text.isEmpty()) Text("Что хотите запомнить?", fontSize = 18.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            field()
                        }
                    })
            }
            if (!compact) Button(editor.inbox::capture, Modifier.align(Alignment.End).padding(horizontal = 20.dp, vertical = 8.dp),
                enabled = enabled && form.ready) { Text("В Inbox") }
        }
    }
}

@Composable
internal fun Options(labels: List<String>, index: Int, enabled: Boolean, select: (Int) -> Unit) {
    if (LocalDensity.current.fontScale > 1.3f) {
        labels.forEachIndexed { i, label ->
            FilterChip(index == i, { select(i) }, { Text(label) }, Modifier.fillMaxWidth(), enabled)
        }
    } else SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        labels.forEachIndexed { i, label ->
            SegmentedButton(index == i, { select(i) }, SegmentedButtonDefaults.itemShape(i, labels.size),
                enabled = enabled) { Text(label) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReviewScreen(editor: Editor, entry: ReviewEntry) {
    val enabled = !editor.busy
    val board = editor.session.board
    var confirm by rememberSaveable { mutableStateOf(false) }
    var choose by remember { mutableStateOf(false) }
    fun close() {
        if (!enabled) return
        if (entry.title.isNotEmpty() || entry.customName != null) confirm = true else editor.inbox.review = null
    }
    BackHandler { close() }
    if (confirm) ConfirmLeave("Введённые данные исчезнут. Запись останется в Inbox.",
        { confirm = false }) { editor.inbox.review = null }
    val scroll = rememberScrollState()
    val manager = LocalFocusManager.current
    LaunchedEffect(editor.message) {
        if (editor.message.isNotEmpty()) {
            manager.clearFocus()
            scroll.scrollTo(0)
        }
    }
    val task = entry.kind == Classification.TASK
    val command = entry.command(board)
    val submit: @Composable (Modifier) -> Unit = { modifier ->
        Button({ if (command != null) editor.navigator.backlog(board?.project, command) }, modifier, enabled = enabled && command != null) {
            Text(if (task) "Сделать задачей" else "Сделать заметкой")
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().aboveBar()) {
        val compact = maxHeight < 250.dp && WindowInsets.isImeVisible
        Column(Modifier.fillMaxSize()) {
            if (!compact) InboxBar("Разобрать", enabled, actions = {
                CardMenu("Удалить запись…", enabled, { editor.navigator.reveal(entry.row.expected.address.path) }) { editor.trash.ask(entry.row.expected) }
            }, back = ::close)
            Column(Modifier.weight(1f).verticalScroll(scroll).padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // The keyboard leaves no room for the bar and the button, so they scroll with the form.
                if (compact) TextButton(::close, enabled = enabled) { Text("Назад") }
                if (editor.message.isNotEmpty()) Text(editor.message, color = MaterialTheme.colorScheme.error)
                Text(entry.row.text)
                TextButton(editor.inbox::openEntry, enabled = enabled) { Text("Открыть файл") }
                HorizontalDivider()
                Options(listOf("Задача", "Заметка"), if (task) 0 else 1, enabled) {
                    editor.inbox.review = entry.copy(kind = if (it == 0) Classification.TASK else Classification.NOTE)
                }
                Box {
                    OutlinedButton({ choose = true }, Modifier.fillMaxWidth(),
                        enabled = enabled && !board?.projects.isNullOrEmpty()) {
                        Text("Проект   ·   " + (entry.projectName ?: "Выберите проект"), Modifier.weight(1f))
                        Icon(painterResource(R.drawable.expand), null)
                    }
                    DropdownMenu(choose, { choose = false }) {
                        board?.projects?.forEach { project ->
                            DropdownMenuItem({ Text(project) }, {
                                choose = false
                                editor.inbox.review = entry.copy(projectName = project)
                                editor.navigator.backlog(project)
                            })
                        }
                    }
                }
                // While another project is being read, the lists still belong to the previous one.
                if (editor.busy) Unit else if (board != null && board.project != entry.projectName) {
                    Text("Проект недоступен. Выберите проект заново.", color = MaterialTheme.colorScheme.error)
                } else board?.destinationHint?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (board == null) {
                    if (enabled) TextButton({ editor.navigator.backlog(entry.projectName) }) { Text("Повторить чтение") }
                } else if (board.inbox.none { it.expected == entry.row.expected }) {
                    Text("Вернитесь в Inbox и проверьте актуальную запись.", color = MaterialTheme.colorScheme.error)
                }
                OutlinedTextField(entry.title, { text -> editor.inbox.edit(entry) { it.copy(title = text) } }, Modifier.fillMaxWidth(),
                    enabled = enabled, label = { Text("Заголовок") }, singleLine = true)
                if (task) {
                    Text("Приоритет", color = MaterialTheme.colorScheme.primary)
                    Options(listOf("—") + Priority.entries.map { it.token }, (entry.priority?.ordinal ?: -1) + 1, enabled) {
                        editor.inbox.review = entry.copy(priority = Priority.entries.getOrNull(it - 1))
                    }
                }
                if (entry.title.isNotBlank() || entry.customName != null) {
                    val problem = entry.nameError(board)
                    // Emptying the field returns to the suggested name.
                    OutlinedTextField(entry.name(board), { text -> editor.inbox.edit(entry) { it.copy(customName = text.ifEmpty { null }) } },
                        Modifier.fillMaxWidth(), enabled = enabled, label = { Text("Имя файла") }, singleLine = true,
                        isError = problem != null, supportingText = problem?.let { { Text(it) } })
                }
                if (compact) submit(Modifier)
                Text("Запись уйдёт из Inbox. Её текст сохранится.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!compact) submit(Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
        }
    }
}
