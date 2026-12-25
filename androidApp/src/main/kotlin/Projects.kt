package com.ifyou.axonory

import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.files.WorkingBrowser
import com.ifyou.axonory.knowledge.*
import com.ifyou.axonory.texts.destinationHint
import com.ifyou.axonory.texts.displayTitle
import com.ifyou.axonory.views.Backlog
import com.ifyou.axonory.views.TaskRow
import com.ifyou.axonory.workflow.*

private val TaskStatus.caption get() = when (this) {
    TaskStatus.OPEN -> "Открыта"
    TaskStatus.ACTIVE -> "В работе"
    TaskStatus.BLOCKED -> "Заблокирована"
    TaskStatus.DONE -> "Готово"
}

private val TaskStatus.icon get() = when (this) {
    TaskStatus.OPEN -> R.drawable.circle
    TaskStatus.ACTIVE -> R.drawable.active
    TaskStatus.BLOCKED -> R.drawable.blocked
    TaskStatus.DONE -> R.drawable.check
}

private val Priority.caption get() = token + when (this) {
    Priority.HIGH -> " · Высокий"
    Priority.MEDIUM -> " · Средний"
    Priority.LOW -> " · Низкий"
}

@Composable
private fun accent(priority: Priority?) = when {
    priority != Priority.HIGH -> MaterialTheme.colorScheme.primary
    androidx.compose.foundation.isSystemInDarkTheme() -> Color(0xFFFFB794)
    else -> Color(0xFF99401E)
}

@Composable
internal fun BoxScope.AddButton(label: String, action: () -> Unit) {
    ExtendedFloatingActionButton(onClick = action,
        modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp).semantics { contentDescription = label },
        containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary,
        icon = { Symbol(R.drawable.plus) }, text = { Text(label) })
}

internal fun LazyListScope.projects(editor: Editor, board: Backlog) {
    val notes = board.projectNotes.groupBy { it.project }
    val (described, legacy) = board.projects.partition { board.hasDescription(it) }
    if (board.projects.isEmpty()) item { Notice("Создайте первый проект, чтобы собрать в нём задачи.") }
    fun rows(names: List<String>) {
        items(names, key = { it }) { name ->
            val descriptions = notes[name].orEmpty()
            val subtitle = when (descriptions.size) {
                0 -> if (board.hasDescription(name)) "Проверьте имя проекта" else "Можно открыть бэклог"
                1 -> descriptions.single().path
                else -> "Несколько описаний"
            }
            ListItem(onClick = { editor.projects.open(name) }, enabled = !editor.busy,
                leadingContent = { Symbol(if (descriptions.isEmpty()) R.drawable.folder else R.drawable.projects) },
                supportingContent = { Text(subtitle) }, trailingContent = { Symbol(R.drawable.next) }) {
                Text(name, fontWeight = FontWeight.Medium)
            }
            HorizontalDivider()
        }
    }
    rows(described)
    if (legacy.isNotEmpty()) item { Heading("Без описания") }
    rows(legacy)
}

@Composable
private fun PageTitle(value: String) {
    Text(value, Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 20.dp).semantics { heading() },
        style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Medium)
}

@Composable
internal fun ProjectScreen(editor: Editor, lists: SaveableStateHolder) {
    val form = editor.projects.creation
    val task = editor.session.task
    val board = editor.session.board
    val project = editor.session.projectName
    var confirm by rememberSaveable { mutableStateOf(false) }
    fun close() {
        if (editor.busy) return
        if (form != null && (form.title.isNotEmpty() || form.customPath != null)) confirm = true
        else editor.navigator.projectBack()
    }
    BackHandler { close() }
    if (confirm) ConfirmLeave("Данные формы будут потеряны.", { confirm = false }) {
        confirm = false
        editor.navigator.projectBack()
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = form != null && maxHeight < 250.dp
        Column(Modifier.fillMaxSize()) {
            if (!compact) Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp).heightIn(min = 56.dp),
                verticalAlignment = Alignment.CenterVertically) {
                IconButton(::close, enabled = !editor.busy) {
                    Icon(painterResource(if (form == null) R.drawable.back else R.drawable.close), "Назад")
                }
                val label = when {
                    form != null -> if (form.task) "Новая задача" else "Новый проект"
                    task != null -> project.orEmpty()
                    else -> "Проекты"
                }
                Text(label, Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.titleMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                val description = project?.let { board?.description(it) }
                if (form == null && task != null) DeleteMenu("Удалить задачу…", !editor.busy && !task.locked) {
                    editor.trash.ask(task.note.version)
                } else if (form == null && description != null) DeleteMenu("Удалить проект…", !editor.busy) {
                    editor.trash.ask(description.version)
                }
            }
            if (editor.message.isNotEmpty() && !compact) Text(editor.message, Modifier.fillMaxWidth()
                .heightIn(max = 112.dp).verticalScroll(rememberScrollState()).padding(16.dp)
                .semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
            when {
                form != null -> CreationForm(editor, form, compact, ::close)
                project == null -> Unit
                board == null || board.project != project ->
                    Button({ editor.projects.open(project) }, Modifier.padding(20.dp), enabled = !editor.busy) {
                        Text("Повторить чтение")
                    }
                task != null -> lists.SaveableStateProvider("task/" + task.note.version.noteId) {
                    TaskCard(editor, task, board)
                }
                else -> lists.SaveableStateProvider("project/$project") { BacklogPage(editor, board, project) }
            }
        }
    }
}

