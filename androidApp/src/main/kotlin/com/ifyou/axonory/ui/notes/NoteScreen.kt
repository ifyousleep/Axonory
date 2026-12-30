package com.ifyou.axonory.ui.notes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.attention
import com.ifyou.axonory.designsystem.path
import com.ifyou.axonory.notes.Document
import com.ifyou.axonory.texts.fileTitle
import com.ifyou.axonory.texts.message
import com.ifyou.axonory.trash.TrashIntent
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.Lasting
import com.ifyou.axonory.ui.LocalVisualBusy
import com.ifyou.axonory.ui.ScreenKey
import com.ifyou.axonory.ui.common.TextLinks
import com.ifyou.axonory.ui.common.Tone
import com.ifyou.axonory.ui.drafts.DiscardDialog
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.views.LinkState
import com.ifyou.axonory.views.LinkWay
import com.ifyou.axonory.views.MarkdownLink
import com.ifyou.axonory.window.Details
import com.ifyou.axonory.window.Landing
import com.ifyou.axonory.window.Route
import kotlinx.coroutines.launch

@Composable
internal fun NoteScreen(editor: Editor, key: ScreenKey.NoteEditor, beside: Boolean) {
    val working = editor.session.own != null
    val inFolder = editor.session.place?.route is Route.Folder
    val actions = remember(editor, working, inFolder) {
        NoteActions(
            back = editor.navigator::back,
            openCard = editor.navigator::openCard,
            move = editor.forms::move,
            askProject = if (working) editor.projects::askProject else null,
            reveal = if (inFolder) null else editor.navigator::reveal,
            delete = { editor.trash.send(TrashIntent.Ask(it)) },
            discard = editor.navigator::discard,
            tell = editor::showMessage,
            follow = editor.navigator::follow,
            landed = editor.navigator::landed,
        )
    }
    val notes = editor.notes
    val note = notes.document?.takeIf { it.id.path == key.path && notes.opened == key.sessionId }
        ?.let {
            val page = notes.page
            OpenNote(
                it,
                notes.opened,
                notes.title,
                notes.status,
                notes.textState,
                editor.message,
                page,
                notes.pageable,
                notes.readable,
                editor.session.landing?.takeIf { landing -> landing.id == page?.id },
            )
        }
    val visualBusy = LocalVisualBusy.current
    Lasting(note) { state, live ->
        NoteEditor(notes, state, live && !visualBusy, live && (!editor.busy || notes.saving), beside, actions)
    }
}

/** The note as the page shows it. */
@Immutable
internal class OpenNote(
    val document: Document,
    /** Identity of the text field. */
    val session: Int,
    val title: String,
    val status: NoteStatus,
    val text: TextFieldState,
    val message: String,
    /** The text to read instead of the field. Null while the note is edited. */
    val page: Details? = null,
    /** The note has a page at all, and there is something to read now. */
    val pageable: Boolean = false,
    val readable: Boolean = false,
    /** The part of the page that a link has asked for. */
    val landing: Landing? = null,
)

/** What the editor asks of the window. The note itself belongs to its controller. */
@Immutable
internal class NoteActions(
    val back: () -> Unit = {},
    val openCard: () -> Unit = {},
    val move: () -> Unit = {},
    /** Null when the window has no projects. */
    val askProject: ((Version) -> Unit)? = null,
    /** Null when the note is already seen in its folder. */
    val reveal: ((path: String) -> Unit)? = null,
    val delete: (Version) -> Unit = {},
    /** Leaves the note without its last changes. */
    val discard: () -> Unit = {},
    val tell: (message: String) -> Unit = {},
    val follow: (MarkdownLink) -> Unit = {},
    /** The part of the page that a link has asked for is in sight. */
    val landed: () -> Unit = {},
)

/** The document is closed while its card is visible. A back gesture must not reopen it or start another writer. */
@Composable
internal fun FilePreview(path: String, text: String?) {
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.padding(Space.l)) {
            Text(path, style = MaterialTheme.typography.titleMedium)
            if (text != null) Text(text, Modifier.padding(top = Space.m), style = MaterialTheme.typography.bodyLarge)
        }
    }
}

/** The same for a note that was read: its page, where it was left. */
@Composable
internal fun PagePreview(path: String, page: Details, mark: Mark?) {
    val text = remember(page.text) { NotePage(page.text) }
    val links = remember(page) { TextLinks(page::way) {} }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxHeight < COMPACT
        Column {
            NoteBar(mark?.title ?: fileTitle(path.substringAfterLast('/')), NoteStatus.empty(), path, compact, false, true, {}) {
                for (icon in listOf(R.drawable.search, R.drawable.write, R.drawable.more)) BarButton(icon, null, true) {}
            }
            PageBelow(text, links, mark?.anchor ?: 0, Modifier.weight(1f))
        }
    }
}

