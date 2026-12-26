package com.ifyou.axonory.ui.projects

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.cards.Asking
import com.ifyou.axonory.designsystem.BlockRow
import com.ifyou.axonory.designsystem.IconPlate
import com.ifyou.axonory.designsystem.Panel
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.attention
import com.ifyou.axonory.designsystem.end
import com.ifyou.axonory.designsystem.path
import com.ifyou.axonory.designsystem.reading
import com.ifyou.axonory.forms.FormKind
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.knowledge.ProjectTask
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.knowledge.projects
import com.ifyou.axonory.texts.NoteRow
import com.ifyou.axonory.texts.assignHint
import com.ifyou.axonory.texts.destinationHint
import com.ifyou.axonory.texts.displayTitle
import com.ifyou.axonory.texts.folderTitle
import com.ifyou.axonory.texts.looseRows
import com.ifyou.axonory.texts.message
import com.ifyou.axonory.texts.noteRows
import com.ifyou.axonory.texts.notesCount
import com.ifyou.axonory.texts.text
import com.ifyou.axonory.trash.TrashIntent
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.ReadingNotice
import com.ifyou.axonory.ui.ReturnFocus
import com.ifyou.axonory.ui.common.AppIcon
import com.ifyou.axonory.ui.common.BEHIND_FAB
import com.ifyou.axonory.ui.common.Banner
import com.ifyou.axonory.ui.common.BottomAction
import com.ifyou.axonory.ui.common.CardMenu
import com.ifyou.axonory.ui.common.CreateFab
import com.ifyou.axonory.ui.common.EmptyState
import com.ifyou.axonory.ui.common.Heading
import com.ifyou.axonory.ui.common.Notice
import com.ifyou.axonory.ui.common.PageTitle
import com.ifyou.axonory.ui.common.PriorityBadge
import com.ifyou.axonory.ui.common.RowText
import com.ifyou.axonory.ui.common.ScreenTopBar
import com.ifyou.axonory.ui.common.captionRes
import com.ifyou.axonory.ui.common.container
import com.ifyou.axonory.ui.common.content
import com.ifyou.axonory.ui.common.icon
import com.ifyou.axonory.ui.common.inset
import com.ifyou.axonory.ui.common.spokenRes
import com.ifyou.axonory.ui.common.tint
import com.ifyou.axonory.views.Backlog
import com.ifyou.axonory.views.TaskRow
import com.ifyou.axonory.window.Route

