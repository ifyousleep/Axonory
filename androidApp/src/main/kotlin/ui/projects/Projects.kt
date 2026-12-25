package com.ifyou.axonory.ui.projects

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.files.WorkingBrowser
import com.ifyou.axonory.knowledge.*
import com.ifyou.axonory.texts.*
import com.ifyou.axonory.trash.TrashIntent
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.ReadingNotice
import com.ifyou.axonory.ui.ReturnFocus
import com.ifyou.axonory.ui.common.AddButton
import com.ifyou.axonory.ui.common.CardMenu
import com.ifyou.axonory.ui.common.ConfirmLeave
import com.ifyou.axonory.ui.common.Heading
import com.ifyou.axonory.ui.common.Notice
import com.ifyou.axonory.ui.common.Options
import com.ifyou.axonory.ui.common.Symbol
import com.ifyou.axonory.ui.common.aboveBar
import com.ifyou.axonory.ui.common.end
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
private fun accent(priority: Priority?) = when (priority) {
    Priority.HIGH -> MaterialTheme.colorScheme.error
    Priority.MEDIUM -> MaterialTheme.colorScheme.primary
    Priority.LOW, null -> MaterialTheme.colorScheme.onSurfaceVariant
}

/** A sign such as P1 says nothing aloud. */
private val Priority?.spoken get() = when (this) {
    Priority.HIGH -> "высокий приоритет"
    Priority.MEDIUM -> "средний приоритет"
    Priority.LOW -> "низкий приоритет"
    null -> "без приоритета"
}

internal fun LazyListScope.projects(editor: Editor, board: Backlog) {
    val notes = board.projectNotes.groupBy { it.project }
    val (described, legacy) = board.projects.partition { board.hasDescription(it) }
    if (board.projects.isEmpty()) item { Notice("Создайте первый проект, чтобы собрать в нём задачи и заметки.") }
    fun rows(names: List<String>) {
        items(names, key = { it }) { name ->
            val descriptions = notes[name].orEmpty()
            val subtitle = when (descriptions.size) {
                0 -> (if (board.hasDescription(name)) "Проверьте имя проекта" else "Без описания") + " · "
                1 -> ""
                else -> "Несколько описаний · "
            }.let { it + board.extent(name).text.run { if (it.isEmpty()) this else replaceFirstChar(Char::lowercase) } }
            ListItem(onClick = { editor.projects.open(name) }, enabled = !editor.busy,
                leadingContent = { Symbol(if (descriptions.isEmpty()) R.drawable.folder else R.drawable.projects) },
                supportingContent = { Text(subtitle) }, trailingContent = { Symbol(R.drawable.next) }) {
                Text(name, fontWeight = FontWeight.Medium)
            }
            HorizontalDivider()
        }
    }
    rows(described)
    if (legacy.isNotEmpty() || board.loose.isNotEmpty()) item { Heading("Требуют внимания") }
    rows(legacy)
    if (board.loose.isNotEmpty()) item(key = "/loose") {
        ListItem(onClick = { editor.navigator.openLoose() }, enabled = !editor.busy,
            leadingContent = { Symbol(R.drawable.file) }, supportingContent = { Text(notesCount(board.loose.size)) },
            trailingContent = { Symbol(R.drawable.next) }) {
            Text("Без проекта", fontWeight = FontWeight.Medium)
        }
        HorizontalDivider()
    }
}

@Composable
private fun PageTitle(value: String) {
    Text(value, Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 20.dp).semantics { heading() },
        style = MaterialTheme.typography.headlineLarge)
}

