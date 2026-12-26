package com.ifyou.axonory.ui.notes

import android.content.ClipData
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.LocalEditorFontSize
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.aboveBar
import com.ifyou.axonory.designsystem.attention
import com.ifyou.axonory.designsystem.end
import com.ifyou.axonory.designsystem.path
import com.ifyou.axonory.notes.Document
import com.ifyou.axonory.texts.message
import com.ifyou.axonory.trash.TrashIntent
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.common.AppIcon
import com.ifyou.axonory.ui.common.StatusPill
import com.ifyou.axonory.ui.common.Tone
import com.ifyou.axonory.ui.common.container
import com.ifyou.axonory.ui.common.content
import com.ifyou.axonory.window.Route
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** A dialog in front of an action that destroys text. */
private enum class Loss { DISK, DISCARD }

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun NoteEditor(editor: Editor, doc: Document, beside: Boolean = false) {
    val status = editor.notes.status
    val trouble = status.trouble
    val enabled = !editor.busy
    val writable = enabled || editor.notes.saving
    val manager = LocalFocusManager.current
    val root = remember { FocusRequester() }
    var loss by rememberSaveable(editor.notes.opened) { mutableStateOf<Loss?>(null) }
    loss?.let { LossDialog(it, editor, status) { loss = null } }
    LaunchedEffect(editor.notes.opened) { root.requestFocus() }
    LaunchedEffect(trouble, status.leaving) {
        if (status.leaving || trouble == Trouble.CONFLICT || trouble == Trouble.SAVE) root.requestFocus()
    }
    BoxWithConstraints(
        Modifier.fillMaxSize().focusRequester(root).focusTarget().onPreviewKeyEvent {
            val down = it.type == KeyEventType.KeyDown
            when {
                it.key == Key.S && it.isCtrlPressed -> {
                    if (down) editor.notes.save()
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
                    editor.notes::save,
                    enabled = enabled,
                    contentPadding = PaddingValues(horizontal = Space.m, vertical = Space.xs),
                ) {
                    Text(stringResource(R.string.action_save), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        val typing = WindowInsets.isImeVisible
        var choose by remember(trouble) { mutableStateOf(false) }
        if (choose && compact && trouble != null) {
            Dialog({ choose = false }) {
                Surface(shape = MaterialTheme.shapes.large) {
                    TroublePanel(editor, status, trouble, Dp.Infinity, { choose = false }) { loss = it }
                }
            }
        }
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = if (compact) 48.dp else 56.dp).padding(horizontal = Space.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(editor.navigator::back, enabled = enabled) {
                    if (beside) {
                        Icon(painterResource(R.drawable.close), stringResource(R.string.editor_close_note_cd))
                    } else {
                        Icon(painterResource(R.drawable.back), stringResource(R.string.action_back))
                    }
                }
                Column(Modifier.weight(1f).padding(horizontal = Space.s)) {
                    Text(
                        editor.notes.title,
                        Modifier.semantics { heading() },
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = if (compact) 1 else 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (compact && trouble == null) {
                        Text(
                            stringResource(status.phase.labelRes),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (status.phase ==
                                Phase.SAVED
                            ) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.attention.color
                            },
                        )
                    }
                }
                if (!large || compact) save()
                if (doc.version != null) Menu(editor, doc, enabled)
            }
            if (compact && trouble != null) {
                Row(Modifier.padding(start = Space.l), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(trouble.titleRes(status)),
                        Modifier.weight(1f),
                        maxLines = 1,
                        color = if (trouble.tone ==
                            Tone.DANGER
                        ) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.attention.color
                        },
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
                if (trouble != null) TroublePanel(editor, status, trouble, half, {}) { loss = it }
                if (large) Box(Modifier.padding(horizontal = Space.l, vertical = Space.s)) { save() }
            }
            if (editor.message.isNotEmpty()) {
                Text(
                    editor.message,
                    Modifier.fillMaxWidth().heightIn(max = half / 2).verticalScroll(rememberScrollState())
                        .padding(horizontal = Space.l, vertical = Space.s).semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextArea(editor, writable, Modifier.weight(1f), bottomInset = compact || trouble != null)
            if (!compact && trouble == null && writable) {
                MarkdownToolbar(
                    onAction = { action ->
                        val session = editor.notes.opened
                        editor.notes.edit(session, applyMarkdownAction(editor.notes.draft, action))
                    },
                )
            }
        }
    }
}

private enum class MarkdownAction(val label: String) {
    HEADING("H"),
    BOLD("B"),
    ITALIC("I"),
    BULLET("•"),
    CHECKBOX("☐"),
    WIKI_LINK("[[]]"),
    CODE("`"),
}

private fun applyMarkdownAction(value: TextFieldValue, action: MarkdownAction): TextFieldValue {
    val text = value.text
    val start = value.selection.min.coerceIn(0, text.length)
    val end = value.selection.max.coerceIn(0, text.length)
    val selected = text.substring(start, end)
    fun wrap(prefix: String, suffix: String): TextFieldValue {
        val replacement = "$prefix$selected$suffix"
        val cursor = if (selected.isEmpty()) TextRange(start + prefix.length) else TextRange(start, start + replacement.length)
        return TextFieldValue(text.replaceRange(start, end, replacement), cursor)
    }
    fun prefixLine(prefix: String): TextFieldValue {
        val lineStart = text.lastIndexOf('\n', (start - 1).coerceAtLeast(0)).let { if (it < 0 || start == 0) 0 else it + 1 }
        return TextFieldValue(text.replaceRange(lineStart, lineStart, prefix), TextRange(start + prefix.length, end + prefix.length))
    }

    return when (action) {
        MarkdownAction.HEADING -> prefixLine("## ")
        MarkdownAction.BULLET -> prefixLine("- ")
        MarkdownAction.CHECKBOX -> prefixLine("- [ ] ")
        MarkdownAction.BOLD -> wrap("**", "**")
        MarkdownAction.ITALIC -> wrap("*", "*")
        MarkdownAction.CODE -> wrap("`", "`")
        MarkdownAction.WIKI_LINK -> wrap("[[", "]]")
    }
}

@Composable
private fun MarkdownToolbar(onAction: (MarkdownAction) -> Unit) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.fillMaxWidth().aboveBar().horizontalScroll(rememberScrollState())
                .padding(horizontal = Space.m, vertical = Space.s),
            horizontalArrangement = Arrangement.spacedBy(Space.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (action in MarkdownAction.entries) {
                Surface(
                    onClick = { onAction(action) },
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ) {
                    Text(
                        action.label,
                        modifier = Modifier.padding(horizontal = Space.m, vertical = Space.s),
                        style = MaterialTheme.typography.labelLarge,
                        fontFamily = if (action == MarkdownAction.CODE ||
                            action == MarkdownAction.WIKI_LINK
                        ) {
                            FontFamily.Monospace
                        } else {
                            FontFamily.Default
                        },
                        fontWeight = if (action == MarkdownAction.BOLD ||
                            action == MarkdownAction.HEADING
                        ) {
                            FontWeight.Bold
                        } else {
                            FontWeight.Medium
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun Menu(editor: Editor, doc: Document, enabled: Boolean) {
    var open by remember { mutableStateOf(false) }
    val clean = enabled && editor.notes.status.phase == Phase.SAVED && editor.notes.status.trouble == null
    Box {
        IconButton({
            open = true
        }, enabled = enabled) { Icon(painterResource(R.drawable.more), stringResource(R.string.editor_actions_cd)) }
        DropdownMenu(open, { open = false }) {
            @Composable
            fun entry(label: String, active: Boolean = clean, action: () -> Unit) = DropdownMenuItem({ Text(label) }, {
                open = false
                action()
            }, enabled = active)
            if (editor.notes.card != null) entry(stringResource(R.string.editor_open_task_card), enabled, editor.navigator::openCard)
            entry(
                stringResource(if (doc.source) R.string.editor_hide_properties else R.string.editor_edit_properties),
                action = editor.notes::toggleSource,
            )
            entry(stringResource(R.string.editor_rename_or_move), action = editor.forms::move)
            if (editor.notes.assignable &&
                editor.session.own != null
            ) {
                entry(stringResource(R.string.editor_project_ellipsis)) { doc.version?.let(editor.projects::askProject) }
            }
            if (editor.session.place?.route !is Route.Folder) {
                entry(stringResource(R.string.action_reveal_in_files), enabled) {
                    editor.navigator.reveal(doc.id.path)
                }
            }
            entry(stringResource(R.string.editor_delete_ellipsis)) { doc.version?.let { editor.trash.send(TrashIntent.Ask(it)) } }
            if (!clean) {
                Text(
                    stringResource(R.string.editor_clean_required_hint),
                    Modifier.widthIn(max = 260.dp).padding(horizontal = Space.m, vertical = Space.s),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** A text that could not be written may be lost. A conflict only waits for a choice. */
private val Trouble.tone get() = if (this == Trouble.CONFLICT) Tone.ATTENTION else Tone.DANGER

private fun Trouble.titleRes(status: NoteStatus) = when (this) {
    Trouble.DRAFT -> R.string.editor_trouble_draft
    Trouble.CONFLICT -> if (status.missing) R.string.editor_trouble_missing else R.string.editor_trouble_conflict
    Trouble.SAVE -> R.string.editor_trouble_save
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TroublePanel(editor: Editor, status: NoteStatus, trouble: Trouble, height: Dp, done: () -> Unit, ask: (Loss) -> Unit) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val managed = editor.notes.document?.version != null
    val enabled = !editor.busy
    val color = trouble.tone.content

    @Composable
    fun primary(label: String, action: () -> Unit) = Button({
        done()
        action()
    }, Modifier.widthIn(max = 420.dp).fillMaxWidth().heightIn(min = 48.dp), enabled) { Text(label, textAlign = TextAlign.Center) }

    @Composable
    fun secondary(label: String, action: () -> Unit) = TextButton(
        {
            done()
            action()
        },
        enabled = enabled,
        colors = ButtonDefaults.textButtonColors(contentColor = color),
    ) { Text(label) }
    val copiedMsg = stringResource(R.string.editor_text_copied)
    val copyFailedMsg = stringResource(R.string.editor_text_copy_failed)
    val copy = @Composable {
        secondary(stringResource(R.string.editor_copy_text)) {
            val text = editor.notes.draft.text
            scope.launch {
                val message = runCatching {
                    clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Axonory", text)))
                }.fold({ copiedMsg }, { copyFailedMsg })
                editor.showMessage(message)
            }
        }
    }
    Surface(color = trouble.tone.container, contentColor = color) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = height).verticalScroll(rememberScrollState())
                .padding(Space.l),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
                    heading()
                    liveRegion = LiveRegionMode.Polite
                },
                horizontalArrangement = Arrangement.spacedBy(Space.s),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppIcon(R.drawable.warning)
                Text(stringResource(trouble.titleRes(status)), style = MaterialTheme.typography.titleMedium)
            }
            Text(
                when (trouble) {
                    Trouble.DRAFT -> stringResource(
                        if (status.leaving) R.string.editor_trouble_draft_leaving else R.string.editor_trouble_draft_stay,
                    )

                    Trouble.CONFLICT -> stringResource(
                        when {
                            status.own && status.missing -> R.string.editor_trouble_conflict_own_missing
                            status.own -> R.string.editor_trouble_conflict_own
                            status.missing -> R.string.editor_trouble_conflict_missing
                            else -> R.string.editor_trouble_conflict_disk
                        },
                    )

                    Trouble.SAVE -> status.failure?.message.orEmpty()
                },
                Modifier.fillMaxWidth().padding(top = Space.s, bottom = Space.m),
            )
            when (trouble) {
                Trouble.DRAFT -> {
                    primary(stringResource(R.string.editor_retry_draft), editor.notes::retryDraft)
                    copy()
                    if (managed) secondary(stringResource(R.string.editor_save_copy), editor.notes::saveCopy)
                    if (status.leaving) secondary(stringResource(R.string.editor_close_without_saving)) { ask(Loss.DISCARD) }
                }

                Trouble.CONFLICT -> if (status.own) {
                    primary(stringResource(R.string.editor_save_copy), editor.notes::saveCopy)
                    secondary(
                        stringResource(if (status.missing) R.string.editor_delete_draft_and_entry else R.string.editor_take_disk_version),
                    ) {
                        ask(Loss.DISK)
                    }
                } else if (status.missing) {
                    primary(stringResource(R.string.editor_remove_entry)) { ask(Loss.DISK) }
                } else {
                    primary(stringResource(R.string.editor_accept_disk), editor.notes::acceptDisk)
                }

                Trouble.SAVE -> {
                    primary(stringResource(R.string.editor_retry_save), editor.notes::save)
                    copy()
                }
            }
        }
    }
}

@Composable
private fun LossDialog(loss: Loss, editor: Editor, status: NoteStatus, close: () -> Unit) {
    val disk = loss == Loss.DISK
    AlertDialog(
        onDismissRequest = close,
        title = {
            Text(
                stringResource(
                    when {
                        !disk -> R.string.editor_loss_discard_title
                        status.missing -> R.string.editor_loss_remove_title
                        else -> R.string.editor_loss_disk_title
                    },
                ),
            )
        },
        text = {
            Text(
                stringResource(
                    when {
                        !disk -> R.string.editor_loss_discard_body
                        status.missing && status.own -> R.string.editor_loss_missing_own_body
                        status.missing -> R.string.editor_loss_missing_body
                        else -> R.string.editor_loss_disk_body
                    },
                ),
            )
        },
        confirmButton = {
            TextButton({
                close()
                if (disk) editor.notes.acceptDisk() else editor.navigator.discard()
            }) {
                Text(
                    stringResource(
                        when {
                            !disk -> R.string.action_close
                            status.missing -> R.string.editor_loss_remove_confirm
                            else -> R.string.editor_loss_disk_confirm
                        },
                    ),
                )
            }
        },
        dismissButton = { TextButton(close) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun TextArea(editor: Editor, writable: Boolean, modifier: Modifier, bottomInset: Boolean) {
    val session = editor.notes.opened
    val keyboard = LocalSoftwareKeyboardController.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    fun live() = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
    val accent = MaterialTheme.colorScheme.primary
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val codeBg = MaterialTheme.colorScheme.surfaceContainerHigh
    val transformation = remember(accent, muted, codeBg) {
        MarkdownOutputTransformation(
            MarkdownHighlightPalette(
                accent = accent,
                muted = muted,
                codeBackground = codeBg,
                link = accent,
                frontmatter = muted,
            ),
        )
    }
    val fontSize = LocalEditorFontSize.current
    val lineHeight = fontSize * 1.6f
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val height = maxHeight
        // About 72 characters of the editor font.
        val width = with(LocalDensity.current) { (fontSize * 38).toDp() } + Space.l * 2
        key(session) {
            val scroll = remember { ScrollState(0) }
            val focus = remember { FocusRequester() }
            val typing = remember { editor.notes.typing }
            val layout = remember { mutableStateOf<TextLayoutResult?>(null) }
            val textFieldState = remember {
                TextFieldState(
                    initialText = editor.notes.draft.text,
                    initialSelection = editor.notes.draft.selection,
                )
            }
            // Push user edits from TextFieldState to the shared note controller.
            LaunchedEffect(textFieldState) {
                snapshotFlow { textFieldState.text.toString() to textFieldState.selection }.collect { (text, selection) ->
                    val current = editor.notes.draft
                    if (text != current.text || selection != current.selection) {
                        if (live() || text != current.text) {
                            editor.notes.edit(session, TextFieldValue(text, selection))
                        }
                    }
                }
            }
            // Pull external updates (toolbar actions, save/conflict resolution, scroll anchor) into TextFieldState.
            LaunchedEffect(editor.notes.draft) {
                val external = editor.notes.draft
                if (textFieldState.text.toString() != external.text || textFieldState.selection != external.selection) {
                    textFieldState.edit {
                        if (toString() != external.text) replace(0, length, external.text)
                        selection = external.selection
                    }
                }
            }
            LaunchedEffect(Unit) {
                val first = snapshotFlow { layout.value }.first { it != null }!!
                val anchor = editor.notes.anchor.coerceAtMost(first.layoutInput.text.length)
                if (anchor > 0) scroll.scrollTo(first.getLineTop(first.getLineForOffset(anchor)).toInt())
                if (typing || (editor.notes.draft.text.isEmpty() && editor.notes.status.trouble == null)) focus.requestFocus()
                snapshotFlow { scroll.value }.drop(1).collect { y ->
                    val text = layout.value ?: return@collect
                    editor.notes.anchor = text.getLineStart(text.getLineForVerticalPosition(y.toFloat()))
                }
            }
            LaunchedEffect(Unit) {
                snapshotFlow { scroll.isScrollInProgress }.drop(1).collect { moving ->
                    if (!moving &&
                        !editor.notes.typing
                    ) {
                        editor.notes.edit(session, editor.notes.draft.copy(selection = TextRange(editor.notes.anchor)))
                    }
                }
            }
            val padModifier = Modifier.widthIn(max = width).fillMaxWidth().heightIn(min = height)
                .padding(start = Space.l, end = Space.l, top = Space.m, bottom = Space.xxl)
                .let { if (bottomInset) it.aboveBar() else it }
                .focusRequester(focus)
                .onFocusChanged {
                    if (live()) {
                        if (editor.notes.typing && !it.isFocused) keyboard?.hide()
                        editor.notes.typing = it.isFocused
                    }
                }
            Box(Modifier.verticalScroll(scroll).fillMaxWidth()) {
                BasicTextField(
                    state = textFieldState,
                    modifier = padModifier,
                    readOnly = !writable,
                    onTextLayout = { getResult -> layout.value = getResult() },
                    outputTransformation = transformation,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        fontSize = fontSize,
                        lineHeight = lineHeight,
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    decorator = { innerTextField ->
                        Box {
                            if (textFieldState.text.isEmpty()) {
                                Text(
                                    stringResource(R.string.editor_placeholder),
                                    fontSize = fontSize,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            innerTextField()
                        }
                    },
                )
            }
        }
    }
}
