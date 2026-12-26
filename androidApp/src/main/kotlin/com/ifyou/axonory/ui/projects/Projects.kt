package com.ifyou.axonory.ui.projects

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.cards.Asking
import com.ifyou.axonory.forms.FormKind
import com.ifyou.axonory.knowledge.*
import com.ifyou.axonory.texts.*
import com.ifyou.axonory.trash.TrashIntent
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.ReadingNotice
import com.ifyou.axonory.ui.ReturnFocus
import com.ifyou.axonory.ui.common.AppIcon
import com.ifyou.axonory.ui.common.CardMenu
import com.ifyou.axonory.ui.common.CreateFab
import com.ifyou.axonory.ui.common.EmptyState
import com.ifyou.axonory.ui.common.ErrorBanner
import com.ifyou.axonory.ui.common.Heading
import com.ifyou.axonory.ui.common.Notice
import com.ifyou.axonory.ui.common.PriorityBadge
import com.ifyou.axonory.ui.common.aboveBar
import com.ifyou.axonory.ui.common.end
import com.ifyou.axonory.ui.common.inset
import com.ifyou.axonory.views.Backlog
import com.ifyou.axonory.views.TaskRow
import com.ifyou.axonory.window.Route

private val TaskStatus.captionRes get() = when (this) {
    TaskStatus.OPEN -> R.string.status_open
    TaskStatus.ACTIVE -> R.string.status_active
    TaskStatus.BLOCKED -> R.string.status_blocked
    TaskStatus.DONE -> R.string.status_done
}

private val TaskStatus.icon get() = when (this) {
    TaskStatus.OPEN -> R.drawable.circle
    TaskStatus.ACTIVE -> R.drawable.active
    TaskStatus.BLOCKED -> R.drawable.blocked
    TaskStatus.DONE -> R.drawable.check
}

private val Priority.captionRes get() = when (this) {
    Priority.HIGH -> R.string.priority_high
    Priority.MEDIUM -> R.string.priority_medium
    Priority.LOW -> R.string.priority_low
}

/** A sign such as P1 says nothing aloud. */
private val Priority?.spokenRes get() = when (this) {
    Priority.HIGH -> R.string.priority_high_spoken
    Priority.MEDIUM -> R.string.priority_medium_spoken
    Priority.LOW -> R.string.priority_low_spoken
    null -> R.string.priority_none_spoken
}