@Composable
internal fun ProjectScreen(editor: Editor, lists: SaveableStateHolder) {
    val form = editor.projects.creation
    val task = editor.session.project.task
    val board = editor.session.lists.board
    val project = editor.session.project.name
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
                    if (form == null) Icon(painterResource(R.drawable.back), "Назад") else Icon(painterResource(R.drawable.close), "Закрыть")
                }
                val label = when {
                    form != null -> if (form.task) "Новая задача" else if (form.note) "Новая заметка" else "Новый проект"
                    task != null -> project.orEmpty()
                    else -> "Проекты"
                }
                Text(label, Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.titleMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                val description = project?.let { board?.description(it) }
                if (form == null && task != null) CardMenu("Удалить задачу…", !editor.busy,
                    { editor.navigator.reveal(task.note.path) }, removable = !task.locked) {
                    editor.trash.send(TrashIntent.Ask(task.note.version))
                } else if (form == null && description != null) CardMenu("Удалить проект…", !editor.busy,
                    { editor.navigator.reveal(description.path) }) {
                    editor.trash.send(TrashIntent.Ask(description.version))
                }
            }
            if (editor.message.isNotEmpty() && !compact) Text(editor.message, Modifier.fillMaxWidth()
                .heightIn(max = 112.dp).verticalScroll(rememberScrollState()).padding(16.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
                color = if (form == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
            when {
                form != null -> CreationForm(editor, form, compact, ::close)
                board == null && editor.checker.reading != null -> ReadingNotice(editor.checker)
                project == null -> if (editor.session.project.loose) {
                    if (board == null) Button({ editor.navigator.openLoose() }, Modifier.padding(20.dp), enabled = !editor.busy) {
                        Text("Повторить чтение")
                    } else lists.SaveableStateProvider("loose") { LoosePage(editor, board) }
                }
                board == null || board.project != project ->
                    Button({ editor.projects.open(project) }, Modifier.padding(20.dp), enabled = !editor.busy) {
                        Text("Повторить чтение")
                    }
                task != null -> lists.SaveableStateProvider("task/" + task.note.version.noteId) {
                    TaskCard(editor.projects, task, board)
                }
                project in editor.session.project.atNotes -> lists.SaveableStateProvider("notes/$project") { NotesPage(editor, board, project) }
                else -> lists.SaveableStateProvider("project/$project") { BacklogPage(editor.projects, board, project) }
            }
        }
    }
}

/** The name of the project and the choice between its two lists. The choice stays in sight. */
@OptIn(ExperimentalMaterial3Api::class)
private fun LazyListScope.projectHead(projects: ProjectController, board: Backlog, project: String, notes: Boolean) {
    item(key = "/title") { PageTitle(project) }
    stickyHeader(key = "/tabs") {
        SecondaryTabRow(if (notes) 1 else 0, containerColor = MaterialTheme.colorScheme.surface) {
            Tab(!notes, { projects.prefer(project, notes = false) }, text = { Text("Бэклог · ${board.openTasks.size}") })
            Tab(notes, { projects.prefer(project, notes = true) }, text = { Text("Заметки · ${board.filedCount}") })
        }
    }
    if (board.destination == null) item(key = "/hint") {
        Column(Modifier.padding(top = 8.dp)) {
            Notice(board.destinationHint.orEmpty())
            if (!board.hasDescription(project)) TextButton({ projects.beginCreation(NewCard(title = project)) },
                Modifier.padding(horizontal = 8.dp), enabled = !projects.busy) { Text("Создать описание") }
        }
    }
}

