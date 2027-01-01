package com.ifyou.axonory.ui.projects

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.ifyou.axonory.R
import com.ifyou.axonory.cards.PendingCard
import com.ifyou.axonory.designsystem.LocalEditorFontSize
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.knowledge.ProjectTask
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.texts.displayTitle
import com.ifyou.axonory.trash.TrashIntent
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.Lasting
import com.ifyou.axonory.ui.LocalVisualBusy
import com.ifyou.axonory.ui.ScreenKey
import com.ifyou.axonory.ui.Unread
import com.ifyou.axonory.ui.common.BarButton
import com.ifyou.axonory.ui.common.BottomAction
import com.ifyou.axonory.ui.common.ButtonText
import com.ifyou.axonory.ui.common.Caption
import com.ifyou.axonory.ui.common.CardMenu
import com.ifyou.axonory.ui.common.MainButton
import com.ifyou.axonory.ui.common.MarkdownPart
import com.ifyou.axonory.ui.common.MessageBanner
import com.ifyou.axonory.ui.common.ScreenTopBar
import com.ifyou.axonory.ui.common.TextLinks
import com.ifyou.axonory.ui.common.gapBefore
import com.ifyou.axonory.ui.drafts.DraftActions
import com.ifyou.axonory.ui.drafts.DraftPanel
import com.ifyou.axonory.ui.drafts.draftActions
import com.ifyou.axonory.ui.notes.CardFrame
import com.ifyou.axonory.ui.notes.NoteActions
import com.ifyou.axonory.ui.notes.NoteEditor
import com.ifyou.axonory.ui.notes.NotePage
import com.ifyou.axonory.ui.notes.OpenNote
import com.ifyou.axonory.ui.notes.PAGE_KEYS
import com.ifyou.axonory.ui.notes.Spot
import com.ifyou.axonory.ui.notes.turn
import com.ifyou.axonory.views.LinkState
import com.ifyou.axonory.views.LinkWay
import com.ifyou.axonory.views.MarkdownLink
import com.ifyou.axonory.window.Details
import com.ifyou.axonory.window.Hindrance
import com.ifyou.axonory.window.Landing
import kotlinx.coroutines.launch

/** A task as one place to work in: its properties are changed above its text, and the text is read and edited where it stands.
 * Beside: the list of the project stays in sight. */
@Composable
internal fun TaskCardScreen(editor: Editor, key: ScreenKey.TaskCard, beside: Boolean) {
    val noteId = key.noteId
    val task = editor.session.task?.projectTask?.takeIf { it.note.version.noteId == noteId }
        ?: editor.session.board?.note(noteId)?.projectTask
    val place = editor.session.place
    // After a move two cards of one task are on the screen for a moment, but its text is open only once.
    val edited = place?.source == true && place.card == noteId && place.project == key.projectName && editor.notes.document != null
    // A conflict keeps the lists from being read. The card still knows what the text is about.
    val known = remember(noteId) { arrayOfNulls<ProjectTask>(1) }
    if (task != null) known[0] = task
    val last = remember(noteId) { LastEdit() }
    val context = LocalContext.current
    val actions = remember(context, editor) {
        TaskActions(
            editor.projects::set,
            editor.projects::set,
            editor.projects::assign,
            editor.navigator::edit,
            { editor.navigator.follow(context, it) },
            editor.navigator::landed,
        )
    }
    if (edited) {
        last.whole = editor.notes.document?.source == true
        last.edited = true
        EditedTask(editor, noteId, task, known[0]?.note?.displayTitle, actions)
    } else {
        val start = if (last.edited && !last.whole) editor.notes.leftAt(place) else 0
        // The keyboard stays in the list next to the card until the text was edited.
        ReadTask(editor, noteId, task, actions, start, focused = !beside || last.edited, beside = beside)
    }
}

/** What the page has to know once its text is read again. */
private class LastEdit(var edited: Boolean = false, var whole: Boolean = false)

