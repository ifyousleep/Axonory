package com.ifyou.axonory.ui.forms

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Field
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.aboveBar
import com.ifyou.axonory.designsystem.pathKeyboard
import com.ifyou.axonory.forms.FormKind
import com.ifyou.axonory.texts.text
import com.ifyou.axonory.ui.common.BottomAction
import com.ifyou.axonory.ui.common.ButtonText
import com.ifyou.axonory.ui.common.ConfirmLeave
import com.ifyou.axonory.ui.common.MainButton
import com.ifyou.axonory.ui.common.Notice
import com.ifyou.axonory.ui.common.ScreenTopBar

/** A file without properties: a new note or another path for the open one. */
@Composable
internal fun PathPage(
    state: FormState,
    enabled: Boolean,
    type: (TextFieldValue) -> Unit,
    actions: FormActions,
    writable: Boolean = enabled,
) {
    val form = state.form
    val filling = state.filling
    val refused = state.refused
    val moving = form.kind is FormKind.Move
    val problem = refused ?: filling.flaws.file?.text
    val proposed = rememberSaveable(form.id) { form.name }
    var confirm by rememberSaveable { mutableStateOf(false) }
    fun close() {
        if (!writable) return
        if (form.name != proposed) confirm = true else actions.close()
    }
    NavigationBackHandler(
        state = rememberNavigationEventState(currentInfo = NavigationEventInfo.None),
        isBackEnabled = form.name != proposed || !writable,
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
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Space.l, vertical = Space.s),
            verticalArrangement = Arrangement.spacedBy(Space.l),
        ) {
            Field(
                state.path,
                type,
                stringResource(R.string.form_path_label),
                fieldModifier = Modifier.focusRequester(focus),
                readOnly = !writable,
                hint = problem,
                isError = problem != null,
                keyboardOptions = pathKeyboard.copy(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { actions.submit() }),
            )
            Notice(stringResource(if (moving) R.string.form_move_hint else R.string.form_new_note_hint), Modifier)
        }
        BottomAction { modifier ->
            MainButton(actions.submit, modifier, enabled = enabled && filling.ready) {
                ButtonText(stringResource(if (moving) R.string.action_apply else R.string.form_create_note))
            }
        }
    }
}
