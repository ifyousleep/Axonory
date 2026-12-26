package com.ifyou.axonory.ui.notes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.attention
import com.ifyou.axonory.designsystem.end
import com.ifyou.axonory.designsystem.path
import com.ifyou.axonory.notes.Document
import com.ifyou.axonory.texts.message
import com.ifyou.axonory.trash.TrashIntent
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.Lasting
import com.ifyou.axonory.ui.LocalVisualBusy
import com.ifyou.axonory.ui.ScreenKey
import com.ifyou.axonory.ui.common.StatusPill
import com.ifyou.axonory.ui.common.Tone
import com.ifyou.axonory.ui.common.container
import com.ifyou.axonory.ui.drafts.DiscardDialog
import com.ifyou.axonory.ui.notes.NoteStatus
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.window.Route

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
        )
    }
    val notes = editor.notes
    val note = notes.document?.takeIf { it.id.path == key.path && notes.opened == key.sessionId }
        ?.let { OpenNote(it, notes.opened, notes.title, notes.status, notes.textState, editor.message) }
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

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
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
) {
    val doc = note.document
    val message = note.message
    val status = note.status
    val trouble = status.trouble
    val manager = LocalFocusManager.current
    val root = remember { FocusRequester() }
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
    LaunchedEffect(note.session) { root.requestFocus() }
    LaunchedEffect(trouble, status.leaving) {
        if (status.leaving || trouble == Trouble.CONFLICT || trouble == Trouble.SAVE) root.requestFocus()
    }
    BoxWithConstraints(
        Modifier.fillMaxSize().focusRequester(root).focusTarget().onPreviewKeyEvent {
            val down = it.type == KeyEventType.KeyDown
            when {
                it.key == Key.S && it.isCtrlPressed -> {
                    if (down) notes.save()
                    true
                }

                it.key == Key.Tab && !it.isCtrlPressed && !it.isAltPressed -> {
                    if (down) manager.moveFocus(if (it.isShiftPressed) FocusDirection.Previous else FocusDirection.Next)
                    true
                }

                else -> false
            }
        },
    ) {
        val compact = maxHeight < 250.dp
        val large = LocalDensity.current.fontScale > 1.3f
        val half = maxHeight * 0.55f
        val savable = trouble == null && status.phase != Phase.SAVED
        val save: @Composable () -> Unit = {
            if (savable) {
                FilledTonalButton(
                    notes::save,
                    enabled = enabled && status.phase != Phase.SAVING,
                    contentPadding = PaddingValues(horizontal = Space.m, vertical = Space.xs),
                ) {
                    Text(stringResource(R.string.action_save), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        val typing = WindowInsets.isImeVisible
        val quietColor = MaterialTheme.colorScheme.onSurfaceVariant
        var choose by remember(trouble) { mutableStateOf(false) }
        if (choose && compact && trouble != null) {
            Dialog({ choose = false }) {
                Surface(shape = MaterialTheme.shapes.large) {
                    TroublePanel(notes, status, trouble, enabled, Dp.Infinity, { choose = false }, actions.tell) { loss = it }
                }
            }
        }
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = if (compact) 48.dp else 56.dp).padding(horizontal = Space.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(actions.back, enabled = enabled) {
                    if (beside) {
                        Icon(painterResource(R.drawable.close), stringResource(R.string.editor_close_note_cd))
                    } else {
                        Icon(painterResource(R.drawable.back), stringResource(R.string.action_back))
                    }
                }
                Column(Modifier.weight(1f).padding(horizontal = Space.s)) {
                    Text(
                        note.title,
                        Modifier.semantics { heading() },
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = if (compact) 1 else 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (compact && trouble == null) {
                        Text(
                            stringResource(status.phase.labelRes),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (status.phase == Phase.SAVED) quietColor else MaterialTheme.attention.color,
                        )
                    }
                }
                if (!large || compact) save()
                if (doc.version != null) NoteMenu(notes, doc, enabled, actions) { loss = Loss.EDIT }
            }
            if (compact && trouble != null) {
                Row(Modifier.padding(start = Space.l), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(trouble.titleRes(status)),
                        Modifier.weight(1f),
                        maxLines = 1,
                        color = if (trouble.tone == Tone.DANGER) MaterialTheme.colorScheme.error else MaterialTheme.attention.color,
                    )
                    TextButton({ if (typing) root.requestFocus() else choose = true }) { Text(stringResource(R.string.editor_what_to_do)) }
                }
            }
            if (!compact) {
                val quiet = trouble == Trouble.DRAFT || (trouble == Trouble.CONFLICT && !status.own)
                Row(
                    Modifier.fillMaxWidth().padding(start = Space.l, end = Space.l, bottom = Space.s),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        doc.id.path.replace("/", " / "),
                        modifier = Modifier.weight(1f).padding(end = Space.s),
                        style = MaterialTheme.typography.path,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!quiet) {
                        val (bg, fg) = if (status.phase == Phase.SAVED) {
                            MaterialTheme.colorScheme.surfaceContainerHigh to MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.attention.container to MaterialTheme.attention.onContainer
                        }
                        val pillModifier = if (status.phase == Phase.SAVED) {
                            Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
                        } else {
                            Modifier
                        }
                        StatusPill(
                            text = stringResource(status.phase.labelRes),
                            containerColor = bg,
                            contentColor = fg,
                            iconRes = if (status.phase == Phase.SAVED) R.drawable.check else R.drawable.write,
                            modifier = pillModifier,
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                if (trouble != null) TroublePanel(notes, status, trouble, enabled, half, {}, actions.tell) { loss = it }
                if (large) Box(Modifier.padding(horizontal = Space.l, vertical = Space.s)) { save() }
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
            NoteTextArea(notes, note, writable, Modifier.weight(1f), bottomInset = compact || trouble != null)
            if (!compact && trouble == null && writable) {
                MarkdownToolbar(
                    onAction = { action ->
                        val session = notes.opened
                        notes.edit(session, applyMarkdownAction(notes.draft, action))
                    },
                )
            }
        }
    }
}