@Composable
private fun EditedTask(editor: Editor, noteId: String, task: ProjectTask?, title: String?, actions: TaskActions) {
    val notes = editor.notes
    val document = notes.document ?: return
    val navigator = editor.navigator
    val pending = editor.projects.pending[noteId]
    val enabled = !LocalVisualBusy.current
    val noteActions = remember(editor, actions) {
        NoteActions(
            back = navigator::back,
            move = editor.forms::move,
            reveal = navigator::reveal,
            delete = { editor.trash.send(TrashIntent.Ask(it)) },
            discard = navigator::discard,
            tell = editor::showMessage,
            follow = actions.follow,
        )
    }
    // The page stays where it is, only its text turns from the editor to reading.
    NavigationBackHandler(
        state = rememberNavigationEventState(currentInfo = NavigationEventInfo.None),
        isBackEnabled = true,
        onBackCompleted = { if (!editor.busy) navigator.back() },
    )
    val note = OpenNote(document, notes.opened, notes.title, notes.status, notes.textState, editor.message, tone = editor.tone)
    val receivers = editor.session.board?.receivers.orEmpty()
    val frame = CardFrame(title ?: notes.title, done = { if (!editor.busy) navigator.back() }) {
        if (task != null) {
            val editable = notes.status.trouble == null && (enabled || pending != null)
            TaskProperties(task, receivers, pending, editable, actions, slim = true)
        }
    }
    // A property is written next to the text, which the command has saved before. So typing goes on. A whole file changes with it.
    val beside = pending != null && !document.source
    NoteEditor(notes, note, enabled, !editor.busy || notes.saving || beside, beside = false, noteActions, frame)
}

@Composable
private fun ReadTask(
    editor: Editor,
    noteId: String,
    task: ProjectTask?,
    actions: TaskActions,
    start: Int,
    focused: Boolean,
    beside: Boolean,
) {
    val board = editor.session.board
    val navigator = editor.navigator
    val enabled = !LocalVisualBusy.current
    val current = board?.let { b -> task?.let { t -> b to t } }
    val isActive = editor.session.place?.card == noteId
    val known by remember(editor, noteId) { derivedStateOf { editor.projects.details(noteId) } }
    // A card that leaves the screen keeps its text until it is gone.
    val last = remember(noteId) { arrayOfNulls<Details>(1) }
    known?.let { last[0] = it }
    val details = known ?: last[0].takeIf { !isActive }
    val hasShown = remember(noteId) { BooleanArray(1) }
    if (current != null) hasShown[0] = true
    var titleHidden by remember(noteId) { mutableStateOf(false) }
    val editHolder = remember(noteId) { arrayOf<(() -> Unit)?>(null) }
    val pinned = task?.note?.displayTitle?.takeIf { titleHidden }
    Column(Modifier.fillMaxSize()) {
        ScreenTopBar(
            pinned.orEmpty(),
            enabled = enabled,
            close = beside,
            heading = pinned != null,
            actions = {
                if (task != null) {
                    BarButton(R.drawable.write, stringResource(R.string.task_edit_body), enabled) {
                        editHolder[0]?.invoke()
                    }
                    CardMenu(
                        stringResource(R.string.projects_delete_task),
                        enabled,
                        { navigator.reveal(task.note.path) },
                        removable = details?.obstacle == null,
                        note = task.note,
                    ) { if (!editor.busy) editor.trash.send(TrashIntent.Ask(task.note.version)) }
                }
            },
            back = navigator::back,
        )
        MessageBanner(editor.message, editor.tone)
        // The entry keeps the state of its card. After a move two cards of one task are on the screen for a moment.
        if (current != null || (!isActive && hasShown[0])) {
            Lasting(current) { (keptBoard, keptTask), live ->
                TaskCard(
                    keptTask,
                    keptBoard.receivers,
                    details,
                    editor.projects.pending[noteId],
                    enabled = enabled && live,
                    actions = actions,
                    draft = remember(editor, keptTask) { editor.draftActions(keptTask.note) },
                    landing = editor.session.landing?.takeIf { it.id == noteId },
                    start = start,
                    focused = focused && isActive,
                    onTitleHidden = { titleHidden = it },
                    onEditReady = { editHolder[0] = it },
                )
            }
        } else {
            Unread(editor.session.reading.takeIf { board == null }, enabled, navigator)
        }
    }
}

