package com.ifyou.axonory.ui.forms

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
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
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.ChoiceField
import com.ifyou.axonory.designsystem.Field
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.proseKeyboard
import com.ifyou.axonory.texts.folderHints
import com.ifyou.axonory.texts.folderTitle
import com.ifyou.axonory.texts.text
import com.ifyou.axonory.ui.common.AppIcon
import com.ifyou.axonory.ui.common.BottomAction
import com.ifyou.axonory.ui.common.ButtonText
import com.ifyou.axonory.ui.common.ConfirmLeave
import com.ifyou.axonory.ui.common.MainButton
import com.ifyou.axonory.ui.common.Notice
import com.ifyou.axonory.ui.common.Picker
import com.ifyou.axonory.ui.common.ScreenTopBar

/** An empty folder. The whole path is always in sight, and so is everything that will be made together with it. */
@Composable
internal fun NewFolderPage(state: FormState, busy: Boolean, actions: FormActions, writable: Boolean = !busy) {
    val form = state.form
    val problem = state.refused ?: state.filling.flaws.folder?.text
    var confirm by rememberSaveable { mutableStateOf(false) }
    var choose by remember { mutableStateOf(false) }
    fun close() {
        if (!writable) return
        if (form.title.isNotEmpty()) confirm = true else actions.close()
    }
    NavigationBackHandler(
        state = rememberNavigationEventState(currentInfo = NavigationEventInfo.None),
        isBackEnabled = form.title.isNotEmpty() || !writable,
        onBackCompleted = ::close,
    )
    if (confirm) {
        ConfirmLeave(stringResource(R.string.form_create_leave_body), { confirm = false }) {
            confirm = false
            actions.close()
        }
    }
    if (choose) {
        Picker(stringResource(R.string.folder_parent_label), state.parents, form.folder, ::folderTitle, { choose = false }) { folder ->
            actions.edit { it.copy(folder = folder) }
        }
    }
    val focus = remember(form.id) { FocusRequester() }
    LaunchedEffect(form.id, state.refused) { if (writable) focus.requestFocus() }
    Column(Modifier.fillMaxSize()) {
        ScreenTopBar(stringResource(R.string.folder_new), !busy, close = true, back = ::close)
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Space.l, vertical = Space.s),
            verticalArrangement = Arrangement.spacedBy(Space.m),
        ) {
            Field(
                form.title,
                { text -> actions.edit { it.copy(title = text) } },
                stringResource(R.string.vault_name_label),
                enabled = !busy,
                readOnly = !writable,
                modifier = Modifier.focusRequester(focus),
                hint = problem,
                isError = problem != null,
                keyboardOptions = proseKeyboard.copy(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (state.filling.ready) actions.submit() }),
            )
            ChoiceField(
                stringResource(R.string.folder_parent_label),
                folderTitle(form.folder),
                { if (writable) choose = true },
                Modifier.fillMaxWidth(),
                !busy,
                leading = { AppIcon(R.drawable.folder) },
            ) { AppIcon(R.drawable.expand, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (form.target.isNotEmpty()) Notice(stringResource(R.string.folder_full_path, form.target), Modifier)
            folderHints(form, state.filling).forEach { Notice(it, Modifier) }
        }
        BottomAction { modifier ->
            MainButton(actions.submit, modifier, enabled = !busy && state.filling.ready) {
                ButtonText(stringResource(R.string.folder_create))
            }
        }
    }
}