private val COMPACT = 250.dp

/** The card whose text is edited in its place. */
@Immutable
internal class CardFrame(
    val title: String,
    /** Back to reading. The text is saved on the way. */
    val done: () -> Unit,
    /** The properties, which can be changed next to the text. */
    val properties: @Composable () -> Unit,
)

@Composable
internal fun NoteEditor(
    notes: NoteController,
    note: OpenNote,
    enabled: Boolean,
    /** Typing goes on while the note is being saved. */
    writable: Boolean,
    /** The list stays in sight next to the note. */
    beside: Boolean,
    actions: NoteActions,
    /** Null for a note that has the page to itself. */
    card: CardFrame? = null,
) {
    val doc = note.document
    val message = note.message
    val status = note.status
    val trouble = status.trouble
    val manager = LocalFocusManager.current
    val root = remember { FocusRequester() }
    val findFocus = remember { FocusRequester() }
    var find by remember(note.session) { mutableStateOf(FindState()) }
    val reading = note.page
    val page = reading?.let { remember(it.text) { NotePage(it.text) } }
    val list = remember(note.session, page != null) { LazyListState(page?.spot(notes.anchor)?.block ?: 0) }
    val links = remember(reading, enabled, actions) {
        TextLinks({ reading?.way(it) ?: LinkWay(LinkState.MISSING) }, { if (enabled) actions.follow(it) })
    }
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    // One-way observation: BasicTextField owns mutations directly in Writer.draftState
    // so fast typing and IME composition are never rewritten or lost. The page may come before the last of them is noticed.
    LaunchedEffect(note.text) { notes.observeEdits(note.text) }
    LaunchedEffect(note.session, find.open, page) {
        if (!find.open) return@LaunchedEffect
        if (page != null) {
            find = find.updated(page.text)
            return@LaunchedEffect
        }
        snapshotFlow { note.text.text.toString() }.collect { currentText ->
            find = find.updated(currentText)
        }
    }

    /** What is looked through: the words of the page or the whole source. */
    fun searched() = page?.text ?: note.text.text.toString()
    fun openFind() {
        find = find.opened().updated(searched())
    }
    fun closeFind() {
        val active = find.activeRange
        if (active != null && page == null) {
            note.text.edit {
                val start = active.first.coerceIn(0, length)
                val end = (active.last + 1).coerceIn(start, length)
                selection = TextRange(start, end)
            }
        }
        find = find.closed()
        try {
            root.requestFocus()
        } catch (_: IllegalStateException) {
        }
    }
    var loss by rememberSaveable(note.session) { mutableStateOf<Loss?>(null) }
    loss?.let {
        val close = { loss = null }
        if (it == Loss.EDIT) {
            DiscardDialog(note.title, enabled, close) {
                close()
                notes.discard()
            }
        } else {
            LossDialog(it, status, close) { if (it == Loss.DISK) notes.acceptDisk() else actions.discard() }
        }
    }
    LaunchedEffect(note.session, page != null) {
        if (!notes.typing) root.requestFocus()
        if (page != null) keyboard?.hide()
    }
    LaunchedEffect(find.open) {
        if (find.open) {
            try {
                findFocus.requestFocus()
            } catch (_: IllegalStateException) {
            }
        }
    }
    LaunchedEffect(trouble, status.leaving) {
        if (status.leaving || trouble == Trouble.CONFLICT || trouble == Trouble.SAVE) root.requestFocus()
    }
    BoxWithConstraints(
        Modifier.fillMaxSize().focusRequester(root).focusTarget().onPreviewKeyEvent {
            val down = it.type == KeyEventType.KeyDown
            val plainCtrl = it.isCtrlPressed && !it.isAltPressed && !it.isShiftPressed
            val canFormat = page == null && notes.typing && writable
            val format = when (it.key) {
                Key.B -> MarkdownAction.BOLD
                Key.I -> MarkdownAction.ITALIC
                Key.L -> MarkdownAction.CHECKBOX
                else -> null
            }
            when {
                it.key == Key.S && it.isCtrlPressed -> {
                    if (down) notes.save()
                    true
                }

                it.key == Key.E && it.isCtrlPressed && card != null -> {
                    if (down && enabled && it.nativeKeyEvent.repeatCount == 0) card.done()
                    true
                }

                it.key == Key.E && it.isCtrlPressed && note.pageable -> {
                    if (down && enabled && it.nativeKeyEvent.repeatCount == 0) notes.read(page == null, types = true)
                    true
                }

                format != null && plainCtrl && canFormat && trouble == null -> {
                    if (down && enabled && it.nativeKeyEvent.repeatCount == 0) {
                        notes.edit(notes.opened, applyMarkdownAction(notes.draft, format, doc.source))
                    }
                    true
                }

                it.key == Key.F && it.isCtrlPressed -> {
                    if (down) {
                        openFind()
                        try {
                            findFocus.requestFocus()
                        } catch (_: IllegalStateException) {
                        }
                    }
                    true
                }

                ((it.key == Key.G && it.isCtrlPressed) || it.key == Key.F3) && find.open -> {
                    if (down) {
                        find = if (it.isShiftPressed) find.previous() else find.next()
                    }
                    true
                }

                it.key == Key.Escape && find.open -> {
                    if (down) closeFind()
                    true
                }

                it.key == Key.Tab && !it.isCtrlPressed && !it.isAltPressed -> {
                    if (down) manager.moveFocus(if (it.isShiftPressed) FocusDirection.Previous else FocusDirection.Next)
                    true
                }

                else -> false
            }
        }.onKeyEvent {
            val turns = page != null && it.key in PAGE_KEYS && !it.isCtrlPressed && !it.isAltPressed
            if (turns && it.type == KeyEventType.KeyDown) scope.launch { list.turn(it.key) }
            turns
        },
    ) {
        val compact = maxHeight < COMPACT
        val large = LocalDensity.current.fontScale > 1.3f
        val half = maxHeight * 0.55f
        val savable = trouble == null && status.phase != Phase.SAVED
        val save: @Composable () -> Unit = {
            if (card != null) {
                FilledTonalButton(
                    card.done,
                    enabled = enabled && status.phase != Phase.SAVING,
                    contentPadding = PaddingValues(horizontal = Space.m, vertical = Space.xs),
                ) {
                    Text(stringResource(R.string.task_body_done), style = MaterialTheme.typography.labelLarge, maxLines = 1)
                }
            } else if (savable) {
                FilledTonalButton(
                    notes::save,
                    enabled = enabled && status.phase != Phase.SAVING,
                    contentPadding = PaddingValues(horizontal = Space.m, vertical = Space.xs),
                ) {
                    Text(stringResource(R.string.action_save), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        var choose by remember(trouble, compact) { mutableStateOf(false) }
        if (choose && compact && trouble != null) {
            Dialog({ choose = false }) {
                Surface(shape = MaterialTheme.shapes.large) {
                    TroublePanel(notes, status, trouble, enabled, Dp.Infinity, { choose = false }, actions.tell) { loss = it }
                }
            }
        }
        Column(Modifier.fillMaxSize()) {
            NoteBar(card?.title ?: note.title, status, doc.id.path.takeIf { card == null }, compact, beside, enabled, actions.back) {
                if (!large || compact || card != null) save()
                if (card == null) BarButton(R.drawable.search, stringResource(R.string.editor_find_in_note), enabled, ::openFind)
                if (page != null) {
                    BarButton(R.drawable.write, stringResource(R.string.editor_edit_note), enabled) { notes.read(false) }
                } else if (note.pageable) {
                    BarButton(R.drawable.read, stringResource(R.string.editor_read_note), enabled && note.readable) { notes.read(true) }
                }
                if (doc.version != null) {
                    NoteMenu(notes, doc, enabled, actions, onFind = ::openFind, card = card != null) { loss = Loss.EDIT }
                }
            }
            if (find.open) {
                InNoteFindBar(
                    find = find,
                    enabled = enabled,
                    focus = findFocus,
                    onQuery = { q -> find = find.updated(searched(), q) },
                    onPrev = { find = find.previous() },
                    onNext = { find = find.next() },
                    onClose = ::closeFind,
                )
            }
            if (compact && trouble != null) {
                Row(Modifier.padding(start = Space.l), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(trouble.titleRes(status)),
                        Modifier.weight(1f),
                        maxLines = 1,
                        color = if (trouble.tone == Tone.DANGER) MaterialTheme.colorScheme.error else MaterialTheme.attention.color,
                    )
                    TextButton({
                        root.requestFocus()
                        choose = true
                    }) { Text(stringResource(R.string.editor_what_to_do)) }
                }
            }
            if (!compact) {
                if (trouble != null) TroublePanel(notes, status, trouble, enabled, half, {}, actions.tell) { loss = it }
                if (large && card == null) Box(Modifier.padding(horizontal = Space.l, vertical = Space.s)) { save() }
            }
            if (message.isNotEmpty()) {
                Text(
                    message,
                    Modifier.fillMaxWidth().heightIn(max = half / 2).verticalScroll(rememberScrollState())
                        .padding(horizontal = Space.l, vertical = Space.s).semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!compact) card?.properties()
            if (page != null) {
                OpenPage(notes, note, page, links, list, find, actions.landed, Modifier.weight(1f))
            } else {
                NoteTextArea(notes, note, writable, Modifier.weight(1f), bottomInset = compact || trouble != null || !writable, find = find)
                if (!compact && trouble == null && writable) {
                    MarkdownToolbar(
                        onAction = { action ->
                            val session = notes.opened
                            notes.edit(session, applyMarkdownAction(notes.draft, action, doc.source))
                        },
                    )
                }
            }
        }
    }
}

/** The way out of the note, its title and its commands. */
@Composable
private fun NoteBar(
    title: String,
    status: NoteStatus,
    /** Null in a card, whose menu has it. */
    path: String?,
    compact: Boolean,
    beside: Boolean,
    enabled: Boolean,
    back: () -> Unit,
    commands: @Composable () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = if (compact) 48.dp else 56.dp).padding(horizontal = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(back, enabled = enabled) {
            if (beside) {
                Icon(painterResource(R.drawable.close), stringResource(R.string.editor_close_note_cd))
            } else {
                Icon(painterResource(R.drawable.back), stringResource(R.string.action_back))
            }
        }
        Column(Modifier.weight(1f).padding(horizontal = Space.s)) {
            Text(
                title,
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
                maxLines = if (compact || path == null) 1 else 2,
                overflow = TextOverflow.Ellipsis,
            )
            NoteLine(status, path, compact)
        }
        commands()
    }
}

@Composable
private fun BarButton(icon: Int, label: String?, enabled: Boolean, onClick: () -> Unit) = IconButton(onClick, enabled = enabled) {
    Icon(painterResource(icon), label)
}

/** Whether the text is on the disk, and where. A panel of its own tells about trouble. */
@Composable
private fun NoteLine(status: NoteStatus, path: String?, compact: Boolean) {
    val trouble = status.trouble
    val shown = if (compact) trouble == null else !(trouble == Trouble.DRAFT || (trouble == Trouble.CONFLICT && !status.own))
    val saved = status.phase == Phase.SAVED
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Row(horizontalArrangement = Arrangement.spacedBy(Space.xs), verticalAlignment = Alignment.CenterVertically) {
        if (shown) {
            if (saved) Icon(painterResource(R.drawable.check), null, Modifier.size(15.dp), quiet)
            Text(
                stringResource(status.phase.labelRes),
                if (saved) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
                style = MaterialTheme.typography.bodySmall,
                color = if (saved) quiet else MaterialTheme.attention.color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!compact && path != null) {
            Text(
                (if (shown) "· " else "") + path.replace("/", " / "),
                Modifier.weight(1f, fill = false),
                style = MaterialTheme.typography.bodySmall,
                color = quiet,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun InNoteFindBar(
    find: FindState,
    enabled: Boolean,
    focus: FocusRequester,
    onQuery: (String) -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
) {
    val findCd = stringResource(R.string.editor_find_in_note)
    val fieldState = rememberTextFieldState(initialText = find.query)
    var lastTyped by remember { mutableStateOf(find.query) }
    val latestQuery by rememberUpdatedState(find.query)
    val latestOnQuery by rememberUpdatedState(onQuery)
    val latestOnNext by rememberUpdatedState(onNext)
    LaunchedEffect(find.query) {
        if (find.query != lastTyped && fieldState.text.toString() != find.query) {
            lastTyped = find.query
            fieldState.setTextAndPlaceCursorAtEnd(find.query)
        }
    }
    LaunchedEffect(fieldState) {
        snapshotFlow { fieldState.text.toString() }.collect { text ->
            if (text != latestQuery) {
                lastTyped = text
                latestOnQuery(text)
            }
        }
    }
    val countText = if (find.query.isEmpty()) {
        ""
    } else if (find.matches.isEmpty()) {
        stringResource(R.string.editor_find_count, 0, 0)
    } else {
        stringResource(R.string.editor_find_count, find.current + 1, find.matches.size)
    }
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = Space.m, vertical = Space.xs),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = Space.m, end = Space.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.xs),
        ) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (find.query.isEmpty()) {
                    Text(
                        stringResource(R.string.editor_find_placeholder),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    state = fieldState,
                    enabled = enabled,
                    lineLimits = TextFieldLineLimits.SingleLine,
                    modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = findCd },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    onKeyboardAction = { latestOnNext() },
                )
            }
            if (countText.isNotEmpty()) {
                Text(
                    countText,
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            IconButton(onPrev, enabled = enabled && find.matches.isNotEmpty()) {
                Icon(painterResource(R.drawable.up), stringResource(R.string.editor_find_prev_cd))
            }
            IconButton(onNext, enabled = enabled && find.matches.isNotEmpty()) {
                Icon(painterResource(R.drawable.down), stringResource(R.string.editor_find_next_cd))
            }
            IconButton(onClose, enabled = enabled) {
                Icon(painterResource(R.drawable.close), stringResource(R.string.editor_find_close_cd))
            }
        }
    }
}