/** What a card asks for. */
@Immutable
internal class TaskActions(
    val status: (KnowledgeNote, TaskStatus) -> Unit = { _, _ -> },
    val priority: (KnowledgeNote, Priority?) -> Unit = { _, _ -> },
    val assign: (id: String, project: String) -> Unit = { _, _ -> },
    /** The text goes on in the editor, from this character. */
    val edit: (at: Int) -> Unit = {},
    val follow: (MarkdownLink) -> Unit = {},
    /** The part of the text that a link has asked for is in sight. */
    val landed: () -> Unit = {},
)

/** The items above the text: the title with the properties, and the line with the way to the editor. That one never scrolls away. */
private const val ABOVE = 2

private fun LazyListState.item(index: Int) = layoutInfo.visibleItemsInfo.find { it.index == index }

/** The block comes right below the line that stays. */
private suspend fun LazyListState.show(spot: Spot) {
    // The line has to be measured before.
    while (layoutInfo.visibleItemsInfo.isEmpty()) withFrameNanos {}
    scrollToItem(1)
    val line = item(1)?.size ?: 0
    scrollToItem(ABOVE + spot.block, -line)
    val size = item(ABOVE + spot.block)?.size ?: return
    if (spot.part > 0f) scrollToItem(ABOVE + spot.block, (size * spot.part).toInt() - line)
}

/** The first character below the line that stays. */
private fun LazyListState.anchor(page: NotePage): Int {
    val line = item(1) ?: return 0
    val edge = line.offset + line.size
    val first = layoutInfo.visibleItemsInfo.find { it.index >= ABOVE && it.offset + it.size > edge } ?: return 0
    if (first.index == ABOVE && first.offset >= edge) return 0
    return page.anchor(Spot(first.index - ABOVE, (edge - first.offset).coerceAtLeast(0).toFloat() / first.size))
}

@Composable
internal fun TaskCard(
    task: ProjectTask,
    receivers: List<String>,
    details: Details?,
    /** Edits of this card that are not confirmed yet. */
    pending: PendingCard?,
    enabled: Boolean,
    actions: TaskActions,
    draft: DraftActions = DraftActions(),
    landing: Landing? = null,
    /** The character of the text that the editor was left at. */
    start: Int = 0,
    /** The keys belong to this card and to no other one that is still seen. */
    focused: Boolean = false,
    onTitleHidden: (Boolean) -> Unit = {},
    onEditReady: ((() -> Unit)?) -> Unit = {},
) {
    val note = task.note
    val locked = details?.obstacle != null
    val editable = !locked && (enabled || pending != null)
    val list = rememberLazyListState()
    TitleWatch(list, onTitleHidden)
    val page = remember(details?.text) { NotePage(details?.text.orEmpty()) }
    val root = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    fun edit() = actions.edit(list.anchor(page))
    SideEffect { onEditReady(if (enabled) ::edit else null) }
    LaunchedEffect(Unit) {
        if (focused) root.requestFocus()
        if (start > 0 && landing == null) list.show(page.spot(start))
    }
    LaunchedEffect(landing) {
        if (landing == null) return@LaunchedEffect
        list.show(Spot(landing.block))
        actions.landed()
    }
    val width = with(LocalDensity.current) { (LocalEditorFontSize.current * 38).toDp() }.coerceAtLeast(480.dp)
    Column(
        Modifier.fillMaxSize().focusRequester(root).focusTarget().onPreviewKeyEvent {
            val turns = it.key == Key.E && it.isCtrlPressed
            val pressed = it.type == KeyEventType.KeyDown && it.nativeKeyEvent.repeatCount == 0
            if (turns && pressed && enabled) edit()
            turns
        }.onKeyEvent {
            val turns = it.key in PAGE_KEYS && !it.isCtrlPressed && !it.isAltPressed
            if (turns && it.type == KeyEventType.KeyDown) scope.launch { list.turn(it.key) }
            turns
        },
    ) {
        SelectionContainer(Modifier.weight(1f).align(Alignment.CenterHorizontally).widthIn(max = width + Space.l * 2)) {
            CardText(details, page, list, enabled, actions, ::edit) {
                Column(
                    Modifier.padding(top = Space.xs, bottom = Space.m),
                    verticalArrangement = Arrangement.spacedBy(Space.l),
                ) {
                    Text(
                        note.displayTitle,
                        Modifier.semantics { heading() },
                        style = MaterialTheme.typography.headlineMedium,
                    )
                    if (locked) {
                        val conflict = details.obstacle == Hindrance.CONFLICT
                        DraftPanel(
                            stringResource(if (conflict) R.string.task_conflict_locked else R.string.task_draft_locked),
                            conflict,
                            enabled,
                            draft,
                        )
                    }
                    TaskProperties(task, receivers, pending, editable, actions)
                }
            }
        }
        EndAction(pending?.status ?: task.status, pending?.status != null, editable) { actions.status(note, it) }
    }
}

