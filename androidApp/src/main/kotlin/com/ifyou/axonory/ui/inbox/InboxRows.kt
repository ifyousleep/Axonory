package com.ifyou.axonory.ui.inbox

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.key
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.BlockRow
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.path
import com.ifyou.axonory.texts.text
import com.ifyou.axonory.ui.common.inset
import com.ifyou.axonory.views.InboxRow

internal fun LazyListScope.inboxRows(rows: List<InboxRow>, enabled: Boolean, open: ((InboxRow) -> Unit)? = null) {
    val counts = rows.map { Preview.from(it.text) }.groupingBy { it }.eachCount()
    itemsIndexed(rows, key = { _, row -> row.expected.noteId }) { i, row ->
        val rawPreview = Preview.from(row.text)
        val preview = Preview.from(row.text, stringResource(R.string.msg_empty_entry))
        val triageLabel = stringResource(R.string.inbox_triage_action)
        val target = if (open == null) {
            inset
        } else {
            inset.semantics {
                role = Role.Button
                onClick(label = triageLabel, action = null)
            }
        }
        BlockRow(i, rows.size, target, open?.let { { it(row) } }, enabled) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                Text(preview.first, style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (preview.rest.isNotEmpty()) {
                    Text(
                        preview.rest,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (counts.getValue(rawPreview) > 1 || open == null) {
                    Text(
                        row.expected.address.path,
                        style = MaterialTheme.typography.path,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
