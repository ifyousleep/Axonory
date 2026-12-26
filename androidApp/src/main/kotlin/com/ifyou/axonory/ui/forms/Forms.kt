package com.ifyou.axonory.ui.forms

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.aboveBar
import com.ifyou.axonory.designsystem.path
import com.ifyou.axonory.forms.Form
import com.ifyou.axonory.forms.FormKind
import com.ifyou.axonory.forms.ProjectFlaw
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.texts.text
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.common.AppIcon
import com.ifyou.axonory.ui.common.Banner
import com.ifyou.axonory.ui.common.BottomAction
import com.ifyou.axonory.ui.common.ConfirmLeave
import com.ifyou.axonory.ui.common.Notice
import com.ifyou.axonory.ui.common.Options
import com.ifyou.axonory.ui.common.ScreenTopBar
import com.ifyou.axonory.ui.common.Tone
import com.ifyou.axonory.ui.common.inset
import com.ifyou.axonory.ui.projects.Picker
import com.ifyou.axonory.ui.projects.receivers

/** A file without properties: a new note or another path for the open one. */
@Composable
internal fun PathScreen(editor: Editor, form: Form) {
    val moving = form.kind is FormKind.Move
    val enabled = !editor.busy
    val filling = editor.forms.filling(form)
    val refused = editor.forms.refused
    val problem = refused ?: filling.flaws.file?.text
    val proposed = rememberSaveable(form.id) { form.name }
    var confirm by rememberSaveable { mutableStateOf(false) }
    fun close() {
        if (enabled) if (form.name != proposed) confirm = true else editor.forms.close()
    }
    NavigationBackHandler(
        state = rememberNavigationEventState(currentInfo = NavigationEventInfo.None),
        onBackCompleted = ::close,
    )
    if (confirm) ConfirmLeave(stringResource(R.string.form_path_leave_body), { confirm = false }, editor.forms::close)
    val focus = remember { FocusRequester() }
    LaunchedEffect(refused) { focus.requestFocus() }
    Column(Modifier.fillMaxSize().aboveBar()) {
        ScreenTopBar(
            stringResource(if (moving) R.string.form_move_title else R.string.form_new_note_title),
            enabled,
            close = true,
            back = ::close,
        )
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(Space.l),
            verticalArrangement = Arrangement.spacedBy(Space.l),
        ) {
            OutlinedTextField(
                editor.forms.path, { editor.forms.type(form, it) },
                Modifier.fillMaxWidth().focusRequester(focus), readOnly = !enabled, label = {
                    Text(stringResource(R.string.form_path_label))
                },
                isError = problem != null, singleLine = true,
                shape = MaterialTheme.shapes.medium,
                supportingText = problem?.let { { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) } },
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { editor.forms.submit() }),
            )
            Button(editor.forms::submit, enabled = enabled && filling.ready) {
                Text(stringResource(if (moving) R.string.action_apply else R.string.form_create_note))
            }
            Text(
                stringResource(if (moving) R.string.form_move_hint else R.string.form_new_note_hint),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** A new task, note or project. It stays until the core has confirmed the file. */
@Composable
internal fun CreationScreen(editor: Editor, form: Form) {
    val task = form.kind == FormKind.Task
    val note = form.kind == FormKind.Note
    var confirm by rememberSaveable { mutableStateOf(false) }
    fun close() {
        if (editor.busy) return
        if (form.title.isNotEmpty() || form.custom != null) confirm = true else editor.forms.close()
    }
    NavigationBackHandler(
        state = rememberNavigationEventState(currentInfo = NavigationEventInfo.None),
        onBackCompleted = ::close,
    )
    if (confirm) {
        ConfirmLeave(stringResource(R.string.form_create_leave_body), { confirm = false }) {
            confirm = false
            editor.forms.close()
        }
    }
    val filling = editor.forms.filling(form)
    val made = filling.made
    val flaws = filling.flaws
    val refused = editor.forms.refused.orEmpty()
    val enabled = !editor.busy && made == null
    val board = editor.session.board
    val receivers = remember(board) { board?.receivers.orEmpty() }
    var choose by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    if (choose) {
        Picker(stringResource(R.string.task_project_label), receivers, form.project, { it }, { choose = false }) { project ->
            editor.forms.edit(form) { it.copy(project = project) }
        }
    }
    val submit: @Composable (Modifier) -> Unit = { modifier ->
        if (made != null) {
            Button({ editor.forms.open(made) }, modifier, enabled = !editor.busy) {
                Text(
                    stringResource(
                        when {
                            task -> R.string.form_open_task
                            note -> R.string.form_open_note
                            form.assign != null -> R.string.form_assign_note
                            else -> R.string.form_open_project
                        },
                    ),
                )
            }
        } else {
            Button({
                focus.clearFocus()
                editor.forms.submit()
            }, modifier, enabled = enabled && filling.ready) {
                Text(
                    stringResource(
                        when {
                            task -> R.string.form_create_task
                            note -> R.string.form_create_note
                            else -> R.string.form_create_project
                        },
                    ),
                )
            }
        }
    }
    val scroll = rememberScrollState()
    LaunchedEffect(refused) {
        if (refused.isNotEmpty()) {
            focus.clearFocus()
            scroll.scrollTo(0)
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxHeight < 250.dp
        Column(if (compact) Modifier.fillMaxSize().aboveBar() else Modifier.fillMaxSize()) {
            if (!compact) {
                ScreenTopBar(
                    stringResource(
                        when {
                            task -> R.string.form_new_task_title
                            note -> R.string.form_new_note_title
                            else -> R.string.form_new_project_title
                        },
                    ),
                    !editor.busy,
                    close = true,
                    back = ::close,
                )
            }
            if (!compact &&
                refused.isNotEmpty()
            ) {
                Box(Modifier.fillMaxWidth().heightIn(max = 112.dp).verticalScroll(rememberScrollState())) {
                    Banner(refused, inset.padding(vertical = Space.s), Tone.DANGER)
                }
            }
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(Space.l),
                verticalArrangement = Arrangement.spacedBy(Space.l),
            ) {
                if (compact) {
                    TextButton(::close) { Text(stringResource(R.string.action_back)) }
                    if (refused.isNotEmpty()) Text(refused, color = MaterialTheme.colorScheme.error)
                }
                if (task || note) {
                    OutlinedButton({ choose = true }, Modifier.fillMaxWidth(), enabled && receivers.isNotEmpty()) {
                        Text(
                            stringResource(R.string.inbox_project_prefix, form.project ?: stringResource(R.string.inbox_select_project)),
                            Modifier.weight(1f),
                        )
                        AppIcon(R.drawable.expand)
                    }
                    flaws.project?.let {
                        Text(
                            stringResource(if (it == ProjectFlaw.CLOSED) R.string.form_project_closed else R.string.form_project_missing),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
                OutlinedTextField(
                    form.title, { text -> editor.forms.edit(form) { it.copy(title = text) } }, Modifier.fillMaxWidth(),
                    enabled = enabled, singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    label = { Text(stringResource(if (task || note) R.string.inbox_title_label else R.string.vault_name_label)) },
                    isError = flaws.title != null, supportingText = flaws.title?.let { { Text(it.text) } },
                )
                if (task) {
                    Text(
                        stringResource(R.string.inbox_priority_label),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Options(Priority.entries.map { it.token }, form.priority?.ordinal ?: -1, enabled) { index ->
                        editor.forms.edit(form) { it.copy(priority = Priority.entries[index]) }
                    }
                }
                OutlinedTextField(
                    form.name, { text -> editor.forms.edit(form) { it.copy(custom = text) } }, Modifier.fillMaxWidth(),
                    enabled = enabled, singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    label = { Text(stringResource(R.string.form_path_label)) },
                    isError = flaws.file != null, supportingText = flaws.file?.let { { Text(it.text) } },
                )
                if (compact) submit(Modifier)
                Notice(
                    stringResource(
                        when {
                            task -> R.string.form_task_footer
                            note -> R.string.form_note_footer
                            form.assign != null -> R.string.form_project_assign_footer
                            else -> R.string.form_project_footer
                        },
                    ),
                )
            }
            if (!compact) BottomAction { submit(it) }
        }
    }
}