@Composable
private fun NoteLine(
    editor: Editor, row: NoteRow, focus: FocusRequester, icon: Int = R.drawable.file, action: (@Composable () -> Unit)? = null
) {
    ListItem(onClick = { editor.notes.open(row.note.path) }, enabled = !editor.busy,
        modifier = if (row.note.version.noteId == editor.session.origin) Modifier.focusRequester(focus) else Modifier, leadingContent = { Symbol(icon) },
        supportingContent = row.detail?.let { { Text(it) } }, trailingContent = action ?: { Symbol(R.drawable.next) }) {
        Text(row.title, fontWeight = FontWeight.Medium, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
    HorizontalDivider()
}

@Composable
private fun NotesPage(editor: Editor, board: Backlog, project: String) {
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    val tag = chosen.takeIf { it in board.tags }
    val groups = remember(board, tag) { board.filed(tag).map { it.folder to noteRows(it.notes) } }
    val about = remember(board) { noteRows(board.projectNotes.filter { it.project == project }) }
    val described = tag == null && about.isNotEmpty()
    val headed = groups.size > 1 || described
    val list = rememberLazyListState()
    val focus = remember { FocusRequester() }
    ReturnFocus(editor, list, focus, { it }) { id ->
        // Everything that the list below shows, with a gap for each item that is not a note.
        val order = buildList<String?> {
            repeat(2 + listOf(board.destination == null, board.tags.isNotEmpty(), described).count { it }) { add(null) }
            if (described) about.forEach { add(it.note.version.noteId) }
            for ((_, rows) in groups) {
                if (headed) add(null)
                rows.forEach { add(it.note.version.noteId) }
            }
        }
        order.indexOf(id).takeIf { it >= 0 }
    }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(bottom = 104.dp)) {
            projectHead(editor.projects, board, project, notes = true)
            if (board.tags.isNotEmpty()) item(key = "/tags") {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 4.dp).selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(tag == null, { chosen = null }, { Text("Все") })
                    board.tags.forEach { name -> FilterChip(tag == name, { chosen = if (tag == name) null else name }, { Text("#$name") }) }
                }
            }
            if (described) {
                item(key = "/about") { Heading("Описание") }
                items(about, key = { it.note.version.noteId }) { row ->
                    NoteLine(editor, NoteRow(row.note, row.title, row.note.path), focus, R.drawable.projects)
                }
            }
            // The headings tell folders apart. A single one needs none, unless the description is above.
            for ((folder, rows) in groups) {
                // A folder may be called like one of the fixed keys above.
                if (headed) item(key = "/folder/$folder") {
                    Heading((if (groups.size > 1) folderTitle(folder) else "Заметки") + " · " + rows.size)
                }
                items(rows, key = { it.note.version.noteId }) { NoteLine(editor, it, focus) }
            }
            if (groups.isEmpty()) item(key = "/empty") {
                Notice("Здесь пока нет заметок." + if (board.destination != null) " Создайте первую кнопкой «Заметка»." else "")
            }
            end()
        }
        val destination = board.destination
        if (destination != null && !editor.busy) AddButton("Заметка") {
            editor.projects.beginCreation(NewCard(ProjectChoice(project, destination), note = true))
        }
    }
}

@Composable
private fun LoosePage(editor: Editor, board: Backlog) {
    val rows = remember(board) { looseRows(board.loose) }
    val list = rememberLazyListState()
    val focus = remember { FocusRequester() }
    ReturnFocus(editor, list, focus, { it }) { id -> rows.indexOfFirst { it.note.version.noteId == id }.takeIf { it >= 0 }?.plus(1) }
    LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            PageTitle("Без проекта")
            Notice(if (rows.isEmpty()) "Все заметки разложены по проектам."
                else "Эти заметки не привязаны к проекту. Файлы остаются на месте.")
        }
        items(rows, key = { it.note.version.noteId }) { row ->
            NoteLine(editor, row, focus) {
                if (row.note.assignable) IconButton({ editor.projects.askProject(row.note.version) }, enabled = !editor.busy) {
                    Icon(painterResource(R.drawable.projects), "Назначить проект для «${row.title}»")
                }
            }
        }
        end()
    }
}

/** Asked over the open note or over the list without projects. */
@Composable
internal fun ProjectQuestion(projects: ProjectController, form: ProjectController.Asking) {
    Picker("Проект для «${form.note.displayTitle}»", form.choices, form.choices.find { it.name == form.note.project }, { it.name },
        { projects.asking = null }, form.note.assignHint, projects::assignToNew, projects::assign)
}

