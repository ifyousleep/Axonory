package com.ifyou.axonory.ui.common

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.knowledge.Priority

internal val inset = Modifier.padding(horizontal = 16.dp)

@Composable
internal fun AppIcon(id: Int, tint: Color = LocalContentColor.current) =
    Icon(painterResource(id), contentDescription = null, tint = tint)

@Composable
internal fun Heading(title: String) {
    Text(
        title,
        inset.padding(top = 14.dp, bottom = 6.dp, start = 4.dp).semantics { heading() },
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
internal fun Notice(text: String) {
    Text(
        text,
        inset.padding(vertical = 8.dp, horizontal = 4.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
internal fun ErrorBanner(text: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite },
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(painterResource(R.drawable.warning), contentDescription = null, modifier = Modifier.size(18.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
internal fun StatusPill(
    text: String,
    containerColor: Color = MaterialTheme.colorScheme.secondaryContainer,
    contentColor: Color = MaterialTheme.colorScheme.onSecondaryContainer,
    iconRes: Int? = null,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor,
    ) {
        Row(
            Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (iconRes != null) {
                Icon(painterResource(iconRes), contentDescription = null, modifier = Modifier.size(14.dp))
            }
            Text(text, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun PriorityBadge(priority: Priority?, spoken: String, modifier: Modifier = Modifier) {
    val (bg, fg) = when (priority) {
        Priority.HIGH -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
        Priority.MEDIUM -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        Priority.LOW, null -> MaterialTheme.colorScheme.surfaceContainerHigh to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        modifier = modifier.semantics { contentDescription = spoken },
        shape = RoundedCornerShape(8.dp),
        color = bg,
        contentColor = fg,
    ) {
        Text(
            priority?.token ?: "—",
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
internal fun SectionCard(
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = containerColor,
    ) {
        Column(content = content)
    }
}

@Composable
internal fun EmptyState(
    iconRes: Int,
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 36.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Surface(
            modifier = Modifier.size(56.dp),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(painterResource(iconRes), contentDescription = null, modifier = Modifier.size(26.dp))
            }
        }
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        if (!subtitle.isNullOrEmpty()) {
            Text(
                subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ScreenTopBar(
    title: String,
    enabled: Boolean,
    close: Boolean = false,
    actions: @Composable () -> Unit = {},
    back: () -> Unit,
) {
    TopAppBar(
        title = {
            Text(
                title,
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        navigationIcon = {
            IconButton(back, enabled = enabled) {
                Icon(
                    painterResource(if (close) R.drawable.close else R.drawable.back),
                    stringResource(if (close) R.string.action_close else R.string.action_back),
                )
            }
        },
        actions = { actions() },
        windowInsets = WindowInsets(0),
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface,
            scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    )
}

@Composable
internal fun BoxScope.CreateFab(label: String, action: () -> Unit) {
    ExtendedFloatingActionButton(
        onClick = action,
        modifier = Modifier.align(Alignment.BottomEnd).aboveBar().padding(16.dp).semantics { contentDescription = label },
        shape = RoundedCornerShape(18.dp),
        containerColor = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        icon = { AppIcon(R.drawable.plus) },
        text = { Text(label) },
    )
}

/** A menu in a title bar, so that a deletion always takes two steps before its question. */
@Composable
internal fun CardMenu(label: String, enabled: Boolean, reveal: () -> Unit, removable: Boolean = true, delete: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton({ open = true }, enabled = enabled) { Icon(painterResource(R.drawable.more), stringResource(R.string.action_actions)) }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem({ Text(stringResource(R.string.action_reveal_in_files)) }, {
                open = false
                reveal()
            }, leadingIcon = { AppIcon(R.drawable.folder) })
            DropdownMenuItem({ Text(label) }, {
                open = false
                delete()
            }, enabled = removable, leadingIcon = { AppIcon(R.drawable.trash) })
        }
    }
}

@Composable
internal fun Options(labels: List<String>, index: Int, enabled: Boolean, select: (Int) -> Unit) {
    if (LocalDensity.current.fontScale > 1.3f) {
        labels.forEachIndexed { i, label ->
            FilterChip(index == i, { select(i) }, { Text(label) }, Modifier.fillMaxWidth(), enabled)
        }
    } else SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        labels.forEachIndexed { i, label ->
            SegmentedButton(index == i, { select(i) }, SegmentedButtonDefaults.itemShape(i, labels.size),
                enabled = enabled) { Text(label) }
        }
    }
}

@Composable
internal fun ConfirmLeave(text: String, stay: () -> Unit, leave: () -> Unit) {
    AlertDialog(onDismissRequest = stay, title = { Text(stringResource(R.string.confirm_leave_title)) },
        text = { Text(text) },
        confirmButton = { TextButton(leave) { Text(stringResource(R.string.action_close)) } },
        dismissButton = { TextButton(stay) { Text(stringResource(R.string.confirm_leave_stay)) } })
}
