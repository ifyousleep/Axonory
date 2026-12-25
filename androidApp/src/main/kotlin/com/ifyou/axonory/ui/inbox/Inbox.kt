package com.ifyou.axonory.ui.inbox

import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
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
import com.ifyou.axonory.ui.common.EmptyState
import com.ifyou.axonory.ui.common.ErrorBanner
import com.ifyou.axonory.ui.common.Options
import com.ifyou.axonory.ui.common.ScreenTopBar
import com.ifyou.axonory.ui.common.aboveBar
import com.ifyou.axonory.ui.common.end
import com.ifyou.axonory.ui.common.inset
import com.ifyou.axonory.ui.projects.receivers
import com.ifyou.axonory.views.InboxRow
import com.ifyou.axonory.workflow.Classification

internal fun LazyListScope.inboxRows(rows: List<InboxRow>, enabled: Boolean, open: ((InboxRow) -> Unit)? = null) {
    val previews = rows.map { Preview.from(it.text) }
    val counts = previews.groupingBy { it }.eachCount()
    itemsIndexed(rows, key = { _, row -> row.expected.noteId }) { i, row ->
        val preview = previews[i]
        val triageLabel = stringResource(R.string.inbox_triage_action)
        val body = @Composable {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(preview.first, style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (preview.rest.isNotEmpty()) Text(
                    preview.rest,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (counts.getValue(preview) > 1 || open == null) Text(
                    row.expected.address.path,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (open == null) {
            Surface(
                modifier = inset.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) { body() }
        } else {
            Surface(
                onClick = { open(row) },
                enabled = enabled,
                modifier = inset.fillMaxWidth().semantics {
                    role = Role.Button
                    onClick(label = triageLabel, action = null)
                },
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) { body() }
        }
    }
}

@Composable
internal fun CaptureNotice(editor: Editor) {
    val id = editor.session.captured ?: return
    val host = remember { SnackbarHostState() }
    val message = stringResource(R.string.inbox_added)
    val action = stringResource(R.string.inbox_open_action)
    LaunchedEffect(id) {
        val result = host.showSnackbar(message, action, duration = SnackbarDuration.Short)
        editor.navigator.finishCaptured(id, result == SnackbarResult.ActionPerformed)
    }
    SnackbarHost(host)
}

@Composable
internal fun FiledNotice(editor: Editor) {
    val moved = editor.session.moved ?: return
    val host = remember { SnackbarHostState() }
    val action = stringResource(R.string.inbox_open_action)
    LaunchedEffect(moved) {
        val result = host.showSnackbar(filedText(moved.task, moved.project), action, duration = SnackbarDuration.Long)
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
    NavigationBackHandler(
        state = rememberNavigationEventState(currentInfo = NavigationEventInfo.None),
        onBackCompleted = ::close,
    )
    if (confirm) ConfirmLeave(stringResource(R.string.inbox_capture_leave_body), { confirm = false }, editor.inbox::drop)
    if (form.checking) {
        Column(Modifier.fillMaxSize()) {
            ScreenTopBar(stringResource(R.string.inbox_check_title), enabled, back = ::close)
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 8.dp),
            ) {
                val rows = editor.session.board?.inbox.orEmpty()
                if (rows.isEmpty()) item { EmptyState(R.drawable.inbox, stringResource(R.string.inbox_empty)) }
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
        val thoughtCd = stringResource(R.string.inbox_thought_cd)
        Column(Modifier.fillMaxSize()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (compact) {
                    IconButton(::close, enabled = enabled) { Icon(painterResource(R.drawable.close), stringResource(R.string.action_close)) }
                    Text(editor.session.storage?.label.orEmpty(), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Button(editor.inbox::capture, Modifier.padding(end = 12.dp), enabled = ready) { Text(stringResource(R.string.inbox_add_button)) }
                } else ScreenTopBar(stringResource(R.string.inbox_new_thought_title), enabled, close = true, back = ::close)
            }
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!compact) Text(
                    "Inbox / " + editor.session.storage?.label.orEmpty(),
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                if (failure != null) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                stringResource(R.string.inbox_not_confirmed),
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            )
                            Text(stringResource(R.string.inbox_retry_hint), style = MaterialTheme.typography.bodyMedium)
                            var details by remember { mutableStateOf(false) }
                            if (details) Text(failure, style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton({ details = !details }) { Text(stringResource(if (details) R.string.inbox_hide_details else R.string.inbox_show_details)) }
                                TextButton(editor.inbox::check, enabled = enabled) { Text(stringResource(R.string.inbox_check_title)) }
                            }
                        }
                    }
                }
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    BasicTextField(
                        editor.inbox.input,
                        editor.inbox::type,
                        Modifier.fillMaxWidth().padding(16.dp).focusRequester(focus)
                            .semantics { contentDescription = thoughtCd },
                        readOnly = !enabled,
                        minLines = 6,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 18.sp, lineHeight = 28.sp, color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        decorationBox = { field ->
                            Box {
                                if (form.text.isEmpty()) Text(
                                    stringResource(R.string.inbox_thought_placeholder),
                                    fontSize = 18.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                field()
                            }
                        },
                    )
                }
            }
            if (!compact) Button(
                editor.inbox::capture,
                Modifier.align(Alignment.End).padding(horizontal = 16.dp, vertical = 10.dp),
                enabled = ready,
            ) { Text(stringResource(R.string.inbox_add_button)) }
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
    NavigationBackHandler(
        state = rememberNavigationEventState(currentInfo = NavigationEventInfo.None),
        onBackCompleted = ::close,
    )
    if (confirm) ConfirmLeave(stringResource(R.string.inbox_review_leave_body), { confirm = false }) {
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
        Button({ editor.inbox.file(id) }, modifier.heightIn(min = 48.dp), enabled = ready) {
            Text(stringResource(if (task) R.string.inbox_make_task else R.string.inbox_make_note))
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().aboveBar()) {
        val compact = maxHeight < 250.dp && WindowInsets.isImeVisible
        Column(Modifier.fillMaxSize()) {
            if (!compact) ScreenTopBar(stringResource(R.string.inbox_review_title), enabled, actions = {
                if (row != null) CardMenu(stringResource(R.string.inbox_delete_entry), enabled, { editor.navigator.reveal(row.expected.address.path) }) {
                    editor.trash.send(TrashIntent.Ask(row.expected))
                }
            }, back = ::close)
            Column(
                Modifier.weight(1f).verticalScroll(scroll).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (compact) TextButton(::close, enabled = enabled) { Text(stringResource(R.string.action_back)) }
                if (editor.message.isNotEmpty()) ErrorBanner(editor.message)
                if (row == null) {
                    if (editor.session.reading != null) ReadingNotice(editor)
                    else if (enabled) TextButton(editor.navigator::again) { Text(stringResource(R.string.action_retry_read)) }
                    return@Column
                }
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(row.text, style = MaterialTheme.typography.bodyLarge)
                        TextButton(editor.navigator::openFile, enabled = enabled, contentPadding = PaddingValues(horizontal = 8.dp)) {
                            Text(stringResource(R.string.action_open_file))
                        }
                    }
                }
                Options(listOf(stringResource(R.string.inbox_kind_task), stringResource(R.string.inbox_kind_note)), if (task) 0 else 1, enabled) { index ->
                    edit { it.copy(kind = if (index == 0) Classification.TASK else Classification.NOTE) }
                }
                val receivers = remember(board) { board.receivers }
                Box {
                    OutlinedButton({ choose = true }, Modifier.fillMaxWidth(), enabled = enabled && receivers.isNotEmpty(), shape = RoundedCornerShape(14.dp)) {
                        Text(stringResource(R.string.inbox_project_prefix, review.project ?: stringResource(R.string.inbox_select_project)), Modifier.weight(1f))
                        Icon(painterResource(R.drawable.expand), null)
                    }
                    DropdownMenu(choose, { choose = false }) {
                        for (project in receivers) DropdownMenuItem({ Text(project) }, {
                            choose = false
                            edit { it.copy(project = project) }
                        })
                    }
                }
                if (receivers.isEmpty()) Text(
                    stringResource(R.string.inbox_create_project_first),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    review.title, { text -> edit { it.copy(title = text) } }, Modifier.fillMaxWidth(),
                    enabled = enabled, label = { Text(stringResource(R.string.inbox_title_label)) }, singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                )
                if (task) {
                    Text(stringResource(R.string.inbox_priority_label), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Options(listOf("—") + Priority.entries.map { it.token }, (review.priority?.ordinal ?: -1) + 1, enabled) { index ->
                        edit { it.copy(priority = Priority.entries.getOrNull(index - 1)) }
                    }
                }
                if (review.title.isNotBlank() || review.name != null) {
                    val flaw = sorting.flaw(row)
                    OutlinedTextField(
                        sorting.name(row), { text -> edit { it.copy(name = text.ifEmpty { null }) } },
                        Modifier.fillMaxWidth(), enabled = enabled, label = { Text(stringResource(R.string.inbox_filename_label)) },
                        singleLine = true, shape = RoundedCornerShape(14.dp),
                        isError = flaw != null, supportingText = flaw?.let { { Text(it.text) } },
                    )
                }
                if (compact) submit(Modifier.fillMaxWidth())
                Text(
                    stringResource(R.string.inbox_triage_footer),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!compact) Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), Alignment.Center) {
                    submit(Modifier.widthIn(max = 420.dp).fillMaxWidth())
                }
            }
        }
    }
}
