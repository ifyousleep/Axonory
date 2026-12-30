package com.ifyou.axonory.ui.vault

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Field
import com.ifyou.axonory.designsystem.Panel
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.proseKeyboard
import com.ifyou.axonory.ui.common.BottomAction
import com.ifyou.axonory.ui.common.ButtonText
import com.ifyou.axonory.ui.common.MainButton
import com.ifyou.axonory.ui.common.ScreenTopBar
import com.ifyou.axonory.vault.FolderNames

/** The name comes first: the system picker can only choose the place. */
@Composable
internal fun NewVaultScreen(name: String, copy: Boolean, busy: Boolean, change: (String) -> Unit, close: () -> Unit, choose: () -> Unit) {
    val value = name.trim()
    val problem = when {
        name.isEmpty() -> null
        value.isEmpty() -> stringResource(R.string.vault_name_empty)
        !FolderNames.valid(value) || value.encodeToByteArray().size > 120 -> stringResource(R.string.vault_name_invalid)
        else -> null
    }
    val ready = value.isNotEmpty() && problem == null && !busy
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        ScreenTopBar(
            stringResource(if (copy) R.string.vault_new_copy_title else R.string.vault_new_title),
            enabled = true,
            close = true,
            back = close,
        )
        Column(
            Modifier.weight(1f).widthIn(max = 580.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = Space.l, vertical = Space.s),
            Arrangement.spacedBy(Space.l),
        ) {
            Field(
                name,
                change,
                stringResource(R.string.vault_name_label),
                hint = problem,
                isError = problem != null,
                keyboardOptions = proseKeyboard.copy(imeAction = ImeAction.Next),
                keyboardActions = KeyboardActions { if (ready) choose() },
            )
            val folderSuffix = if (value.isEmpty() || problem != null) "" else " \"$value\""
            Panel {
                Text(stringResource(R.string.vault_pick_place_hint, folderSuffix), style = MaterialTheme.typography.bodyMedium)
                if (copy) {
                    Text(
                        stringResource(R.string.vault_copy_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        BottomAction { modifier ->
            MainButton(choose, modifier, enabled = ready) { ButtonText(stringResource(R.string.vault_choose_place)) }
        }
    }
}
