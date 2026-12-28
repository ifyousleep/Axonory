package com.ifyou.axonory.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarData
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.ProjectPlate
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.aboveBar
import com.ifyou.axonory.designsystem.attention
import com.ifyou.axonory.designsystem.projectTints
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.views.projectShade

internal val inset = Modifier.padding(horizontal = Space.l)

/** The end of a list under a floating button, so that the button never covers the last row. */
internal val BEHIND_FAB = 120.dp

@Composable
internal fun AppIcon(id: Int, tint: Color = LocalContentColor.current) = Icon(painterResource(id), contentDescription = null, tint = tint)

/** A row that leads further. */
@Composable
internal fun Chevron() = Icon(painterResource(R.drawable.next), null, Modifier.size(20.dp), MaterialTheme.colorScheme.outline)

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
    if (priority == null) {
        // Nothing has been said, so the place of the badge stays quiet.
        Icon(painterResource(R.drawable.flag), spoken, modifier.size(20.dp), MaterialTheme.colorScheme.outline)
        return
    }
    val (bg, fg) = when (priority) {
        Priority.HIGH -> MaterialTheme.attention.container to MaterialTheme.attention.onContainer
        Priority.MEDIUM -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        Priority.LOW -> MaterialTheme.colorScheme.surfaceContainerHigh to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        modifier = modifier.semantics { contentDescription = spoken },
        shape = MaterialTheme.shapes.small,
        color = bg,
        contentColor = fg,
    ) {
        Text(
            priority.token,
            modifier = Modifier.padding(horizontal = Space.s, vertical = 3.dp),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

/** The name of a page above its list, with what the list comes to. */
@Composable
internal fun PageTitle(value: String, summary: String? = null) {
    Column(inset.padding(start = Space.xs, end = Space.xs, top = Space.s, bottom = Space.l), Arrangement.spacedBy(Space.xs)) {
        Text(value, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineLarge)
        if (summary != null) {
            Text(summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** What a row says: its name and a quiet line below. */
@Composable
internal fun RowScope.RowText(
    title: String,
    caption: String?,
    lines: Int = Int.MAX_VALUE,
    weight: FontWeight? = null,
    badge: @Composable () -> Unit = {},
) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, fontWeight = weight, style = MaterialTheme.typography.titleMedium, maxLines = lines, overflow = TextOverflow.Ellipsis)
        if (caption != null) Text(caption, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        badge()
    }
}

/** The words on a large button. */
@Composable
internal fun ButtonText(text: String) = Text(text, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)

/** The main action of a form or a card. It stays below the text and above the system bar. */
@Composable
internal fun BottomAction(content: @Composable (Modifier) -> Unit) {
    Box(Modifier.fillMaxWidth().aboveBar().padding(horizontal = Space.l, vertical = Space.m), Alignment.Center) {
        content(Modifier.widthIn(max = 420.dp).fillMaxWidth().heightIn(min = 60.dp))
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
        modifier = Modifier.align(Alignment.BottomEnd).aboveBar().padding(Space.l).heightIn(min = 64.dp)
            .semantics { contentDescription = label },
        shape = MaterialTheme.shapes.large,
        containerColor = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        icon = { AppIcon(icon) },
        text = { ButtonText(label) },
    )
}

/** A menu in a title bar, so that a deletion always takes two steps before its question. */
@Composable
internal fun CardMenu(
    label: String,
    enabled: Boolean,
    reveal: () -> Unit,
    removable: Boolean = true,
    edit: (() -> Unit)? = null,
    delete: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton({ open = true }, enabled = enabled) { Icon(painterResource(R.drawable.more), stringResource(R.string.action_actions)) }
        DropdownMenu(open, { open = false }, shape = MaterialTheme.shapes.medium) {
            if (edit != null) {
                DropdownMenuItem({ Text(stringResource(R.string.action_open_file)) }, {
                    open = false
                    edit()
                }, leadingIcon = { AppIcon(R.drawable.write) })
            }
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

/** One choice out of a few. In large letters the choices stand one under another. */
@Composable
internal fun Options(
    labels: List<String>,
    index: Int,
    enabled: Boolean,
    /** What the choices are, for TalkBack. */
    role: Role = Role.RadioButton,
    /** The choices lie on the ground. A sheet has the colour of a card, so there they need another one. */
    color: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    select: (Int) -> Unit,
) {
    val outer = MaterialTheme.shapes.large.topStart
    val joint = MaterialTheme.shapes.extraSmall.topStart
    val stacked = LocalDensity.current.fontScale > 1.3f && role != Role.Tab
    val choice = @Composable { i: Int, modifier: Modifier ->
        val chosen = i == index
        val start = if (chosen || i == 0) outer else joint
        val end = if (chosen || i == labels.lastIndex) outer else joint
        Surface(
            selected = chosen,
            onClick = { select(i) },
            modifier = modifier.heightIn(min = 48.dp).semantics { this.role = role },
            enabled = enabled,
            shape = MaterialTheme.shapes.large.copy(
                topStart = start,
                topEnd = if (stacked) start else end,
                bottomStart = if (stacked) end else start,
                bottomEnd = end,
            ),
            color = if (chosen) MaterialTheme.colorScheme.secondaryContainer else color,
            contentColor = with(MaterialTheme.colorScheme) { if (chosen) onSecondaryContainer else onSurface },
        ) {
            Row(
                Modifier.padding(horizontal = Space.s, vertical = Space.m).alpha(if (enabled) 1f else DISABLED),
                Arrangement.spacedBy(Space.xs, Alignment.CenterHorizontally),
                Alignment.CenterVertically,
            ) {
                // Tabs are told apart by what lies below them.
                if (chosen && role != Role.Tab) Icon(painterResource(R.drawable.check), null, Modifier.size(18.dp))
                Text(labels[i], fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center)
            }
        }
    }
    if (stacked) {
        Column(Modifier.fillMaxWidth().selectableGroup(), Arrangement.spacedBy(Space.joint)) {
            labels.indices.forEach { choice(it, Modifier.fillMaxWidth()) }
        }
    } else {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).selectableGroup(), Arrangement.spacedBy(Space.joint)) {
            labels.indices.forEach { choice(it, Modifier.weight(1f).fillMaxHeight()) }
        }
    }
}

/** The dimming of Material for what cannot be used now. */
private const val DISABLED = 0.38f

/** A small choice that stands in a row with others. It is filled, so it needs no border. */
@Composable
internal fun Pill(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    weight: FontWeight? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: Int? = null,
) {
    Surface(onClick, modifier.semantics { role = Role.Button }, enabled, CircleShape, color, contentColor) {
        Row(
            Modifier.heightIn(min = 40.dp).padding(horizontal = 14.dp, vertical = Space.xs).alpha(if (enabled) 1f else DISABLED),
            Arrangement.spacedBy(Space.s),
            Alignment.CenterVertically,
        ) {
            leading?.invoke()
            Text(text, Modifier.weight(1f, fill = false), fontWeight = weight, style = MaterialTheme.typography.labelLarge)
            if (trailing != null) Icon(painterResource(trailing), null, Modifier.size(16.dp))
        }
    }
}

/** A pill that is on or off. */
@Composable
internal fun ChoicePill(text: String, chosen: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, trailing: Int? = null) = Pill(
    text,
    onClick,
    modifier,
    // A filter is not one of the rows below it, so it has not their colour.
    color = with(MaterialTheme.colorScheme) { if (chosen) secondaryContainer else surfaceContainerHigh },
    contentColor = with(MaterialTheme.colorScheme) { if (chosen) onSecondaryContainer else onSurface },
    trailing = trailing,
)

/** The plate of a project in the tint that it has everywhere. */
@Composable
internal fun ProjectPlate(project: String, size: Dp = 44.dp) =
    ProjectPlate(project, projectShade(project, MaterialTheme.projectTints.size), size = size)

/** A short message above the page, in the shape of the other messages. */
@Composable
internal fun BriefNotice(data: SnackbarData) = Snackbar(data, shape = MaterialTheme.shapes.medium)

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
