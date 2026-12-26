package com.ifyou.axonory.ui.vault

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Panel
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.aboveBar
import com.ifyou.axonory.ui.common.ScreenTopBar
import com.ifyou.axonory.vault.FolderNames

/** The name comes first: the system picker can only choose the place. */
@Composable
internal fun NewVaultScreen(name: String, copy: Boolean, busy: Boolean, change: (String) -> Unit, close: () -> Unit, choose: () -> Unit) {
    val backState = rememberNavigationEventState(currentInfo = NavigationEventInfo.None)
    NavigationBackHandler(state = backState, onBackCompleted = close)
    val value = name.trim()
    val problem = when {
        name.isEmpty() -> null
        value.isEmpty() -> stringResource(R.string.vault_name_empty)
        !FolderNames.valid(value) || value.encodeToByteArray().size > 120 -> stringResource(R.string.vault_name_invalid)
        else -> null
    }
    val ready = value.isNotEmpty() && problem == null && !busy
    Column(Modifier.fillMaxSize().aboveBar()) {
        ScreenTopBar(
            stringResource(if (copy) R.string.vault_new_copy_title else R.string.vault_new_title),
            enabled = true,
            close = true,
            back = close,
        )
        Column(
            Modifier.widthIn(max = 580.dp).verticalScroll(rememberScrollState()).padding(Space.l),
            Arrangement.spacedBy(Space.l),
        ) {
            OutlinedTextField(
                name, change, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.vault_name_label)) },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                isError = problem != null,
                supportingText = { problem?.let { Text(it) } },
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
                keyboardActions = KeyboardActions { if (ready) choose() },
            )
            val folderSuffix = if (value.isEmpty() || problem != null) "" else " \"$value\""
            Panel {
                Text(stringResource(R.string.vault_pick_place_hint, folderSuffix), style = MaterialTheme.typography.bodyMedium)
                if (copy) {
                    Text(
                        stringResource(R.string.vault_copy_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Button(choose, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = ready) {
                Text(stringResource(R.string.vault_choose_place))
            }
        }
    }
}