internal fun LazyListScope.projects(editor: Editor, board: Backlog) {
    val notes = board.projectNotes.groupBy { it.project }
    val (described, legacy) = board.projects.partition { board.hasDescription(it) }
    if (board.projects.isEmpty()) item { EmptyState(R.drawable.projects, stringResource(R.string.projects_empty)) }
    fun rows(names: List<String>) {
        items(names, key = { it }) { name ->
            val descriptions = notes[name].orEmpty()
            val prefix = when (descriptions.size) {
                0 -> stringResource(if (board.hasDescription(name)) R.string.projects_check_name else R.string.projects_no_description) + " · "
                1 -> ""
                else -> stringResource(R.string.projects_multiple_descriptions)
            }
            val extent = board.extent(name).text
            val subtitle = prefix + if (prefix.isEmpty()) extent else extent.replaceFirstChar(Char::lowercase)
            Surface(
                onClick = { editor.navigator.openProject(name) },
                enabled = !editor.busy,
                modifier = inset.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                Row(
                    Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Surface(
                        modifier = Modifier.size(40.dp),
                        shape = RoundedCornerShape(12.dp),
                        color = if (descriptions.isEmpty()) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.primaryContainer,
                        contentColor = if (descriptions.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onPrimaryContainer,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            AppIcon(if (descriptions.isEmpty()) R.drawable.folder else R.drawable.projects)
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(name, style = MaterialTheme.typography.titleMedium)
                        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    AppIcon(R.drawable.next, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    rows(described)
    if (legacy.isNotEmpty() || board.loose.isNotEmpty()) item { Heading(stringResource(R.string.projects_attention_heading)) }
    rows(legacy)
    if (board.loose.isNotEmpty()) item(key = "/loose") {
        Surface(
            onClick = { editor.navigator.openLoose() },
            enabled = !editor.busy,
            modifier = inset.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Row(
                Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    modifier = Modifier.size(40.dp),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ) {
                    Box(contentAlignment = Alignment.Center) { AppIcon(R.drawable.file) }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(R.string.projects_loose_title), style = MaterialTheme.typography.titleMedium)
                    Text(notesCount(board.loose.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                AppIcon(R.drawable.next, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun PageTitle(value: String) {
    Text(
        value,
        Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp).semantics { heading() },
        style = MaterialTheme.typography.headlineLarge,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProjectScreen(editor: Editor, lists: SaveableStateHolder) {
    val place = editor.session.place ?: return
    val board = editor.session.board
    val project = place.project
    val task = editor.session.task
    val navigator = editor.navigator
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                Text(
                    if (task != null) project.orEmpty() else stringResource(R.string.area_projects),
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            navigationIcon = {
                IconButton(navigator::back, enabled = !editor.busy) {
                    Icon(painterResource(R.drawable.back), stringResource(R.string.action_back))
                }
            },
            actions = {
                val description = project?.let { board?.description(it) }
                if (task != null) CardMenu(
                    stringResource(R.string.projects_delete_task),
                    !editor.busy,
                    { navigator.reveal(task.path) },
                    removable = editor.session.details?.obstacle == null,
                ) { editor.trash.send(TrashIntent.Ask(task.version)) }
                else if (description != null) CardMenu(
                    stringResource(R.string.projects_delete_project),
                    !editor.busy,
                    { navigator.reveal(description.path) },
                ) { editor.trash.send(TrashIntent.Ask(description.version)) }
            },
            windowInsets = WindowInsets(0),
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
        )
        if (editor.message.isNotEmpty()) Box(
            Modifier.fillMaxWidth().heightIn(max = 112.dp).verticalScroll(rememberScrollState()),
        ) { ErrorBanner(editor.message, inset.padding(vertical = 6.dp)) }
        when {
            board == null && editor.session.reading != null -> ReadingNotice(editor)
            board == null || project != null && board.project != project ->
                Button(navigator::again, Modifier.padding(20.dp), enabled = !editor.busy) { Text(stringResource(R.string.action_retry_read)) }
            project == null -> lists.SaveableStateProvider("loose") { LoosePage(editor, board) }
            task != null -> lists.SaveableStateProvider("task/" + task.version.noteId) { TaskCard(editor, task, board) }
            place.route is Route.Notes -> lists.SaveableStateProvider("notes/$project") { NotesPage(editor, board, project) }
            else -> lists.SaveableStateProvider("project/$project") { BacklogPage(editor, board, project) }
        }
    }
}

/** The name of the project and the choice between its two lists. The choice stays in sight. */
@OptIn(ExperimentalMaterial3Api::class)
private fun LazyListScope.projectHead(editor: Editor, board: Backlog, project: String, notes: Boolean) {
    item(key = "/title") { PageTitle(project) }
    stickyHeader(key = "/tabs") {
        SecondaryTabRow(if (notes) 1 else 0, containerColor = MaterialTheme.colorScheme.surface) {
            Tab(!notes, { editor.navigator.prefer(project, notes = false) }, text = { Text(stringResource(R.string.projects_tab_backlog, board.openTasks.size)) })
            Tab(notes, { editor.navigator.prefer(project, notes = true) }, text = { Text(stringResource(R.string.projects_tab_notes, board.filedCount)) })
        }
    }
    if (board.destination == null) item(key = "/hint") {
        Column(inset.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Notice(board.destinationHint.orEmpty())
            if (!board.hasDescription(project)) TextButton(
                { editor.forms.propose(FormKind.Project, title = project) },
                enabled = !editor.busy,
            ) { Text(stringResource(R.string.projects_create_description)) }
        }
    }
}

@Composable
private fun NoteLine(
    editor: Editor, row: NoteRow, focus: FocusRequester, icon: Int = R.drawable.file, action: (@Composable () -> Unit)? = null
) {
    Surface(
        onClick = { editor.navigator.open(row.note.path) },
        enabled = !editor.busy,
        modifier = inset.fillMaxWidth().let {
            if (row.note.version.noteId == editor.session.origin) it.focusRequester(focus) else it
        },
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AppIcon(icon, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(row.title, style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                row.detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            if (action != null) action() else AppIcon(R.drawable.next, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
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
        LazyColumn(
            Modifier.fillMaxSize(),
            list,
            contentPadding = PaddingValues(bottom = 104.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            projectHead(editor, board, project, notes = true)
            if (board.tags.isNotEmpty()) item(key = "/tags") {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp).selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(tag == null, { chosen = null }, { Text(stringResource(R.string.projects_tag_all)) })
                    board.tags.forEach { name -> FilterChip(tag == name, { chosen = if (tag == name) null else name }, { Text("#$name") }) }
                }
            }
            if (described) {
                item(key = "/about") { Heading(stringResource(R.string.projects_description_heading)) }
                items(about, key = { it.note.version.noteId }) { row ->
                    NoteLine(editor, NoteRow(row.note, row.title, row.note.path), focus, R.drawable.projects)
                }
            }
            for ((folder, rows) in groups) {
                if (headed) item(key = "/folder/$folder") {
                    Heading((if (groups.size > 1) folderTitle(folder) else stringResource(R.string.projects_notes_heading)) + " · " + rows.size)
                }
                items(rows, key = { it.note.version.noteId }) { NoteLine(editor, it, focus) }
            }
            if (groups.isEmpty()) item(key = "/empty") {
                EmptyState(
                    R.drawable.file,
                    stringResource(R.string.projects_no_notes),
                    subtitle = if (board.destination != null) stringResource(R.string.projects_no_notes_add).trim() else null,
                )
            }
            end()
        }
        if (board.destination != null && !editor.busy) CreateFab(stringResource(R.string.notes_add_label)) { editor.forms.propose(FormKind.Note) }
    }
}

@Composable
private fun LoosePage(editor: Editor, board: Backlog) {
    val rows = remember(board) { looseRows(board.loose) }
    val list = rememberLazyListState()
    val focus = remember { FocusRequester() }
    ReturnFocus(editor, list, focus, { it }) { id -> rows.indexOfFirst { it.note.version.noteId == id }.takeIf { it >= 0 }?.plus(1) }
    LazyColumn(
        Modifier.fillMaxSize(),
        list,
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            PageTitle(stringResource(R.string.projects_loose_title))
            Notice(stringResource(if (rows.isEmpty()) R.string.projects_loose_empty else R.string.projects_loose_hint))
        }
        items(rows, key = { it.note.version.noteId }) { row ->
            NoteLine(editor, row, focus) {
                if (row.note.assignable) IconButton({ editor.projects.askProject(row.note.version) }, enabled = !editor.busy) {
                    Icon(painterResource(R.drawable.projects), stringResource(R.string.projects_assign_cd, row.title))
                }
            }
        }
        end()
    }
}

/** Asked over the open note or over the list without projects. */
@Composable
internal fun ProjectQuestion(editor: Editor, form: Asking) {
    Picker(
        stringResource(R.string.projects_picker_for, form.note.displayTitle),
        form.board.receivers, form.note.project, { it }, editor.projects::keep, form.note.assignHint,
        create = { editor.forms.propose(FormKind.Project, assign = form.note.version.noteId) },
    ) { editor.projects.assign(form.note.version.noteId, it) }
}

@Composable
private fun BacklogPage(editor: Editor, board: Backlog, project: String) {
    val duplicate = remember(board) {
        (board.openTasks + board.doneTasks).mapNotNull { board.note(it.change.expected.noteId)?.displayTitle }
            .groupingBy { it }.eachCount().filterValues { it > 1 }.keys
    }
    Box(Modifier.fillMaxSize()) {
        // In large letters the priority goes under the title.
        val large = LocalDensity.current.fontScale > 1.3f
        val openTaskCd = stringResource(R.string.projects_open_task_cd)
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = if (board.destination == null) 24.dp else 104.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            projectHead(editor, board, project, notes = false)
            fun group(titleRes: Int, rows: List<TaskRow>) {
                item { Heading("${stringResource(titleRes)} · ${rows.size}") }
                items(rows, key = { it.change.expected.noteId }) { row ->
                    val id = row.change.expected.noteId
                    val note = requireNotNull(board.note(id))
                    val status = requireNotNull(note.status)
                    val prioritySpoken = stringResource(note.priority.spokenRes)
                    Surface(
                        onClick = { editor.navigator.openTask(project, id) },
                        enabled = !editor.busy,
                        modifier = inset.fillMaxWidth().semantics {
                            onClick(label = openTaskCd, action = null)
                        },
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                    ) {
                        Row(
                            Modifier.heightIn(min = 64.dp).padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                painterResource(status.icon),
                                contentDescription = null,
                                tint = if (status == TaskStatus.DONE) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(note.displayTitle, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                                Text(
                                    stringResource(status.captionRes) + if (note.displayTitle in duplicate) " · " + note.path else "",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (large) PriorityBadge(note.priority, prioritySpoken)
                            }
                            if (!large) PriorityBadge(note.priority, prioritySpoken)
                        }
                    }
                }
            }
            group(R.string.projects_group_open, board.openTasks)
            group(R.string.projects_group_done, board.doneTasks)
            if (board.openTasks.isEmpty() && board.doneTasks.isEmpty()) item {
                EmptyState(R.drawable.projects, stringResource(R.string.projects_no_tasks))
            }
            end()
        }
        if (board.destination != null && !editor.busy) CreateFab(stringResource(R.string.projects_add_task_label)) { editor.forms.propose(FormKind.Task) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun <T> Picker(
    title: String, options: List<T>, selected: T?, label: (T) -> String, dismiss: () -> Unit,
    hint: String? = null, create: (() -> Unit)? = null, choose: (T) -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = dismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
    ) {
        LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
            item { Heading(title) }
            if (options.isEmpty() && create == null) item { Notice(stringResource(R.string.picker_empty)) }
            items(options) { option ->
                ListItem(
                    onClick = {
                        if (option != selected) choose(option)
                        dismiss()
                    },
                    colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    modifier = Modifier.semantics { this.selected = option == selected },
                    trailingContent = { if (option == selected) AppIcon(R.drawable.check, tint = MaterialTheme.colorScheme.primary) },
                ) { Text(label(option)) }
            }
            if (create != null) item {
                ListItem(
                    onClick = {
                        create()
                        dismiss()
                    },
                    colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    leadingContent = { AppIcon(R.drawable.plus, tint = MaterialTheme.colorScheme.primary) },
                ) { Text(stringResource(R.string.picker_new_project)) }
            }
            if (hint != null) item { Notice(hint) }
        }
    }
}

private enum class Field { STATUS, PRIORITY, PROJECT }

@Composable
private fun TaskCard(editor: Editor, note: KnowledgeNote, board: Backlog) {
    val projects = editor.projects
    val details = editor.session.details
    val locked = details?.obstacle != null
    val status = requireNotNull(note.status)
    val project = requireNotNull(note.project)
    val pending = projects.pending?.takeIf { it.id == note.version.noteId }
    val statusPending = pending?.status != null
    val priorityPending = pending?.priority != null
    val projectPending = pending?.project != null
    val displayStatus = pending?.status ?: status
    val displayPriority = pending?.priority ?: note.priority
    val displayProject = pending?.project ?: project
    val enabled = !locked && (!editor.busy || pending != null)
    val savingText = stringResource(R.string.task_saving)
    var field by remember(note.version.noteId) { mutableStateOf<Field?>(null) }
    val dismiss = { field = null }
    val statusLabels = TaskStatus.entries.associateWith { stringResource(it.captionRes) }
    val priorityLabels = Priority.entries.associateWith { "${it.token} · ${stringResource(it.captionRes)}" }
    when (field) {
        Field.STATUS -> Picker(stringResource(R.string.task_status_label), TaskStatus.entries, displayStatus, { statusLabels.getValue(it) }, dismiss) { projects.set(note, it) }
        Field.PRIORITY -> Picker(stringResource(R.string.task_priority_label), Priority.entries, displayPriority, { priorityLabels.getValue(it) }, dismiss) { projects.set(note, it) }
        Field.PROJECT -> Picker(stringResource(R.string.task_project_label), board.receivers, displayProject, { it }, dismiss) { projects.assign(note.version.noteId, it) }
        null -> Unit
    }
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(note.displayTitle, modifier = Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
            if (locked) ErrorBanner(stringResource(R.string.task_draft_locked))

            // Interactive property pills for one-tap editing.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = displayStatus == TaskStatus.DONE,
                    onClick = { field = Field.STATUS },
                    enabled = enabled,
                    modifier = Modifier.semantics { if (statusPending) stateDescription = savingText },
                    label = { Text(statusLabels.getValue(displayStatus)) },
                    leadingIcon = {
                        if (statusPending) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        else Icon(painterResource(displayStatus.icon), null, modifier = Modifier.size(16.dp))
                    },
                )
                FilterChip(
                    selected = displayPriority == Priority.HIGH,
                    onClick = { field = Field.PRIORITY },
                    enabled = enabled,
                    modifier = Modifier.semantics { if (priorityPending) stateDescription = savingText },
                    label = { Text(displayPriority?.token ?: stringResource(R.string.task_priority_unset)) },
                    leadingIcon = {
                        if (priorityPending) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        else Icon(painterResource(R.drawable.flag), null, modifier = Modifier.size(16.dp))
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.errorContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onErrorContainer,
                        selectedLeadingIconColor = MaterialTheme.colorScheme.onErrorContainer,
                    ),
                )
                AssistChip(
                    onClick = { field = Field.PROJECT },
                    enabled = enabled,
                    modifier = Modifier.semantics { if (projectPending) stateDescription = savingText },
                    label = { Text(displayProject) },
                    leadingIcon = {
                        if (projectPending) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        else Icon(painterResource(R.drawable.projects), null, modifier = Modifier.size(16.dp))
                    },
                )
            }

            // Framed note body card with integrated editor shortcut.
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.task_body_heading),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FilledTonalButton(
                            editor.navigator::openFile,
                            enabled = !editor.busy,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text(stringResource(R.string.action_open_editor), style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    if (!details?.text.isNullOrEmpty()) {
                        Text(details.text, style = MaterialTheme.typography.bodyLarge, maxLines = 14, overflow = TextOverflow.Ellipsis)
                    } else {
                        Text(
                            stringResource(R.string.editor_placeholder),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Text(
                note.path,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
        val done = displayStatus == TaskStatus.DONE
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().aboveBar().padding(horizontal = 16.dp, vertical = 10.dp), Alignment.Center) {
                val buttonModifier = Modifier.widthIn(max = 420.dp).fillMaxWidth().heightIn(min = 48.dp)
                    .semantics { if (statusPending) stateDescription = savingText }
                val label: @Composable RowScope.() -> Unit = {
                    if (statusPending) {
                        CircularProgressIndicator(Modifier.size(16.dp), color = LocalContentColor.current, strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(stringResource(if (done) R.string.task_reopen else R.string.task_close))
                }
                if (done) {
                    FilledTonalButton({ projects.set(note, TaskStatus.OPEN) }, buttonModifier, enabled = enabled, content = label)
                } else {
                    Button({ projects.set(note, TaskStatus.DONE) }, buttonModifier, enabled = enabled, content = label)
                }
            }
        }
    }
}
