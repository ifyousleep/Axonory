package com.ifyou.axonory.ui.common

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.ImpulseNode
import com.ifyou.axonory.designsystem.attention
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.knowledge.TaskStatus

// A status is always a glyph and a word. The colour only repeats them. TaskStatus on macOS has the same meaning.

internal val TaskStatus.captionRes get() = when (this) {
    TaskStatus.OPEN -> R.string.status_open
    TaskStatus.ACTIVE -> R.string.status_active
    TaskStatus.BLOCKED -> R.string.status_blocked
    TaskStatus.DONE -> R.string.status_done
}

/** The words next to it or the target around it speak the status aloud. */
@Composable
internal fun StatusGlyph(status: TaskStatus, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val icon = when (status) {
        TaskStatus.OPEN -> R.drawable.circle
        TaskStatus.ACTIVE -> return ImpulseNode(modifier.alpha(if (enabled) 1f else DISABLED))
        TaskStatus.BLOCKED -> R.drawable.blocked
        TaskStatus.DONE -> R.drawable.done
    }
    Icon(painterResource(icon), null, modifier, if (enabled) status.tint else LocalContentColor.current)
}

private const val DISABLED = 0.38f

internal val TaskStatus.tint: Color
    @Composable @ReadOnlyComposable
    get() = when (this) {
        TaskStatus.OPEN -> MaterialTheme.colorScheme.outline
        TaskStatus.ACTIVE -> MaterialTheme.colorScheme.primary
        TaskStatus.BLOCKED -> MaterialTheme.attention.color
        TaskStatus.DONE -> MaterialTheme.colorScheme.onSurfaceVariant
    }

internal val Priority.captionRes get() = when (this) {
    Priority.URGENT -> R.string.priority_urgent
    Priority.HIGH -> R.string.priority_high
    Priority.MEDIUM -> R.string.priority_medium
    Priority.LOW -> R.string.priority_low
}

/** Every choice, the last one takes the priority away. */
private val levels: List<Priority?> = Priority.entries + null

/** The badge next to a level that is written out. */
@Composable
internal fun PrioritySign(level: Priority?) = Box(Modifier.widthIn(min = 36.dp).clearAndSetSemantics {}, Alignment.Center) {
    PriorityBadge(level, "")
}

/** The same choice for a card and for a row of a list. */
@Composable
internal fun PriorityPicker(selected: Priority?, dismiss: () -> Unit, choose: (Priority?) -> Unit) {
    val none = stringResource(R.string.priority_none)
    val labels = Priority.entries.associateWith { stringResource(it.captionRes) }
    Picker(
        stringResource(R.string.task_priority_label),
        levels,
        selected,
        { labels[it] ?: none },
        dismiss,
        sign = { PrioritySign(it) },
        choose = choose,
    )
}

/** A sign such as P1 says nothing aloud. */
internal val Priority?.spokenRes get() = when (this) {
    Priority.URGENT -> R.string.priority_urgent_spoken
    Priority.HIGH -> R.string.priority_high_spoken
    Priority.MEDIUM -> R.string.priority_medium_spoken
    Priority.LOW -> R.string.priority_low_spoken
    null -> R.string.priority_none_spoken
}
