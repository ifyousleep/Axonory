package com.ifyou.axonory.ui.inbox

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Panel
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.aboveBar
import com.ifyou.axonory.designsystem.end
import com.ifyou.axonory.designsystem.proseKeyboard
import com.ifyou.axonory.designsystem.reading
import com.ifyou.axonory.inbox.Thought
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.Lasting
import com.ifyou.axonory.ui.LocalVisualBusy
import com.ifyou.axonory.ui.common.ActionTone
import com.ifyou.axonory.ui.common.BottomAction
import com.ifyou.axonory.ui.common.ButtonText
import com.ifyou.axonory.ui.common.ConfirmLeave
import com.ifyou.axonory.ui.common.EmptyState
import com.ifyou.axonory.ui.common.ScreenTopBar
import com.ifyou.axonory.ui.common.Tone
import com.ifyou.axonory.ui.common.buttonColors
import com.ifyou.axonory.ui.common.container
import com.ifyou.axonory.ui.common.content
import com.ifyou.axonory.views.InboxRow

@Composable
internal fun CaptureButton(enabled: Boolean, start: () -> Unit) {
    FilledTonalIconButton(start, Modifier.size(48.dp), enabled = enabled) {
        Icon(painterResource(R.drawable.capture), stringResource(R.string.vault_new_thought_cd))
    }
}

@Composable
internal fun CaptureScreen(editor: Editor) = Lasting(editor.inbox.thought) { form, live ->
    LaunchedEffect(Unit) { editor.inbox.observe() }
    CapturePage(
        form,
        editor.inbox.input,
        editor.session.storage?.label.orEmpty(),
        editor.inbox.failure,
        editor.session.board?.inbox.orEmpty(),
        enabled = live && !LocalVisualBusy.current,
        writable = live && !editor.busy,
        actions = remember(editor) {
            with(editor.inbox) {
                CaptureActions(
                    capture = { if (!editor.busy) capture() },
                    check = { if (!editor.busy) check() },
                    checked = { if (!editor.busy) checked() },
                    drop = { if (!editor.busy) drop() },
                )
            }
        },
    )
}

/** What a new thought asks for. */
@Immutable
internal class CaptureActions(
    val capture: () -> Unit = {},
    val check: () -> Unit = {},
    val checked: () -> Unit = {},
    val drop: () -> Unit = {},
)

