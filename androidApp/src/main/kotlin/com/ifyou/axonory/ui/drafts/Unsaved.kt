package com.ifyou.axonory.ui.drafts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.attention
import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.texts.displayTitle
import com.ifyou.axonory.ui.common.AppIcon
import com.ifyou.axonory.ui.common.Picker
import com.ifyou.axonory.ui.common.StatusPill
import com.ifyou.axonory.ui.common.Tone
import com.ifyou.axonory.ui.common.container
import com.ifyou.axonory.ui.common.content
import com.ifyou.axonory.ui.common.inset

/** The mark of a row whose text was typed but not saved. */
@Composable
internal fun DraftBadge(modifier: Modifier = Modifier) {
    val spoken = stringResource(R.string.unsaved_cd)
    StatusPill(
        stringResource(R.string.notes_draft_badge),
        modifier.clearAndSetSemantics { contentDescription = spoken },
        containerColor = MaterialTheme.attention.container,
        contentColor = MaterialTheme.attention.onContainer,
    )
}

/** What a page with unsaved text offers. */
@Immutable
internal class DraftActions(val open: () -> Unit = {}, val save: () -> Unit = {}, val discard: () -> Unit = {})

/** Why the page is locked, with every way out of it. A conflict is settled next to both texts, in the editor. */
@Composable
internal fun DraftPanel(text: String, conflict: Boolean, enabled: Boolean, actions: DraftActions) {
    val color = Tone.ATTENTION.content
    Surface(
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = Tone.ATTENTION.container,
        contentColor = color,
    ) {
        Column(Modifier.padding(Space.m), verticalArrangement = Arrangement.spacedBy(Space.s)) {
            Row(
                Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                horizontalArrangement = Arrangement.spacedBy(Space.s),
            ) {
                AppIcon(R.drawable.write)
                Text(text, style = MaterialTheme.typography.bodyMedium)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                val quiet = ButtonDefaults.textButtonColors(contentColor = color)
                Button(actions.open, enabled = enabled) {
                    Text(stringResource(if (conflict) R.string.action_open_editor else R.string.unsaved_continue))
                }
                if (!conflict) {
                    TextButton(actions.save, enabled = enabled, colors = quiet) { Text(stringResource(R.string.action_save)) }
                    TextButton(actions.discard, enabled = enabled, colors = quiet) {
                        Text(stringResource(R.string.unsaved_discard_ellipsis))
                    }
                }
            }
        }
    }
}

/** Notes with unsaved text, above the lists of the vault. A single one opens at once. */
@Composable
internal fun UnsavedNotice(notes: List<KnowledgeNote>, enabled: Boolean, open: (KnowledgeNote) -> Unit) {
    var choose by remember { mutableStateOf(false) }
    if (notes.isEmpty()) return
    if (choose) {
        Picker(
            stringResource(R.string.unsaved_title),
            notes,
            null,
            { it.displayTitle },
            { choose = false },
            detail = { it.path },
        ) { open(it) }
    }
    val action = stringResource(R.string.unsaved_open_cd)
    Surface(
        onClick = { notes.singleOrNull()?.let(open) ?: run { choose = true } },
        enabled = enabled,
        shape = MaterialTheme.shapes.medium,
        color = Tone.ATTENTION.container,
        contentColor = Tone.ATTENTION.content,
        modifier = inset.padding(vertical = Space.xs).fillMaxWidth().semantics {
            role = Role.Button
            onClick(label = action, action = null)
        },
    ) {
        Row(
            Modifier.heightIn(min = 48.dp).padding(horizontal = Space.m, vertical = Space.s),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.s),
        ) {
            AppIcon(R.drawable.write)
            Text(
                notes.singleOrNull()?.let { stringResource(R.string.unsaved_one, it.displayTitle) }
                    ?: stringResource(R.string.unsaved_many, notes.size),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            AppIcon(R.drawable.next)
        }
    }
}

/** Asked before the text is lost, the same from a card and from the editor. */
@Composable
internal fun DiscardDialog(title: String, enabled: Boolean, keep: () -> Unit, discard: () -> Unit) = AlertDialog(
    onDismissRequest = keep,
    title = { Text(stringResource(R.string.unsaved_discard_title)) },
    text = { Text(stringResource(R.string.unsaved_discard_body, title)) },
    confirmButton = {
        TextButton(
            discard,
            enabled = enabled,
            colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
        ) { Text(stringResource(R.string.unsaved_discard)) }
    },
    dismissButton = { TextButton(keep) { Text(stringResource(R.string.unsaved_keep)) } },
)
