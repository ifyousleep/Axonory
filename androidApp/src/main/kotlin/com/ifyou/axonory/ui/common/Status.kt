package com.ifyou.axonory.ui.common

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import com.ifyou.axonory.R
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

internal val TaskStatus.icon get() = when (this) {
    TaskStatus.OPEN -> R.drawable.circle
    TaskStatus.ACTIVE -> R.drawable.active
    TaskStatus.BLOCKED -> R.drawable.blocked
    TaskStatus.DONE -> R.drawable.done
}

internal val TaskStatus.tint: Color
    @Composable @ReadOnlyComposable
    get() = when (this) {
        TaskStatus.OPEN -> MaterialTheme.colorScheme.outline
        TaskStatus.ACTIVE -> MaterialTheme.colorScheme.primary
        TaskStatus.BLOCKED -> MaterialTheme.attention.color
        TaskStatus.DONE -> MaterialTheme.colorScheme.onSurfaceVariant
    }

internal val Priority.captionRes get() = when (this) {
    Priority.HIGH -> R.string.priority_high
    Priority.MEDIUM -> R.string.priority_medium
    Priority.LOW -> R.string.priority_low
}

/** A sign such as P1 says nothing aloud. */
internal val Priority?.spokenRes get() = when (this) {
    Priority.HIGH -> R.string.priority_high_spoken
    Priority.MEDIUM -> R.string.priority_medium_spoken
    Priority.LOW -> R.string.priority_low_spoken
    null -> R.string.priority_none_spoken
}
