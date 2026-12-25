package com.ifyou.axonory.ui.inbox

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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ifyou.axonory.R
import com.ifyou.axonory.inbox.Review
import com.ifyou.axonory.inbox.Thought
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.texts.filedText
import com.ifyou.axonory.texts.text
import com.ifyou.axonory.trash.TrashIntent
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.ReadingNotice
import com.ifyou.axonory.ui.common.CardMenu
import com.ifyou.axonory.ui.common.ConfirmLeave
import com.ifyou.axonory.ui.common.InboxBar
import com.ifyou.axonory.ui.common.Options
import com.ifyou.axonory.ui.common.aboveBar
import com.ifyou.axonory.ui.common.end
import com.ifyou.axonory.ui.projects.receivers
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
    val id = editor.session.captured ?: return
    val host = remember { SnackbarHostState() }
    LaunchedEffect(id) {
        val result = host.showSnackbar("Добавлено в Inbox", "Открыть", duration = SnackbarDuration.Short)
        editor.navigator.finishCaptured(id, result == SnackbarResult.ActionPerformed)
    }
    SnackbarHost(host)
}

@Composable
internal fun FiledNotice(editor: Editor) {
    val moved = editor.session.moved ?: return
    val host = remember { SnackbarHostState() }
    LaunchedEffect(moved) {
        val result = host.showSnackbar(filedText(moved.task, moved.project), "Открыть", duration = SnackbarDuration.Long)
        editor.navigator.finishMoved(moved, result == SnackbarResult.ActionPerformed)
    }
    SnackbarHost(host)
}

