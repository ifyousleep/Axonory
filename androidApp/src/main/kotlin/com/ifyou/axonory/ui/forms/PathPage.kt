package com.ifyou.axonory.ui.forms

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.aboveBar
import com.ifyou.axonory.designsystem.path
import com.ifyou.axonory.forms.Filling
import com.ifyou.axonory.forms.Form
import com.ifyou.axonory.forms.FormKind
import com.ifyou.axonory.texts.text
import com.ifyou.axonory.ui.common.ConfirmLeave
import com.ifyou.axonory.ui.common.ScreenTopBar

/** A file without properties: a new note or another path for the open one. */
@Composable
internal fun PathPage(state: FormState, enabled: Boolean, type: (TextFieldValue) -> Unit, actions: FormActions) {
    val form = state.form
    val filling = state.filling
    val refused = state.refused
    val moving = form.kind is FormKind.Move
    val problem = refused ?: filling.flaws.file?.text
    val proposed = rememberSaveable(form.id) { form.name }
    var confirm by rememberSaveable { mutableStateOf(false) }
    fun close() {
        if (!enabled) return
        if (form.name != proposed) confirm = true else actions.close()
    }
    NavigationBackHandler(
        state = rememberNavigationEventState(currentInfo = NavigationEventInfo.None),
        onBackCompleted = ::close,
    )
    if (confirm) ConfirmLeave(stringResource(R.string.form_path_leave_body), { confirm = false }, actions.close)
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
                state.path, type,
                Modifier.fillMaxWidth().focusRequester(focus), readOnly = !enabled, label = {
                    Text(stringResource(R.string.form_path_label))
                },
                isError = problem != null, singleLine = true,
                shape = MaterialTheme.shapes.medium,
                supportingText = problem?.let { { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) } },
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { actions.submit() }),
            )
            Button(actions.submit, enabled = enabled && filling.ready) {
                Text(stringResource(if (moving) R.string.action_apply else R.string.form_create_note))
            }
            Text(
                stringResource(if (moving) R.string.form_move_hint else R.string.form_new_note_hint),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