@Composable
private fun BacklogPage(editor: Editor, board: Backlog, project: String) {
    val duplicate = remember(board) {
        (board.openTasks + board.doneTasks).mapNotNull { board.note(it.change.expected.noteId)?.displayTitle }
            .groupingBy { it }.eachCount().filterValues { it > 1 }.keys
    }
    Box(Modifier.fillMaxSize()) {
        val bottom = if (board.destination == null) 0.dp else 80.dp
        LazyColumn(Modifier.fillMaxSize().padding(bottom = bottom)) {
            item {
                PageTitle(project)
                if (board.destination == null) {
                    Notice(board.destinationHint.orEmpty())
                    if (!board.hasDescription(project)) {
                        TextButton({ editor.projects.beginCreation(NewCard(title = project)) },
                            Modifier.padding(horizontal = 12.dp), enabled = !editor.busy) { Text("Создать описание") }
                    }
                }
            }
            fun group(title: String, rows: List<TaskRow>) {
                item { Heading("$title · " + rows.size) }
                items(rows, key = { it.change.expected.noteId }) { row ->
                    val id = row.change.expected.noteId
                    val note = requireNotNull(board.note(id))
                    val status = requireNotNull(note.status)
                    Row(Modifier.fillMaxWidth().clickable(enabled = !editor.busy, role = Role.Button) {
                        editor.projects.open(project, id)
                    }.heightIn(min = 64.dp).padding(horizontal = 20.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(painterResource(status.icon), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Column(Modifier.weight(1f)) {
                            Text(note.displayTitle, fontWeight = FontWeight.Medium)
                            Text(status.caption + if (note.displayTitle in duplicate) " · " + note.path else "",
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(note.priority?.token ?: "—", color = accent(note.priority),
                            style = MaterialTheme.typography.labelLarge)
                    }
                    HorizontalDivider()
                }
            }
            group("Открытые", board.openTasks)
            group("Готово", board.doneTasks)
            if (board.openTasks.isEmpty() && board.doneTasks.isEmpty()) item { Notice("Здесь пока нет задач.") }
        }
        val destination = board.destination
        if (destination != null && !editor.busy) AddButton("Задача") {
            editor.projects.beginCreation(NewCard(ProjectChoice(project, destination)))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> Picker(
    title: String, options: List<T>, selected: T?, label: (T) -> String, dismiss: () -> Unit, choose: (T) -> Unit
) {
    ModalBottomSheet(onDismissRequest = dismiss, containerColor = MaterialTheme.colorScheme.surface,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))) {
        LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
            item { Heading(title) }
            if (options.isEmpty()) item { Notice("Сначала создайте проект с единственным описанием.") }
            items(options) { option ->
                ListItem(onClick = {
                    dismiss()
                    if (option != selected) choose(option)
                }, modifier = Modifier.semantics { this.selected = option == selected },
                    trailingContent = { if (option == selected) Symbol(R.drawable.check) }) { Text(label(option)) }
            }
        }
    }
}

@Composable
private fun PropertyRow(icon: Int, label: String, value: String, enabled: Boolean, color: Color, click: () -> Unit) {
    ListItem(onClick = click, enabled = enabled, leadingContent = { Symbol(icon) },
        trailingContent = { Symbol(R.drawable.next) }) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, fontWeight = FontWeight.Medium, modifier = Modifier.padding(end = 12.dp))
            Text(value, color = color, style = MaterialTheme.typography.labelLarge)
        }
    }
    HorizontalDivider()
}

private enum class Field { STATUS, PRIORITY, PROJECT }

@Composable
private fun TaskCard(editor: Editor, details: TaskDetails, board: Backlog) {
    val note = details.note
    val status = requireNotNull(note.status)
    val version = note.version
    val project = requireNotNull(note.project)
    val enabled = !editor.busy && !details.locked
    val color = MaterialTheme.colorScheme.primary
    var field by remember(version) { mutableStateOf<Field?>(null) }
    val choices = remember(board) { board.choices() }
    fun apply(change: WorkflowCommand, name: String = project) = editor.projects.open(name, version.noteId, change)
    val dismiss = { field = null }
    when (field) {
        Field.STATUS -> Picker("Статус", TaskStatus.entries, status, { it.caption }, dismiss) {
            apply(ChangeStatus(version, it))
        }
        Field.PRIORITY -> Picker("Приоритет", Priority.entries, note.priority, { it.caption }, dismiss) {
            apply(ChangePriority(version, it))
        }
        Field.PROJECT -> Picker("Проект", choices, choices.find { it.name == project }, { it.name }, dismiss) {
            apply(AssignProject(version, it.description), it.name)
        }
        null -> Unit
    }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            PageTitle(note.displayTitle)
            if (details.locked) Notice("Есть черновик. Сохраните изменения в редакторе перед сменой свойств.")
            PropertyRow(status.icon, "Статус", status.caption, enabled, color) { field = Field.STATUS }
            PropertyRow(R.drawable.flag, "Приоритет", note.priority?.caption ?: "Не задан", enabled,
                accent(note.priority)) { field = Field.PRIORITY }
            PropertyRow(R.drawable.projects, "Проект", project, enabled, color) { field = Field.PROJECT }
            Heading("Текст карточки")
            if (details.body.isNotEmpty()) Text(details.body, Modifier.padding(horizontal = 20.dp),
                maxLines = 12, overflow = TextOverflow.Ellipsis)
            TextButton(editor.projects::openTaskFile, Modifier.padding(horizontal = 12.dp), enabled = !editor.busy) {
                Text("Открыть в редакторе")
            }
            Notice(note.path)
        }
        val done = status == TaskStatus.DONE
        Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(horizontal = 20.dp, vertical = 10.dp)) {
                Button({ apply(ChangeStatus(version, if (done) TaskStatus.OPEN else TaskStatus.DONE)) },
                    enabled = enabled) { Text(if (done) "Вернуть в открытые" else "Закрыть задачу") }
            }
        }
    }
}