@Composable
private fun BacklogPage(projects: ProjectController, board: Backlog, project: String) {
    val duplicate = remember(board) {
        (board.openTasks + board.doneTasks).mapNotNull { board.note(it.change.expected.noteId)?.displayTitle }
            .groupingBy { it }.eachCount().filterValues { it > 1 }.keys
    }
    Box(Modifier.fillMaxSize()) {
        // In large letters the priority goes under the title.
        val large = LocalDensity.current.fontScale > 1.3f
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = if (board.destination == null) 24.dp else 104.dp)) {
            projectHead(projects, board, project, notes = false)
            fun group(title: String, rows: List<TaskRow>) {
                item { Heading("$title · " + rows.size) }
                items(rows, key = { it.change.expected.noteId }) { row ->
                    val id = row.change.expected.noteId
                    val note = requireNotNull(board.note(id))
                    val status = requireNotNull(note.status)
                    val priority = @Composable {
                        Text(note.priority?.token ?: "—", Modifier.semantics { contentDescription = note.priority.spoken },
                            color = accent(note.priority), style = MaterialTheme.typography.labelLarge)
                    }
                    Row(Modifier.fillMaxWidth().clickable(enabled = !projects.busy, onClickLabel = "Открыть задачу", role = Role.Button) {
                        projects.open(project, id)
                    }.heightIn(min = 64.dp).padding(horizontal = 20.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(painterResource(status.icon), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Column(Modifier.weight(1f)) {
                            Text(note.displayTitle, fontWeight = FontWeight.Medium)
                            Text(status.caption + if (note.displayTitle in duplicate) " · " + note.path else "",
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (large) priority()
                        }
                        if (!large) priority()
                    }
                    HorizontalDivider()
                }
            }
            group("Открытые", board.openTasks)
            group("Готово", board.doneTasks)
            if (board.openTasks.isEmpty() && board.doneTasks.isEmpty()) item { Notice("Здесь пока нет задач.") }
            end()
        }
        val destination = board.destination
        if (destination != null && !projects.busy) AddButton("Задача") {
            projects.beginCreation(NewCard(ProjectChoice(project, destination)))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> Picker(
    title: String, options: List<T>, selected: T?, label: (T) -> String, dismiss: () -> Unit,
    hint: String? = null, create: (() -> Unit)? = null, choose: (T) -> Unit
) {
    ModalBottomSheet(onDismissRequest = dismiss, containerColor = MaterialTheme.colorScheme.surface,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))) {
        LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
            item { Heading(title) }
            if (options.isEmpty() && create == null) item { Notice("Сначала создайте проект с единственным описанием.") }
            items(options) { option ->
                ListItem(onClick = {
                    // The choice still needs the question that it answers.
                    if (option != selected) choose(option)
                    dismiss()
                }, modifier = Modifier.semantics { this.selected = option == selected },
                    trailingContent = { if (option == selected) Symbol(R.drawable.check) }) { Text(label(option)) }
            }
            if (create != null) item {
                ListItem(onClick = {
                    create()
                    dismiss()
                }, leadingContent = { Symbol(R.drawable.plus) }) { Text("Новый проект…") }
            }
            if (hint != null) item { Notice(hint) }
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
private fun TaskCard(projects: ProjectController, details: TaskDetails, board: Backlog) {
    val note = details.note
    val status = requireNotNull(note.status)
    val version = note.version
    val project = requireNotNull(note.project)
    val enabled = !projects.busy && !details.locked
    val color = MaterialTheme.colorScheme.primary
    var field by remember(version) { mutableStateOf<Field?>(null) }
    val choices = remember(board) { board.choices() }
    fun apply(change: WorkflowCommand, name: String = project) = projects.open(name, version.noteId, change)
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
            TextButton(projects::openTaskFile, Modifier.padding(horizontal = 8.dp), enabled = !projects.busy) {
                Text("Открыть в редакторе")
            }
            Notice(note.path)
        }
        val done = status == TaskStatus.DONE
        Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().aboveBar().padding(horizontal = 20.dp, vertical = 10.dp), Alignment.Center) {
                Button({ apply(ChangeStatus(version, if (done) TaskStatus.OPEN else TaskStatus.DONE)) }, Modifier.widthIn(max = 420.dp).fillMaxWidth(),
                    enabled = enabled) { Text(if (done) "Вернуть в открытые" else "Закрыть задачу") }
            }
        }
    }
}

