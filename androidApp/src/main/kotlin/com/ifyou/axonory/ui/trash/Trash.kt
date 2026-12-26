package com.ifyou.axonory.ui.trash

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.BlockRow
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.end
import com.ifyou.axonory.designsystem.path
import com.ifyou.axonory.texts.displayTitle
import com.ifyou.axonory.texts.kind
import com.ifyou.axonory.texts.summary
import com.ifyou.axonory.trash.Removing
import com.ifyou.axonory.trash.TrashIntent
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.common.Banner
import com.ifyou.axonory.ui.common.EmptyState
import com.ifyou.axonory.ui.common.Notice
import com.ifyou.axonory.ui.common.ScreenTopBar
import com.ifyou.axonory.ui.common.inset
import java.text.DateFormat
import java.util.Date
import java.util.Locale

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
            TextButton({ send(TrashIntent.Delete) }, enabled = enabled) {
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

/** Null items mean that the trash could not be read. */
@Composable
internal fun TrashScreen(editor: Editor) {
    val items = editor.session.trash?.items
    val enabled = !editor.busy
    val send = editor.trash::send
    editor.trash.state.purging?.let { item ->
        AlertDialog(
            onDismissRequest = { send(TrashIntent.Keep) },
            title = { Text(stringResource(R.string.trash_purge_title, item.displayTitle)) },
            text = { Text(stringResource(R.string.trash_purge_body)) },
            confirmButton = {
                TextButton(
                    { send(TrashIntent.Purge) },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    Text(stringResource(R.string.action_delete_permanently))
                }
            },
            dismissButton = { TextButton({ send(TrashIntent.Keep) }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    val dates = remember { DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.getDefault()) }
    Column(Modifier.fillMaxSize()) {
        ScreenTopBar(stringResource(R.string.trash_title), enabled, back = editor.navigator::back)
        if (editor.message.isNotEmpty()) Banner(editor.message, inset.padding(vertical = Space.s))
        if (items == null) {
            Button(editor.navigator::again, inset.padding(vertical = Space.s), enabled) {
                Text(stringResource(R.string.action_retry_read))
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = Space.xs, bottom = Space.xl),
                verticalArrangement = Arrangement.spacedBy(Space.joint),
            ) {
                if (items.isEmpty()) {
                    item {
                        EmptyState(R.drawable.trash, stringResource(R.string.trash_empty))
                    }
                } else {
                    item { Notice(stringResource(R.string.trash_hint)) }
                    itemsIndexed(items, key = { _, item -> item.version.noteId }) { index, item ->
                        val restoreCd = stringResource(R.string.trash_restore_cd, item.displayTitle)
                        val purgeCd = stringResource(R.string.trash_purge_cd, item.displayTitle)
                        BlockRow(index, items.size, inset) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                                Text(item.displayTitle, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    stringResource(R.string.trash_item_meta, item.kind, item.path, dates.format(Date(item.removed))),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (item.damaged) {
                                    Text(
                                        stringResource(R.string.trash_item_damaged),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                                    TextButton(
                                        { send(TrashIntent.Restore(item)) },
                                        Modifier.semantics { contentDescription = restoreCd },
                                        enabled = enabled && !item.damaged,
                                    ) { Text(stringResource(R.string.action_restore)) }
                                    TextButton(
                                        { send(TrashIntent.AskPurge(item)) },
                                        Modifier.semantics { contentDescription = purgeCd },
                                        enabled = enabled,
                                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                    ) { Text(stringResource(R.string.action_delete_permanently_ellipsis)) }
                                }
                            }
                        }
                    }
                }
                end()
            }
        }
    }
}
