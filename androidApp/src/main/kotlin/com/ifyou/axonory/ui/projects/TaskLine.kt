package com.ifyou.axonory.ui.projects

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.cards.PendingCard
import com.ifyou.axonory.designsystem.BlockRow
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.axonLine
import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.texts.displayTitle
import com.ifyou.axonory.ui.common.PriorityBadge
import com.ifyou.axonory.ui.common.StatusGlyph
import com.ifyou.axonory.ui.common.captionRes
import com.ifyou.axonory.ui.common.inset
import com.ifyou.axonory.ui.common.spokenRes
import com.ifyou.axonory.ui.common.tint
import com.ifyou.axonory.ui.drafts.DraftBadge
import com.ifyou.axonory.views.TaskRow

private const val LOCKED_ALPHA = 0.38f
private const val PENDING_ALPHA = 0.6f

/** What an unconfirmed edit leaves of the status. */
internal fun TaskRow.shownStatus(pending: PendingCard?) = pending?.status ?: task.status

/** The same for the priority. A pending one may be none. */
internal fun KnowledgeNote.shownPriority(pending: PendingCard?) = pending?.priority.let { if (it == null) priority else it.priority }

/** What the parts of a row do. */
internal class TaskLineActions(val open: () -> Unit, val toggle: () -> Unit, val prioritize: () -> Unit)

/**
 * A task with three targets: the glyph closes or reopens it, the badge changes its priority, and the rest opens the card.
 * A row with an unsaved text keeps its targets, because they tell why nothing can be changed.
 */
@Composable
internal fun TaskLine(
    row: TaskRow,
    index: Int,
    count: Int,
    /** Another task here has the same title, so the path tells them apart. */
    twin: Boolean,
    draft: Boolean,
    pending: PendingCard?,
    enabled: Boolean,
    /** Changes wait for each other, so they stay possible while one of them is written. */
    editable: Boolean,
    actions: TaskLineActions,
    modifier: Modifier = Modifier,
    focus: Modifier = Modifier,
    active: Boolean = false,
) {
    val note = row.note
    val status = row.shownStatus(pending)
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val openTaskCd = stringResource(R.string.projects_open_task_cd)
    // In large letters the priority goes under the title.
    val large = LocalDensity.current.fontScale > 1.3f
    val priority = @Composable { PriorityButton(note, pending, draft, editable, large, actions.prioritize) }
    BlockRow(
        index,
        count,
        modifier.then(inset).axonLine(above = index > 0, below = index < count - 1).semantics {
            if (active) selected = true
            onClick(label = openTaskCd, action = null)
        },
        actions.open,
        enabled,
        color = if (active) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        // The targets reach into the margins, and what they show stands where it would stand without them.
        padding = PaddingValues(Space.xs),
        spacing = 0.dp,
    ) {
        StatusButton(note, status, pending?.status != null, draft, editable, focus, actions.toggle)
        Column(Modifier.weight(1f).padding(vertical = Space.s), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                note.displayTitle,
                style = MaterialTheme.typography.titleMedium,
                color = if (status == TaskStatus.DONE) quiet else MaterialTheme.colorScheme.onSurface,
            )
            // An open and a closed task are told by the glyph and by their place. The glyph speaks its status aloud.
            val state = if (status == TaskStatus.ACTIVE || status == TaskStatus.BLOCKED) stringResource(status.captionRes) else null
            val detail = listOfNotNull(state, note.path.takeIf { twin }).joinToString(" · ")
            if (detail.isNotEmpty()) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = if (state != null) status.tint else quiet,
                )
            }
            if (draft) DraftBadge()
            if (large) priority()
        }
        if (!large) priority()
    }
}

@Composable
private fun StatusButton(
    note: KnowledgeNote,
    status: TaskStatus,
    saving: Boolean,
    draft: Boolean,
    enabled: Boolean,
    modifier: Modifier,
    toggle: () -> Unit,
) {
    val done = status == TaskStatus.DONE
    val action = stringResource(if (done) R.string.backlog_reopen_cd else R.string.backlog_close_cd, note.displayTitle)
    val spoken = spokenState(stringResource(status.captionRes), saving, draft)
    Box(
        modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(enabled, role = Role.Button, onClick = toggle)
            .semantics {
                contentDescription = action
                stateDescription = spoken
            },
        contentAlignment = Alignment.Center,
    ) {
        if (saving) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        } else {
            StatusGlyph(status, Modifier.alpha(if (draft) LOCKED_ALPHA else 1f))
        }
    }
}

@Composable
private fun PriorityButton(
    note: KnowledgeNote,
    pending: PendingCard?,
    draft: Boolean,
    enabled: Boolean,
    large: Boolean,
    prioritize: () -> Unit,
) {
    val priority = note.shownPriority(pending)
    val saving = pending?.priority != null
    val action = stringResource(R.string.backlog_priority_cd, note.displayTitle)
    val level = stringResource(priority.spokenRes)
    val spoken = spokenState(level, saving, draft)
    Box(
        Modifier
            .clip(MaterialTheme.shapes.small)
            .clickable(enabled, role = Role.Button, onClick = prioritize)
            .clearAndSetSemantics {
                role = Role.Button
                contentDescription = action
                stateDescription = spoken
            }
            .defaultMinSize(48.dp, 48.dp),
        contentAlignment = if (large) Alignment.CenterStart else Alignment.Center,
    ) {
        val alpha = when {
            draft -> LOCKED_ALPHA
            saving -> PENDING_ALPHA
            else -> 1f
        }
        PriorityBadge(priority, level, Modifier.alpha(alpha))
    }
}

/** The value itself, and what keeps it from being changed or confirmed. */
@Composable
private fun spokenState(value: String, saving: Boolean, draft: Boolean) = listOfNotNull(
    value,
    if (saving) stringResource(R.string.task_saving) else null,
    if (draft) stringResource(R.string.unsaved_cd) else null,
).joinToString()
