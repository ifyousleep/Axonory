package com.ifyou.axonory.ui.inbox

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.designsystem.BlockRow
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.path
import com.ifyou.axonory.designsystem.springing
import com.ifyou.axonory.ui.common.Chevron
import com.ifyou.axonory.ui.common.inset
import com.ifyou.axonory.ui.drafts.DraftBadge
import com.ifyou.axonory.views.InboxRow

internal class InboxRows(val items: List<Item>) {
    internal class Item(val row: InboxRow, val preview: Preview, val duplicate: Boolean)
}

@Composable
internal fun rememberInboxItems(rows: List<InboxRow>): InboxRows = remember(rows) {
    val previews = rows.map { Preview.from(it.text) }
    val counts = previews.groupingBy { it }.eachCount()
    InboxRows(
        rows.zip(previews) { row, preview ->
            InboxRows.Item(row, preview, counts.getValue(preview) > 1)
        },
    )
}

internal fun LazyListScope.inboxRows(
    inbox: InboxRows,
    enabled: Boolean,
    emptyLabel: String,
    triageLabel: String,
    drafts: Set<String> = emptySet(),
    current: String? = null,
    open: ((InboxRow) -> Unit)? = null,
) {
    val items = inbox.items
    itemsIndexed(items, key = { _, item -> item.row.expected.noteId }, contentType = { _, _ -> "inbox" }) { i, item ->
        val row = item.row
        val active = row.expected.noteId == current
        val title = item.preview.first.ifEmpty { emptyLabel }
        val rest = item.preview.rest
        val target = if (open == null) {
            springing().then(inset)
        } else {
            springing().then(inset).semantics {
                if (active) selected = true
                role = Role.Button
                onClick(label = triageLabel, action = null)
            }
        }
        // The text has no plate before it, so it starts further from the round corner.
        val padding = PaddingValues(start = 20.dp, end = Space.l, top = 14.dp, bottom = 14.dp)
        val color = if (active) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow
        BlockRow(i, items.size, target, open?.let { { it(row) } }, enabled, color, padding = padding) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (rest.isNotEmpty()) {
                    Text(
                        rest,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (item.duplicate || open == null) {
                    Text(
                        row.expected.address.path,
                        style = MaterialTheme.typography.path,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (row.expected.noteId in drafts) DraftBadge()
            }
            if (open != null) Chevron()
        }
    }
}
