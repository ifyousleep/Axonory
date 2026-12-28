package com.ifyou.axonory.ui.trash

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.texts.displayTitle
import com.ifyou.axonory.texts.summary
import com.ifyou.axonory.trash.Removing
import com.ifyou.axonory.trash.TrashIntent

@Composable
internal fun RemovalDialog(form: Removing, enabled: Boolean, send: (TrashIntent) -> Unit) {
    val impact = form.impact?.takeIf { it.cards > 0 }
    val close = { send(TrashIntent.Keep) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.trash_delete_title, form.note.displayTitle)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(if (impact == null) stringResource(R.string.trash_delete_body) else impact.summary)
                if (impact != null && impact.targets.isNotEmpty()) {
                    Column(Modifier.padding(top = Space.m).selectableGroup()) {
                        Target(
                            stringResource(R.string.trash_keep_as_is),
                            stringResource(R.string.trash_keep_as_is_hint),
                            form.target == null,
                        ) {
                            send(TrashIntent.Aim(null))
                        }
                        for (note in impact.targets) {
                            val moveLabel = stringResource(R.string.trash_move_to, note.project.orEmpty())
                            Target(moveLabel, null, form.target == note.version) {
                                send(TrashIntent.Aim(note.version))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                { send(TrashIntent.Delete) },
                enabled = enabled,
                colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                Text(stringResource(if (form.target == null) R.string.trash_move_to_trash else R.string.trash_move_and_delete))
            }
        },
        dismissButton = { TextButton(close) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun Target(title: String, hint: String?, selected: Boolean, choose: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = choose).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.m),
    ) {
        RadioButton(selected, null)
        Column {
            Text(title)
            if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall)
        }
    }
}
