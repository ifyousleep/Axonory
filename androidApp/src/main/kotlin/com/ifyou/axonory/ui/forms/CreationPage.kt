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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.ChoiceField
import com.ifyou.axonory.designsystem.Field
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.aboveBar
import com.ifyou.axonory.designsystem.outdented
import com.ifyou.axonory.designsystem.pathKeyboard
import com.ifyou.axonory.designsystem.proseKeyboard
import com.ifyou.axonory.forms.FormKind
import com.ifyou.axonory.forms.ProjectFlaw
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.texts.text
import com.ifyou.axonory.ui.common.AppIcon
import com.ifyou.axonory.ui.common.Banner
import com.ifyou.axonory.ui.common.BottomAction
import com.ifyou.axonory.ui.common.ButtonText
import com.ifyou.axonory.ui.common.Caption
import com.ifyou.axonory.ui.common.ConfirmLeave
import com.ifyou.axonory.ui.common.MainButton
import com.ifyou.axonory.ui.common.Notice
import com.ifyou.axonory.ui.common.Options
import com.ifyou.axonory.ui.common.ProjectPicker
import com.ifyou.axonory.ui.common.ProjectPlate
import com.ifyou.axonory.ui.common.ScreenTopBar
import com.ifyou.axonory.ui.common.Tone
import com.ifyou.axonory.ui.common.inset
import com.ifyou.axonory.ui.projects.receivers

/** A new task, note or project. It stays until the core has confirmed the file. */
@Composable
internal fun CreationPage(
    state: FormState,
    /** Projects that can take what is created. */
    receivers: List<String>,
    busy: Boolean,
    actions: FormActions,
    writable: Boolean = !busy,
) {
    val form = state.form
    val filling = state.filling
    val refused = state.refused.orEmpty()
    val task = form.kind == FormKind.Task
    val note = form.kind == FormKind.Note
    var confirm by rememberSaveable { mutableStateOf(false) }
    fun close() {
        if (!writable) return
        if (form.title.isNotEmpty() || form.custom != null) confirm = true else actions.close()
    }
    NavigationBackHandler(
        state = rememberNavigationEventState(currentInfo = NavigationEventInfo.None),
        isBackEnabled = form.title.isNotEmpty() || form.custom != null || !writable,
        onBackCompleted = ::close,
    )
    if (confirm) {
        ConfirmLeave(stringResource(R.string.form_create_leave_body), { confirm = false }) {
            confirm = false
            actions.close()
        }
    }
    val made = filling.made
    val flaws = filling.flaws
    val enabled = !busy && made == null
    val isProject = form.kind == FormKind.Project
    val titleFocus = remember(form.id) { FocusRequester() }
    var advanced by rememberSaveable(form.id) { mutableStateOf(form.custom != null) }
    val conflict = flaws.file != null || flaws.title != null || refused.isNotEmpty()
    LaunchedEffect(form.id, conflict) {
        if (conflict) advanced = true
    }
    var choose by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    if (choose) {
        ProjectPicker(stringResource(R.string.task_project_label), receivers, form.project, { choose = false }) { project ->
            actions.edit { it.copy(project = project) }
        }
    }
    val submit: @Composable (Modifier) -> Unit = { modifier ->
        if (made != null) {
            MainButton({ actions.open(made) }, modifier, enabled = !busy) {
                ButtonText(
                    stringResource(
                        when {
                            task -> R.string.form_open_task
                            note -> R.string.form_open_note
                            form.assign != null -> R.string.form_assign_note
                            form.entry != null -> R.string.form_choose_project
                            else -> R.string.form_open_project
                        },
                    ),
                )
            }
        } else {
            MainButton({
                focus.clearFocus()
                actions.submit()
            }, modifier, enabled = enabled && filling.ready) {
                ButtonText(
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
        LaunchedEffect(form.id) {
            if (isProject && enabled && writable) titleFocus.requestFocus()
        }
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
                    !busy,
                    close = true,
                    back = ::close,
                )
            }
            if (!compact && refused.isNotEmpty()) {
                Box(Modifier.fillMaxWidth().heightIn(max = 112.dp).verticalScroll(rememberScrollState())) {
                    Banner(refused, inset.padding(vertical = Space.s), Tone.DANGER)
                }
            }
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(horizontal = Space.l, vertical = Space.s),
                verticalArrangement = Arrangement.spacedBy(Space.m),
            ) {
                if (compact) {
                    TextButton(::close) { Text(stringResource(R.string.action_back)) }
                    if (refused.isNotEmpty()) Text(refused, color = MaterialTheme.colorScheme.error)
                }
                if (task || note) {
                    ChoiceField(
                        stringResource(R.string.task_project_label),
                        form.project ?: stringResource(R.string.inbox_select_project),
                        { if (writable) choose = true },
                        Modifier.fillMaxWidth(),
                        enabled && receivers.isNotEmpty(),
                        leading = form.project?.let { { ProjectPlate(it) } },
                    ) { AppIcon(R.drawable.expand, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                    flaws.project?.let {
                        Text(
                            stringResource(if (it == ProjectFlaw.CLOSED) R.string.form_project_closed else R.string.form_project_missing),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
                Field(
                    form.title,
                    { text -> actions.edit { it.copy(title = text) } },
                    stringResource(if (task || note) R.string.inbox_title_label else R.string.vault_name_label),
                    enabled = enabled,
                    readOnly = !writable,
                    modifier = Modifier.focusRequester(titleFocus),
                    hint = flaws.title?.text,
                    isError = flaws.title != null,
                    keyboardOptions = proseKeyboard,
                )
                if (task) {
                    Caption(stringResource(R.string.inbox_priority_label), Modifier.padding(top = Space.xs))
                    Options(
                        listOf(stringResource(R.string.priority_none_short)) + Priority.entries.map { it.token },
                        (form.priority?.ordinal ?: -1) + 1,
                        enabled,
                    ) { index ->
                        actions.edit { it.copy(priority = Priority.entries.getOrNull(index - 1)) }
                    }
                }
                // The path follows from the title, so only those who look for it see it.
                val description = stringResource(if (advanced) R.string.backlog_expanded else R.string.backlog_collapsed)
                TextButton(
                    { advanced = !advanced },
                    Modifier.outdented().semantics { stateDescription = description },
                    enabled = enabled,
                ) { Text(stringResource(R.string.form_advanced)) }
                if (advanced) {
                    Field(
                        form.name,
                        { text -> actions.edit { it.copy(custom = text) } },
                        stringResource(R.string.form_path_label),
                        enabled = enabled,
                        readOnly = !writable,
                        hint = flaws.file?.text,
                        isError = flaws.file != null,
                        keyboardOptions = pathKeyboard,
                    )
                }
                if (compact) submit(Modifier)
                // A bare project needs no explanation until its file is asked for.
                val bare = isProject && form.assign == null && form.entry == null
                if (!bare || advanced) {
                    Notice(
                        stringResource(
                            when {
                                task -> R.string.form_task_footer
                                note -> R.string.form_note_footer
                                form.assign != null -> R.string.form_project_assign_footer
                                form.entry != null -> R.string.form_project_entry_footer
                                else -> R.string.form_project_footer
                            },
                        ),
                        Modifier,
                    )
                }
            }
            if (!compact) BottomAction { submit(it) }
        }
    }
}