@Composable
internal fun CaptureScreen(editor: Editor, form: Thought) {
    var confirm by rememberSaveable { mutableStateOf(false) }
    val enabled = !editor.busy
    val ready = enabled && !form.blank
    val failure = editor.inbox.failure
    fun close() {
        when {
            !enabled -> return
            form.checking -> editor.inbox.checked()
            form.text.isNotEmpty() -> confirm = true
            else -> editor.inbox.drop()
        }
    }
    BackHandler { close() }
    if (confirm) ConfirmLeave("Введённый текст исчезнет из формы.", { confirm = false }, editor.inbox::drop)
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
    LaunchedEffect(form.attempts, failure) {
        if (failure == null) focus.requestFocus()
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
                    Button(editor.inbox::capture, Modifier.padding(end = 12.dp), enabled = ready) { Text("В Inbox") }
                } else InboxBar("Новая мысль", enabled, close = true, back = ::close)
            }
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(horizontal = 20.dp)) {
                if (!compact) Text("Inbox  /  " + editor.session.storage?.label.orEmpty(), color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(vertical = 12.dp))
                if (failure != null) {
                    Text("Запись не подтверждена", style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    Text("Проверьте Inbox перед повтором. Если изменить текст, он будет отправлен как новая мысль.")
                    var details by remember { mutableStateOf(false) }
                    if (details) Text(failure, style = MaterialTheme.typography.bodyMedium)
                    TextButton({ details = !details }) { Text(if (details) "Скрыть подробности" else "Подробности") }
                    TextButton(editor.inbox::check, enabled = enabled) { Text("Проверить Inbox") }
                }
                BasicTextField(editor.inbox.input, editor.inbox::type,
                    Modifier.fillMaxWidth().padding(top = if (compact) 0.dp else 12.dp).focusRequester(focus)
                        .semantics { contentDescription = "Мысль" },
                    readOnly = !enabled, minLines = 6,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 18.sp, lineHeight = 28.sp,
                        color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    decorationBox = { field ->
                        Box {
                            if (form.text.isEmpty()) Text("Что хотите запомнить?", fontSize = 18.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            field()
                        }
                    })
            }
            if (!compact) Button(editor.inbox::capture, Modifier.align(Alignment.End).padding(horizontal = 20.dp, vertical = 8.dp),
                enabled = ready) { Text("В Inbox") }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReviewScreen(editor: Editor, id: String) {
    val enabled = !editor.busy
    val board = editor.session.board
    val row = board?.inbox?.find { it.expected.noteId == id }
    val sorting = editor.inbox.sorting
    val review = sorting.review(id)
    fun edit(change: (Review) -> Review) = editor.inbox.edit(id, change)
    var confirm by rememberSaveable { mutableStateOf(false) }
    var choose by remember { mutableStateOf(false) }
    fun close() {
        if (!enabled) return
        if (editor.inbox.filled(id)) confirm = true else editor.inbox.leave(id)
    }
    BackHandler { close() }
    if (confirm) ConfirmLeave("Введённые данные исчезнут. Запись останется в Inbox.", { confirm = false }) {
        confirm = false
        editor.inbox.leave(id)
    }
    val scroll = rememberScrollState()
    val manager = LocalFocusManager.current
    LaunchedEffect(editor.message) {
        if (editor.message.isNotEmpty()) {
            manager.clearFocus()
            scroll.scrollTo(0)
        }
    }
    val task = review.kind == Classification.TASK
    val ready = enabled && sorting.command(id) != null
    val submit: @Composable (Modifier) -> Unit = { modifier ->
        Button({ editor.inbox.file(id) }, modifier, enabled = ready) { Text(if (task) "Сделать задачей" else "Сделать заметкой") }
    }
    BoxWithConstraints(Modifier.fillMaxSize().aboveBar()) {
        val compact = maxHeight < 250.dp && WindowInsets.isImeVisible
        Column(Modifier.fillMaxSize()) {
            if (!compact) InboxBar("Разобрать", enabled, actions = {
                if (row != null) CardMenu("Удалить запись…", enabled, { editor.navigator.reveal(row.expected.address.path) }) {
                    editor.trash.send(TrashIntent.Ask(row.expected))
                }
            }, back = ::close)
            Column(Modifier.weight(1f).verticalScroll(scroll).padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // The keyboard leaves no room for the bar and the button, so they scroll with the form.
                if (compact) TextButton(::close, enabled = enabled) { Text("Назад") }
                if (editor.message.isNotEmpty()) Text(editor.message, color = MaterialTheme.colorScheme.error)
                if (row == null) {
                    if (editor.session.reading != null) ReadingNotice(editor)
                    else if (enabled) TextButton(editor.navigator::again) { Text("Повторить чтение") }
                    return@Column
                }
                Text(row.text)
                TextButton(editor.navigator::openFile, enabled = enabled) { Text("Открыть файл") }
                HorizontalDivider()
                Options(listOf("Задача", "Заметка"), if (task) 0 else 1, enabled) { index ->
                    edit { it.copy(kind = if (index == 0) Classification.TASK else Classification.NOTE) }
                }
                val receivers = remember(board) { board.receivers }
                Box {
                    OutlinedButton({ choose = true }, Modifier.fillMaxWidth(), enabled = enabled && receivers.isNotEmpty()) {
                        Text("Проект   ·   " + (review.project ?: "Выберите проект"), Modifier.weight(1f))
                        Icon(painterResource(R.drawable.expand), null)
                    }
                    DropdownMenu(choose, { choose = false }) {
                        for (project in receivers) DropdownMenuItem({ Text(project) }, {
                            choose = false
                            edit { it.copy(project = project) }
                        })
                    }
                }
                if (receivers.isEmpty()) Text("Сначала создайте проект с описанием.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(review.title, { text -> edit { it.copy(title = text) } }, Modifier.fillMaxWidth(),
                    enabled = enabled, label = { Text("Заголовок") }, singleLine = true)
                if (task) {
                    Text("Приоритет", color = MaterialTheme.colorScheme.primary)
                    Options(listOf("—") + Priority.entries.map { it.token }, (review.priority?.ordinal ?: -1) + 1, enabled) { index ->
                        edit { it.copy(priority = Priority.entries.getOrNull(index - 1)) }
                    }
                }
                if (review.title.isNotBlank() || review.name != null) {
                    val flaw = sorting.flaw(row)
                    // Emptying the field returns to the suggested name.
                    OutlinedTextField(sorting.name(row), { text -> edit { it.copy(name = text.ifEmpty { null }) } },
                        Modifier.fillMaxWidth(), enabled = enabled, label = { Text("Имя файла") }, singleLine = true,
                        isError = flaw != null, supportingText = flaw?.let { { Text(it.text) } })
                }
                if (compact) submit(Modifier)
                Text("Запись уйдёт из Inbox. Её текст сохранится.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!compact) submit(Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
        }
    }
}