@Composable
internal fun CapturePage(
    form: Thought,
    input: TextFieldState,
    vault: String,
    /** Why the thought is not in the Inbox for sure. */
    failure: String?,
    /** What the user looks through before another attempt. */
    rows: List<InboxRow>,
    enabled: Boolean,
    actions: CaptureActions,
    writable: Boolean = enabled,
) {
    var confirm by rememberSaveable { mutableStateOf(false) }
    val ready = enabled && input.text.isNotBlank()
    fun close() {
        when {
            !writable -> return
            form.checking -> actions.checked()
            input.text.isNotEmpty() -> confirm = true
            else -> actions.drop()
        }
    }
    NavigationBackHandler(
        state = rememberNavigationEventState(currentInfo = NavigationEventInfo.None),
        isBackEnabled = form.checking || input.text.isNotEmpty() || !writable,
        onBackCompleted = ::close,
    )
    if (confirm) ConfirmLeave(stringResource(R.string.inbox_capture_leave_body), { confirm = false }, actions.drop)
    if (form.checking) {
        val items = rememberInboxItems(rows)
        val emptyLabel = stringResource(R.string.msg_empty_entry)
        val triageLabel = stringResource(R.string.inbox_triage_action)
        Column(Modifier.fillMaxSize()) {
            ScreenTopBar(stringResource(R.string.inbox_check_title), enabled, back = ::close)
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(Space.joint),
                contentPadding = PaddingValues(vertical = Space.s),
            ) {
                if (items.items.isEmpty()) {
                    item(key = "/empty", contentType = "empty") { EmptyState(R.drawable.inbox, stringResource(R.string.inbox_empty)) }
                }
                inboxRows(items, false, emptyLabel, triageLabel)
                end()
            }
        }
        return
    }
    val focus = remember { FocusRequester() }
    val scroll = rememberScrollState()
    val manager = LocalFocusManager.current
    LaunchedEffect(form.attempts, failure) {
        if (failure == null) {
            focus.requestFocus()
        } else {
            manager.clearFocus()
            scroll.scrollTo(0)
        }
    }
    BoxWithConstraints(
        Modifier.fillMaxSize().aboveBar().onPreviewKeyEvent {
            when {
                it.key == Key.Tab && !it.isCtrlPressed && !it.isAltPressed -> {
                    val next = if (it.isShiftPressed) FocusDirection.Previous else FocusDirection.Next
                    if (it.type == KeyEventType.KeyDown) manager.moveFocus(next)
                    true
                }

                it.key == Key.Enter && it.isCtrlPressed -> {
                    if (it.type == KeyEventType.KeyDown) actions.capture()
                    true
                }

                else -> false
            }
        },
    ) {
        val compact = maxHeight < 250.dp
        val thoughtCd = stringResource(R.string.inbox_thought_cd)
        Column(Modifier.fillMaxSize()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (compact) {
                    IconButton(::close, enabled = enabled) {
                        Icon(painterResource(R.drawable.close), stringResource(R.string.action_close))
                    }
                    Text(vault, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Button(actions.capture, Modifier.padding(end = Space.m), enabled = ready, colors = ActionTone.IMPULSE.buttonColors()) {
                        Text(stringResource(R.string.inbox_add_button))
                    }
                } else {
                    ScreenTopBar(stringResource(R.string.inbox_new_thought_title), enabled, close = true, back = ::close)
                }
            }
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(horizontal = Space.l),
                verticalArrangement = Arrangement.spacedBy(Space.m),
            ) {
                if (!compact) {
                    Text(
                        stringResource(R.string.area_inbox) + " / " + vault,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(horizontal = Space.xs),
                    )
                }
                if (failure != null) {
                    Panel(color = Tone.DANGER.container, contentColor = Tone.DANGER.content) {
                        Text(
                            stringResource(R.string.inbox_not_confirmed),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                        Text(stringResource(R.string.inbox_retry_hint), style = MaterialTheme.typography.bodyMedium)
                        var details by remember { mutableStateOf(false) }
                        if (details) Text(failure, style = MaterialTheme.typography.bodySmall)
                        val colors = ButtonDefaults.textButtonColors(contentColor = Tone.DANGER.content)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                            TextButton({
                                details = !details
                            }, colors = colors) {
                                Text(stringResource(if (details) R.string.inbox_hide_details else R.string.inbox_show_details))
                            }
                            TextButton(actions.check, enabled = enabled, colors = colors) {
                                Text(stringResource(R.string.inbox_check_title))
                            }
                        }
                    }
                }
                // The page itself is the sheet to write on, so the field has no frame.
                BasicTextField(
                    input,
                    Modifier.fillMaxWidth().padding(horizontal = Space.xs).focusRequester(focus)
                        .semantics { contentDescription = thoughtCd },
                    readOnly = !writable,
                    keyboardOptions = proseKeyboard,
                    lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 8),
                    textStyle = MaterialTheme.typography.reading.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    decorator = { field ->
                        Box {
                            if (input.text.isEmpty()) {
                                Text(
                                    stringResource(R.string.inbox_thought_placeholder),
                                    style = MaterialTheme.typography.reading,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            field()
                        }
                    },
                )
            }
            if (!compact) {
                BottomAction { modifier ->
                    Button(actions.capture, modifier, enabled = ready, colors = ActionTone.IMPULSE.buttonColors()) {
                        ButtonText(stringResource(R.string.inbox_add_button))
                    }
                }
            }
        }
    }
}
