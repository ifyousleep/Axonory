package com.ifyou.axonory.ui.trash

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.BlockRow
import com.ifyou.axonory.designsystem.IconPlate
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.end
import com.ifyou.axonory.designsystem.outdented
import com.ifyou.axonory.designsystem.springing
import com.ifyou.axonory.knowledge.NoteKind
import com.ifyou.axonory.texts.displayTitle
import com.ifyou.axonory.texts.kind
import com.ifyou.axonory.trash.TrashIntent
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.Lasting
import com.ifyou.axonory.ui.LocalVisualBusy
import com.ifyou.axonory.ui.Unread
import com.ifyou.axonory.ui.common.AppIcon
import com.ifyou.axonory.ui.common.EmptyState
import com.ifyou.axonory.ui.common.MessageBanner
import com.ifyou.axonory.ui.common.Notice
import com.ifyou.axonory.ui.common.Question
import com.ifyou.axonory.ui.common.ScreenTopBar
import com.ifyou.axonory.ui.common.inset
import com.ifyou.axonory.window.Route
import com.ifyou.axonory.workflow.Trashed
import java.text.DateFormat
import java.util.Date

private sealed interface TrashView {
    data object Loading : TrashView
    data object Failed : TrashView
    class Loaded(val items: List<Trashed>) : TrashView
}

@Composable
internal fun TrashScreen(editor: Editor) {
    val enabled = !LocalVisualBusy.current
    val items = editor.session.trash?.items
    val view = when {
        editor.session.place?.route != Route.Trash -> null
        items != null -> TrashView.Loaded(items)
        editor.busy -> TrashView.Loading
        else -> TrashView.Failed
    }
    Lasting(view) { shown, live ->
        Column(Modifier.fillMaxSize()) {
            ScreenTopBar(stringResource(R.string.trash_title), enabled && live) { if (live) editor.navigator.back() }
            MessageBanner(editor.message, editor.tone)
            when (shown) {
                TrashView.Loading -> Unit
                TrashView.Failed -> Unread(null, enabled && live, editor.navigator)
                is TrashView.Loaded -> TrashList(shown.items, editor.trash.state.purging, live && enabled, editor.trash::send)
            }
        }
    }
}

/** The question about the note that is being purged stands over the list. */
@Composable
internal fun TrashList(items: List<Trashed>, purging: Trashed?, enabled: Boolean, send: (TrashIntent) -> Unit) {
    purging?.let { item ->
        Question(
            stringResource(R.string.trash_purge_title, item.displayTitle),
            stringResource(R.string.action_delete_permanently),
            { send(TrashIntent.Purge) },
            stringResource(R.string.action_cancel),
            { send(TrashIntent.Keep) },
            danger = true,
        ) { Text(stringResource(R.string.trash_purge_body)) }
    }
    // The language of this page: a preview chooses its own.
    val locale = LocalLocale.current.platformLocale
    val dates = remember(locale) { DateFormat.getDateInstance(DateFormat.MEDIUM, locale) }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = Space.xs, bottom = Space.xl),
        verticalArrangement = Arrangement.spacedBy(Space.joint),
    ) {
        if (items.isEmpty()) {
            item(key = "/empty", contentType = "empty") {
                EmptyState(R.drawable.trash, stringResource(R.string.trash_empty))
            }
        } else {
            item(key = "/hint", contentType = "hint") { Notice(stringResource(R.string.trash_hint)) }
            itemsIndexed(items, key = { _, item -> item.version.noteId }, contentType = { _, _ -> "trash" }) { index, item ->
                val restoreCd = stringResource(R.string.trash_restore_cd, item.displayTitle)
                val purgeCd = stringResource(R.string.trash_purge_cd, item.displayTitle)
                BlockRow(
                    index,
                    items.size,
                    springing().then(inset),
                    // The buttons below have air of their own.
                    padding = PaddingValues(start = Space.l, end = Space.l, top = 14.dp, bottom = Space.xs),
                ) {
                    val icon = when (item.type) {
                        NoteKind.TASK -> R.drawable.done
                        NoteKind.PROJECT -> R.drawable.projects
                        else -> R.drawable.file
                    }
                    IconPlate(accent = false, modifier = Modifier.align(Alignment.Top)) { AppIcon(icon) }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(item.displayTitle, style = MaterialTheme.typography.titleMedium)
                        Text(
                            stringResource(R.string.trash_item_meta, item.kind, item.path, dates.format(Date(item.removed))),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (item.damaged) {
                            Text(
                                stringResource(R.string.trash_item_damaged),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        FlowRow(Modifier.outdented(), Arrangement.spacedBy(Space.xs)) {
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