@Composable
private fun CreationForm(editor: Editor, form: NewCard, compact: Boolean, close: () -> Unit) {
    val vault = (editor.session.storage as WorkingBrowser).identity
    val created = form.created(editor.session.lists.board)
    val pathError = if (created != null) null else form.pathError(vault, editor.session.lists.board)
    val titleError = if (created != null) null else form.titleError(editor.session.lists.board)
    val command = if (created == null && pathError == null && titleError == null) form.command(vault) else null
    val enabled = !editor.busy && created == null
    val choices = remember(editor.session.lists.board) { editor.session.lists.board?.choices().orEmpty() }
    var choose by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    if (choose) Picker("Проект", choices, form.project, { it.name }, { choose = false }) {
        editor.projects.creation = form.copy(project = it)
    }
    val submit: @Composable (Modifier) -> Unit = { modifier ->
        val project = created?.project
        if (created != null && project != null) Button({
            editor.projects.open(project, created.version.noteId.takeIf { form.task },
                noteId = created.version.noteId.takeIf { form.note }, assign = form.assign)
        }, modifier, enabled = !editor.busy) {
            Text(if (form.task) "Открыть задачу" else if (form.note) "Открыть заметку" else if (form.assign != null) "Добавить заметку в проект" else "Открыть проект")
        } else Button({
            focus.clearFocus()
            if (command != null) editor.projects.open(form.project?.name ?: form.title.trim(), command = command)
        }, modifier, enabled = enabled && command != null) {
            Text(if (form.task) "Создать задачу" else if (form.note) "Создать заметку" else "Создать проект")
        }
    }
    val scroll = rememberScrollState()
    LaunchedEffect(editor.message) {
        if (editor.message.isNotEmpty()) {
            focus.clearFocus()
            scroll.scrollTo(0)
        }
    }
    Column(Modifier.fillMaxSize().aboveBar()) {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (compact) {
                TextButton(close) { Text("Назад") }
                if (editor.message.isNotEmpty()) Text(editor.message, color = MaterialTheme.colorScheme.error)
            }
            if (form.project != null) OutlinedButton({ choose = true }, Modifier.fillMaxWidth(), enabled && choices.isNotEmpty()) {
                Text("Проект   ·   " + form.project.name, Modifier.weight(1f))
                Symbol(R.drawable.expand)
            }
            OutlinedTextField(form.title, { text -> editor.projects.edit(form) { it.copy(title = text) } }, Modifier.fillMaxWidth(),
                enabled = enabled, singleLine = true, label = { Text(if (form.project != null) "Заголовок" else "Название") },
                isError = titleError != null, supportingText = titleError?.let { { Text(it) } })
            if (form.task) {
                Text("Приоритет", color = MaterialTheme.colorScheme.primary)
                Options(Priority.entries.map { it.token }, form.priority?.ordinal ?: -1, enabled) {
                    editor.projects.creation = form.copy(priority = Priority.entries[it])
                }
            }
            OutlinedTextField(form.path, { text -> editor.projects.edit(form) { it.copy(customPath = text) } }, Modifier.fillMaxWidth(),
                enabled = enabled, singleLine = true, label = { Text("Путь от корня") },
                isError = pathError != null, supportingText = pathError?.let { { Text(it) } })
            if (compact) submit(Modifier)
            Notice(if (form.task) "Задача появится в группе «Открытые»."
                else if (form.note) "Заметка откроется в редакторе. Папка должна существовать."
                else if (form.assign != null) "Этот файл станет описанием проекта. Выбранная заметка сразу попадёт в него, её файл останется на месте."
                else "Этот файл станет описанием проекта. Выберите существующую папку или оставьте файл в корне.")
        }
        if (!compact) submit(Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
    }
}
