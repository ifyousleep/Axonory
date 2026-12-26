package com.ifyou.axonory.ui.common

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.AxonoryTheme
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.aboveBar
import com.ifyou.axonory.designsystem.attention
import com.ifyou.axonory.designsystem.end
import com.ifyou.axonory.knowledge.Priority

internal val inset = Modifier.padding(horizontal = Space.l)

/** The end of a list under a floating button, so that the button never covers the last row. */
internal val BEHIND_FAB = 104.dp

@Composable
internal fun AppIcon(id: Int, tint: Color = LocalContentColor.current) = Icon(painterResource(id), contentDescription = null, tint = tint)

@Composable
internal fun Heading(title: String) {
    Text(
        title,
        inset.padding(top = Space.l, bottom = Space.s, start = Space.xs).semantics { heading() },
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
internal fun Notice(text: String) {
    Text(
        text,
        inset.padding(vertical = Space.s, horizontal = Space.xs),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** How serious a message is. A text without a known cause asks for attention, only a known failure is a danger. */
internal enum class Tone { ATTENTION, DANGER }

internal val Tone.container: Color
    @Composable @ReadOnlyComposable
    get() =
        if (this == Tone.DANGER) MaterialTheme.colorScheme.errorContainer else MaterialTheme.attention.container

internal val Tone.content: Color
    @Composable @ReadOnlyComposable
    get() =
        if (this == Tone.DANGER) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.attention.onContainer

/** A message above the content that it is about. TalkBack reads it when it appears. */
@Composable
internal fun Banner(text: String, modifier: Modifier = Modifier, tone: Tone = Tone.ATTENTION) {
    Surface(
        modifier = modifier.fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite },
        shape = MaterialTheme.shapes.medium,
        color = tone.container,
        contentColor = tone.content,
    ) {
        Row(
            Modifier.padding(Space.m),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(Space.s),
        ) {
            Icon(painterResource(R.drawable.warning), contentDescription = null, modifier = Modifier.size(20.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** What the window has to say, above a page. A long text scrolls and does not push the page away. */
@Composable
internal fun MessageBanner(message: String) {
    if (message.isEmpty()) return
    Box(Modifier.fillMaxWidth().heightIn(max = 112.dp).verticalScroll(rememberScrollState())) {
        Banner(message, inset.padding(vertical = Space.s))
    }
}

@Composable
internal fun StatusPill(
    text: String,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.secondaryContainer,
    contentColor: Color = MaterialTheme.colorScheme.onSecondaryContainer,
    iconRes: Int? = null,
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
        Priority.HIGH -> MaterialTheme.attention.container to MaterialTheme.attention.onContainer
        Priority.MEDIUM -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        Priority.LOW, null -> MaterialTheme.colorScheme.surfaceContainerHigh to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        modifier = modifier.semantics { contentDescription = spoken },
        shape = MaterialTheme.shapes.small,
        color = bg,
        contentColor = fg,
    ) {
        Text(
            priority?.token ?: "—",
            modifier = Modifier.padding(horizontal = Space.s, vertical = 3.dp),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

/** The name of a page above its list, with the number of rows if it is known. */
@Composable
internal fun PageTitle(value: String, count: Int? = null) {
    Row(
        inset.padding(top = Space.s, bottom = Space.m),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.m),
    ) {
        Text(value, Modifier.weight(1f, fill = false).semantics { heading() }, style = MaterialTheme.typography.headlineLarge)
        if (count != null) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ) {
                Text(count.toString(), Modifier.padding(horizontal = 10.dp, vertical = 2.dp), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/** What a row says: its name and a quiet line below. */
@Composable
internal fun RowScope.RowText(title: String, caption: String?, lines: Int = Int.MAX_VALUE) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, maxLines = lines, overflow = TextOverflow.Ellipsis)
        if (caption != null) Text(caption, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The main action of a form or a card. It stays below the text and above the system bar. */
@Composable
internal fun BottomAction(content: @Composable (Modifier) -> Unit) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Box(Modifier.fillMaxWidth().aboveBar().padding(horizontal = Space.l, vertical = Space.s), Alignment.Center) {
            content(Modifier.widthIn(max = 420.dp).fillMaxWidth().heightIn(min = 48.dp))
        }
    }
}

@Composable
internal fun EmptyState(iconRes: Int, title: String, modifier: Modifier = Modifier, subtitle: String? = null) {
    Column(
        modifier = modifier.fillMaxWidth().padding(Space.xxl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Space.m),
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
    /** False above a page that has a title of its own. */
    heading: Boolean = true,
    actions: @Composable () -> Unit = {},
    back: () -> Unit,
) {
    TopAppBar(
        title = {
            Text(
                title,
                modifier = if (heading) Modifier.semantics { heading() } else Modifier,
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
internal fun BoxScope.CreateFab(label: String, icon: Int = R.drawable.plus, action: () -> Unit) {
    ExtendedFloatingActionButton(
        onClick = action,
        modifier = Modifier.align(Alignment.BottomEnd).aboveBar().padding(Space.l).semantics { contentDescription = label },
        shape = MaterialTheme.shapes.large,
        containerColor = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        icon = { AppIcon(icon) },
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
    } else {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            labels.forEachIndexed { i, label ->
                SegmentedButton(
                    index == i,
                    { select(i) },
                    SegmentedButtonDefaults.itemShape(i, labels.size),
                    enabled = enabled,
                ) { Text(label) }
            }
        }
    }
}

@Composable
internal fun ConfirmLeave(text: String, stay: () -> Unit, leave: () -> Unit) {
    AlertDialog(
        onDismissRequest = stay,
        title = { Text(stringResource(R.string.confirm_leave_title)) },
        text = { Text(text) },
        confirmButton = { TextButton(leave) { Text(stringResource(R.string.action_close)) } },
        dismissButton = { TextButton(stay) { Text(stringResource(R.string.confirm_leave_stay)) } },
    )
}

@Preview(name = "Components Light", showBackground = true)
@Preview(name = "Components Dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun ComponentsPreview() {
    AxonoryTheme {
        Surface {
            Column(Modifier.padding(bottom = Space.l), verticalArrangement = Arrangement.spacedBy(Space.m)) {
                ScreenTopBar("Projects", enabled = true, back = {})
                PageTitle("Inbox", count = 3)
                Banner("File modified on disk", inset, tone = Tone.ATTENTION)
                Banner("Write failed", inset, tone = Tone.DANGER)
                Row(inset, horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                    PriorityBadge(Priority.HIGH, "high priority")
                    PriorityBadge(Priority.MEDIUM, "medium priority")
                    PriorityBadge(Priority.LOW, "low priority")
                    StatusPill("Draft saved", iconRes = R.drawable.write)
                }
                EmptyState(R.drawable.inbox, "Everything is triaged", subtitle = "Capture a new thought here.")
            }
        }
    }
}