internal fun LazyListScope.projects(editor: Editor, board: Backlog) {
    val notes = board.projectNotes.groupBy { it.project }
    val (described, legacy) = board.projects.partition { board.hasDescription(it) }
    if (board.projects.isEmpty()) item { EmptyState(R.drawable.projects, stringResource(R.string.projects_empty)) }
    fun rows(names: List<String>) {
        itemsIndexed(names, key = { _, name -> name }) { index, name ->
            val descriptions = notes[name].orEmpty()
            val prefix = when (descriptions.size) {
                0 -> stringResource(
                    if (board.hasDescription(name)) R.string.projects_check_name else R.string.projects_no_description,
                ) + " · "

                1 -> ""

                else -> stringResource(R.string.projects_multiple_descriptions)
            }
            val extent = board.extent(name).text
            val subtitle = prefix + if (prefix.isEmpty()) extent else extent.replaceFirstChar(Char::lowercase)
            BlockRow(index, names.size, inset, { editor.navigator.openProject(name) }, !editor.busy) {
                IconPlate(accent = descriptions.isNotEmpty()) {
                    AppIcon(if (descriptions.isEmpty()) R.drawable.folder else R.drawable.projects)
                }
                RowText(name, subtitle)
                AppIcon(R.drawable.next, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    rows(described)
    if (legacy.isNotEmpty() || board.loose.isNotEmpty()) item { Heading(stringResource(R.string.projects_attention_heading)) }
    rows(legacy)
    if (board.loose.isNotEmpty()) {
        item(key = "/loose") {
            // A way to other notes and not one more project, so it stands apart from the rows above.
            BlockRow(0, 1, inset.padding(top = if (legacy.isEmpty()) 0.dp else Space.s), { editor.navigator.openLoose() }, !editor.busy) {
                IconPlate(accent = false) { AppIcon(R.drawable.file) }
                RowText(stringResource(R.string.projects_loose_title), notesCount(board.loose.size))
                AppIcon(R.drawable.next, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun ProjectScreen(editor: Editor, lists: SaveableStateHolder, projectName: String?) {
    val place = editor.session.place
    val board = editor.session.board
    val project = projectName ?: place?.project
    val navigator = editor.navigator
    Column(Modifier.fillMaxSize()) {
        ScreenTopBar(
            stringResource(R.string.area_projects),
            enabled = !editor.busy,
            heading = false,
            actions = {
                val description = project?.let { board?.description(it) }
                if (description != null) {
                    CardMenu(
                        stringResource(R.string.projects_delete_project),
                        !editor.busy,
                        { navigator.reveal(description.path) },
                    ) { editor.trash.send(TrashIntent.Ask(description.version)) }
                }
            },
            back = navigator::back,
        )
        if (editor.message.isNotEmpty()) {
            Box(
                Modifier.fillMaxWidth().heightIn(max = 112.dp).verticalScroll(rememberScrollState()),
            ) { Banner(editor.message, inset.padding(vertical = Space.s)) }
        }
        when {
            board == null && editor.session.reading != null -> ReadingNotice(editor)

            board == null || (project != null && board.project != project) ->
                Button(navigator::again, Modifier.padding(Space.l), enabled = !editor.busy) {
                    Text(stringResource(R.string.action_retry_read))
                }

            project == null -> lists.SaveableStateProvider("loose") { LoosePage(editor, board) }

            place?.route is Route.Notes -> lists.SaveableStateProvider("notes/$project") { NotesPage(editor, board, project) }

            else -> lists.SaveableStateProvider("project/$project") { BacklogPage(editor, board, project) }
        }
    }
}

@Composable
internal fun TaskCardScreen(editor: Editor, lists: SaveableStateHolder, projectName: String, noteId: String) {
    val board = editor.session.board
    val task = editor.session.task?.projectTask?.takeIf { it.note.version.noteId == noteId }
        ?: board?.note(noteId)?.projectTask
    val navigator = editor.navigator
    Column(Modifier.fillMaxSize()) {
        ScreenTopBar(
            projectName,
            enabled = !editor.busy,
            heading = false,
            actions = {
                if (task != null) {
                    CardMenu(
                        stringResource(R.string.projects_delete_task),
                        !editor.busy,
                        { navigator.reveal(task.note.path) },
                        removable = editor.session.details?.obstacle == null,
                    ) { editor.trash.send(TrashIntent.Ask(task.note.version)) }
                }
            },
            back = navigator::back,
        )
        if (editor.message.isNotEmpty()) {
            Box(
                Modifier.fillMaxWidth().heightIn(max = 112.dp).verticalScroll(rememberScrollState()),
            ) { Banner(editor.message, inset.padding(vertical = Space.s)) }
        }
        when {
            board == null && editor.session.reading != null -> ReadingNotice(editor)

            board != null && task != null -> lists.SaveableStateProvider("task/$noteId") {
                TaskCard(editor, task, board)
            }

            else -> Button(navigator::again, Modifier.padding(Space.l), enabled = !editor.busy) {
                Text(stringResource(R.string.action_retry_read))
            }
        }
    }
}

/** The name of the project and the choice between its two lists. The choice stays in sight. */
@OptIn(ExperimentalMaterial3Api::class)
private fun LazyListScope.projectHead(editor: Editor, board: Backlog, project: String, notes: Boolean) {
    item(key = "/title") { PageTitle(project) }
    stickyHeader(key = "/tabs") {
        SecondaryTabRow(if (notes) 1 else 0, containerColor = MaterialTheme.colorScheme.surface) {
            Tab(
                !notes,
                { editor.navigator.prefer(project, notes = false) },
                text = { Text(stringResource(R.string.projects_tab_backlog, board.openTasks.size)) },
            )
            Tab(
                notes,
                { editor.navigator.prefer(project, notes = true) },
                text = { Text(stringResource(R.string.projects_tab_notes, board.filedCount)) },
            )
        }
    }
    if (board.destination == null) {
        item(key = "/hint") {
            Column(inset.padding(top = Space.s), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                Notice(board.destinationHint.orEmpty())
                if (!board.hasDescription(project)) {
                    TextButton(
                        { editor.forms.propose(FormKind.Project, title = project) },
                        enabled = !editor.busy,
                    ) { Text(stringResource(R.string.projects_create_description)) }
                }
            }
        }
    }
}

@Composable
private fun NoteLine(
    editor: Editor,
    row: NoteRow,
    index: Int,
    count: Int,
    focus: FocusRequester,
    icon: Int = R.drawable.file,
    action: (@Composable () -> Unit)? = null,
) {
    BlockRow(
        index,
        count,
        if (row.note.version.noteId == editor.session.origin) inset.focusRequester(focus) else inset,
        { editor.navigator.open(row.note.path) },
        !editor.busy,
    ) {
        AppIcon(icon, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        RowText(row.title, row.detail, lines = 3)
        if (action != null) action() else AppIcon(R.drawable.next, tint = MaterialTheme.colorScheme.onSurfaceVariant)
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
            contentPadding = PaddingValues(bottom = BEHIND_FAB),
            verticalArrangement = Arrangement.spacedBy(Space.joint),
        ) {
            projectHead(editor, board, project, notes = true)
            if (board.tags.isNotEmpty()) {
                item(key = "/tags") {
                    Row(
                        Modifier
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = Space.l)
                            .padding(top = Space.s)
                            .selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(Space.s),
                    ) {
                        FilterChip(tag == null, { chosen = null }, { Text(stringResource(R.string.projects_tag_all)) })
                        board.tags.forEach { name ->
                            FilterChip(tag == name, { chosen = if (tag == name) null else name }, { Text("#$name") })
                        }
                    }
                }
            }
            if (described) {
                item(key = "/about") { Heading(stringResource(R.string.projects_description_heading)) }
                itemsIndexed(about, key = { _, row -> row.note.version.noteId }) { index, row ->
                    NoteLine(editor, NoteRow(row.note, row.title, row.note.path), index, about.size, focus, R.drawable.projects)
                }
            }
            for ((folder, rows) in groups) {
                if (headed) {
                    item(key = "/folder/$folder") {
                        val groupTitle = if (groups.size > 1) folderTitle(folder) else stringResource(R.string.projects_notes_heading)
                        Heading("$groupTitle · ${rows.size}")
                    }
                }
                itemsIndexed(rows, key = { _, row -> row.note.version.noteId }) { index, row ->
                    NoteLine(editor, row, index, rows.size, focus)
                }
            }
            if (groups.isEmpty()) {
                item(key = "/empty") {
                    EmptyState(
                        R.drawable.file,
                        stringResource(R.string.projects_no_notes),
                        subtitle = if (board.destination != null) {
                            stringResource(R.string.projects_no_notes_add).trim()
                        } else {
                            null
                        },
                    )
                }
            }
            end()
        }
        if (board.destination != null && !editor.busy) {
            CreateFab(stringResource(R.string.notes_add_label)) { editor.forms.propose(FormKind.Note) }
        }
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
        contentPadding = PaddingValues(bottom = Space.xl),
        verticalArrangement = Arrangement.spacedBy(Space.joint),
    ) {
        item {
            PageTitle(stringResource(R.string.projects_loose_title))
            Notice(stringResource(if (rows.isEmpty()) R.string.projects_loose_empty else R.string.projects_loose_hint))
        }
        itemsIndexed(rows, key = { _, row -> row.note.version.noteId }) { index, row ->
            NoteLine(editor, row, index, rows.size, focus) {
                if (row.note.assignable) {
                    IconButton({ editor.projects.askProject(row.note.version) }, enabled = !editor.busy) {
                        Icon(painterResource(R.drawable.projects), stringResource(R.string.projects_assign_cd, row.title))
                    }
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
        form.board.receivers,
        form.note.project,
        { it },
        editor.projects::keep,
        form.note.assignHint,
        create = { editor.forms.propose(FormKind.Project, assign = form.note.version.noteId) },
    ) { editor.projects.assign(form.note.version.noteId, it) }
}

@Composable
private fun BacklogPage(editor: Editor, board: Backlog, project: String) {
    val duplicate = remember(board) {
        (board.openTasks + board.doneTasks).map { it.note.displayTitle }
            .groupingBy { it }.eachCount().filterValues { it > 1 }.keys
    }
    Box(Modifier.fillMaxSize()) {
        // In large letters the priority goes under the title.
        val large = LocalDensity.current.fontScale > 1.3f
        val openTaskCd = stringResource(R.string.projects_open_task_cd)
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = if (board.destination == null) Space.xl else BEHIND_FAB),
            verticalArrangement = Arrangement.spacedBy(Space.joint),
        ) {
            projectHead(editor, board, project, notes = false)
            fun group(titleRes: Int, rows: List<TaskRow>) {
                item { Heading("${stringResource(titleRes)} · ${rows.size}") }
                itemsIndexed(rows, key = { _, row -> row.note.version.noteId }) { index, row ->
                    val note = row.note
                    val status = row.task.status
                    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
                    val prioritySpoken = stringResource(note.priority.spokenRes)
                    BlockRow(
                        index,
                        rows.size,
                        inset.semantics { onClick(label = openTaskCd, action = null) },
                        { editor.navigator.openTask(project, note.version.noteId) },
                        !editor.busy,
                    ) {
                        Icon(painterResource(status.icon), contentDescription = null, tint = status.tint)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                note.displayTitle,
                                style = MaterialTheme.typography.titleMedium,
                                color = if (status == TaskStatus.DONE) quiet else MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                stringResource(status.captionRes) + if (note.displayTitle in duplicate) " · " + note.path else "",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (status == TaskStatus.BLOCKED) status.tint else quiet,
                            )
                            if (large) PriorityBadge(note.priority, prioritySpoken)
                        }
                        if (!large) PriorityBadge(note.priority, prioritySpoken)
                    }
                }
            }
            group(R.string.projects_group_open, board.openTasks)
            group(R.string.projects_group_done, board.doneTasks)
            if (board.openTasks.isEmpty() && board.doneTasks.isEmpty()) {
                item {
                    EmptyState(R.drawable.projects, stringResource(R.string.projects_no_tasks))
                }
            }
            end()
        }
        if (board.destination != null && !editor.busy) {
            CreateFab(stringResource(R.string.projects_add_task_label)) { editor.forms.propose(FormKind.Task) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun <T> Picker(
    title: String,
    options: List<T>,
    selected: T?,
    label: (T) -> String,
    dismiss: () -> Unit,
    hint: String? = null,
    create: (() -> Unit)? = null,
    choose: (T) -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = dismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
    ) {
        LazyColumn(contentPadding = PaddingValues(bottom = Space.l)) {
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
            if (create != null) {
                item {
                    ListItem(
                        onClick = {
                            create()
                            dismiss()
                        },
                        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        leadingContent = { AppIcon(R.drawable.plus, tint = MaterialTheme.colorScheme.primary) },
                    ) { Text(stringResource(R.string.picker_new_project)) }
                }
            }
            if (hint != null) item { Notice(hint) }
        }
    }
}

private enum class Field { STATUS, PRIORITY, PROJECT }

@Composable
private fun TaskCard(editor: Editor, task: ProjectTask, board: Backlog) {
    val note = task.note
    val projects = editor.projects
    val details = editor.session.details
    val locked = details?.obstacle != null
    val status = task.status
    val project = task.project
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
        Field.STATUS -> Picker(
            stringResource(R.string.task_status_label),
            TaskStatus.entries,
            displayStatus,
            { statusLabels.getValue(it) },
            dismiss,
        ) { projects.set(note, it) }

        Field.PRIORITY -> Picker(
            stringResource(R.string.task_priority_label),
            Priority.entries,
            displayPriority,
            { priorityLabels.getValue(it) },
            dismiss,
        ) { projects.set(note, it) }

        Field.PROJECT -> Picker(
            stringResource(R.string.task_project_label),
            board.receivers,
            displayProject,
            { it },
            dismiss,
        ) { projects.assign(note.version.noteId, it) }

        null -> Unit
    }
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Space.l, vertical = Space.s),
            verticalArrangement = Arrangement.spacedBy(Space.l),
        ) {
            Text(note.displayTitle, modifier = Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
            if (locked) Banner(stringResource(R.string.task_draft_locked))

            // Each chip opens a choice, so it is a button and not a filter.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                AssistChip(
                    onClick = { field = Field.STATUS },
                    enabled = enabled,
                    modifier = Modifier.semantics { if (statusPending) stateDescription = savingText },
                    label = { Text(statusLabels.getValue(displayStatus)) },
                    leadingIcon = {
                        if (statusPending) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(
                                painterResource(displayStatus.icon),
                                null,
                                Modifier.size(18.dp),
                                if (enabled) displayStatus.tint else LocalContentColor.current,
                            )
                        }
                    },
                )
                val urgent = displayPriority == Priority.HIGH
                AssistChip(
                    onClick = { field = Field.PRIORITY },
                    enabled = enabled,
                    modifier = Modifier.semantics { if (priorityPending) stateDescription = savingText },
                    label = { Text(displayPriority?.token ?: stringResource(R.string.task_priority_unset)) },
                    leadingIcon = {
                        if (priorityPending) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(painterResource(R.drawable.flag), null, modifier = Modifier.size(16.dp))
                        }
                    },
                    colors = if (urgent) {
                        AssistChipDefaults.assistChipColors(
                            containerColor = MaterialTheme.attention.container,
                            labelColor = MaterialTheme.attention.onContainer,
                            leadingIconContentColor = MaterialTheme.attention.onContainer,
                        )
                    } else {
                        AssistChipDefaults.assistChipColors()
                    },
                    border = if (urgent) null else AssistChipDefaults.assistChipBorder(enabled),
                )
                AssistChip(
                    onClick = { field = Field.PROJECT },
                    enabled = enabled,
                    modifier = Modifier.semantics { if (projectPending) stateDescription = savingText },
                    label = { Text(displayProject) },
                    leadingIcon = {
                        if (projectPending) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(painterResource(R.drawable.projects), null, modifier = Modifier.size(16.dp))
                        }
                    },
                )
            }

            // The text with the way to the editor.
            Panel(spacing = Arrangement.spacedBy(Space.m)) {
                // Large letters put the button on a line of its own.
                FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.task_body_heading),
                        Modifier.padding(end = Space.s),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FilledTonalButton(
                        editor.navigator::openFile,
                        enabled = !editor.busy,
                        contentPadding = PaddingValues(horizontal = Space.m, vertical = Space.xs),
                    ) {
                        Text(stringResource(R.string.action_open_editor), style = MaterialTheme.typography.labelLarge)
                    }
                }
                if (!details?.text.isNullOrEmpty()) {
                    Text(
                        details.text.trimEnd(),
                        style = MaterialTheme.typography.reading,
                        maxLines = 14,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Text(
                        stringResource(R.string.editor_placeholder),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Text(
                note.path,
                style = MaterialTheme.typography.path,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Space.xs),
            )
        }
        val done = displayStatus == TaskStatus.DONE
        BottomAction { wide ->
            val buttonModifier = wide.semantics { if (statusPending) stateDescription = savingText }
            val label: @Composable RowScope.() -> Unit = {
                if (statusPending) {
                    CircularProgressIndicator(Modifier.size(16.dp), color = LocalContentColor.current, strokeWidth = 2.dp)
                    Spacer(Modifier.width(Space.s))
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