@Composable
private fun CreationForm(editor: Editor, form: NewCard, compact: Boolean, close: () -> Unit) {
    val vault = (editor.session.storage as WorkingBrowser).identity
    val created = form.created(editor.session.board)
    val pathError = if (created != null) null else form.pathError(vault, editor.session.board)
    val titleError = if (created != null) null else form.titleError(editor.session.board)
    val command = if (created == null && pathError == null && titleError == null) form.command(vault) else null
    val enabled = !editor.busy && created == null
    val choices = remember(editor.session.board) { editor.session.board?.choices().orEmpty() }
    var choose by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    if (choose) Picker("Проект", choices, form.project, { it.name }, { choose = false }) {
        editor.projects.creation = form.copy(project = it)
    }
    val submit: @Composable (Modifier) -> Unit = { modifier ->
        val project = created?.project
        if (created != null && project != null) Button({
            editor.projects.open(project, created.version.noteId.takeIf { form.task })
        }, modifier, enabled = !editor.busy) {
            Text(if (form.task) "Открыть задачу" else "Открыть проект")
        } else Button({
            focus.clearFocus()
            if (command != null) editor.projects.open(form.project?.name ?: form.title.trim(), command = command)
        }, modifier, enabled = enabled && command != null) {
            Text(if (form.task) "Создать задачу" else "Создать проект")
        }
    }
    val scroll = rememberScrollState()
    LaunchedEffect(editor.message) {
        if (editor.message.isNotEmpty()) {
            focus.clearFocus()
            scroll.scrollTo(0)
        }
    }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (compact) {
                TextButton(close) { Text("Назад") }
                if (editor.message.isNotEmpty()) Text(editor.message, color = MaterialTheme.colorScheme.error)
            }
            if (form.task) OutlinedButton({ choose = true }, Modifier.fillMaxWidth(), enabled && choices.isNotEmpty()) {
                Text("Проект   ·   " + form.project!!.name, Modifier.weight(1f))
                Symbol(R.drawable.expand)
            }
            OutlinedTextField(form.title, { editor.projects.creation = form.copy(title = it) }, Modifier.fillMaxWidth(),
                enabled = enabled, singleLine = true, label = { Text(if (form.task) "Заголовок" else "Название") },
                isError = titleError != null, supportingText = titleError?.let { { Text(it) } })
            if (form.task) {
                Text("Приоритет", color = MaterialTheme.colorScheme.primary)
                Options(Priority.entries.map { it.token }, form.priority?.ordinal ?: -1, enabled) {
                    editor.projects.creation = form.copy(priority = Priority.entries[it])
                }
            }
            OutlinedTextField(form.path, { editor.projects.creation = form.copy(customPath = it) }, Modifier.fillMaxWidth(),
                enabled = enabled, singleLine = true, label = { Text("Путь от корня") },
                isError = pathError != null, supportingText = pathError?.let { { Text(it) } })
            if (compact) submit(Modifier)
            Notice(if (form.task) "Задача появится в группе «Открытые»."
                else "Этот файл станет описанием проекта. Выберите существующую папку или оставьте файл в корне.")
        }
        if (!compact) submit(Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
    }
}