/** The whole description below its title. Only the blocks in sight are laid out, so a long one opens as fast as a short one. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CardText(
    details: Details?,
    page: NotePage,
    list: LazyListState,
    enabled: Boolean,
    actions: TaskActions,
    edit: () -> Unit,
    title: @Composable () -> Unit,
) {
    val fontSize = LocalEditorFontSize.current
    // The lists may have changed since, so a card that is on its way out leads nowhere.
    val links = remember(details, enabled, actions) {
        TextLinks({ details?.way(it) ?: LinkWay(LinkState.MISSING) }, { if (enabled) actions.follow(it) })
    }
    LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(horizontal = Space.l)) {
        item { DisableSelection(title) }
        stickyHeader {
            DisableSelection {
                Surface(Modifier.fillMaxWidth()) {
                    Row(Modifier.heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                        Caption(stringResource(R.string.task_body_heading), Modifier.weight(1f))
                    }
                }
            }
        }
        if (page.blocks.isEmpty()) {
            item {
                Text(
                    stringResource(if (details?.tooLong == true) R.string.task_body_long else R.string.editor_placeholder),
                    Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = edit).padding(vertical = Space.s),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        itemsIndexed(page.blocks, contentType = { _, block -> block.kind }) { i, block ->
            val above = page.blocks.getOrNull(i - 1)
            MarkdownPart(
                block,
                links,
                Modifier
                    .fillMaxWidth()
                    .clickable(interactionSource = null, indication = null, enabled = enabled, onClick = edit)
                    .padding(top = if (above == null) Space.s else gapBefore(above, block, page = true)),
                size = fontSize,
            )
        }
        item { Spacer(Modifier.size(Space.l)) }
    }
}

/** The end of the task stays in reach of the thumb. */
@Composable
private fun EndAction(status: TaskStatus, saving: Boolean, enabled: Boolean, set: (TaskStatus) -> Unit) {
    val done = status == TaskStatus.DONE
    val spoken = stringResource(R.string.task_saving)
    BottomAction { wide ->
        val modifier = wide.semantics { if (saving) stateDescription = spoken }
        val label: @Composable RowScope.() -> Unit = {
            if (saving) {
                CircularProgressIndicator(Modifier.size(16.dp), color = LocalContentColor.current, strokeWidth = 2.dp)
                Spacer(Modifier.width(Space.s))
            } else if (!done) {
                Icon(painterResource(R.drawable.check), null, Modifier.size(22.dp))
                Spacer(Modifier.width(Space.s))
            }
            ButtonText(stringResource(if (done) R.string.task_reopen else R.string.task_close))
        }
        if (done) {
            FilledTonalButton({ set(TaskStatus.OPEN) }, modifier, enabled = enabled, content = label)
        } else {
            MainButton({ set(TaskStatus.DONE) }, modifier, enabled = enabled, content = label)
        }
    }
}
