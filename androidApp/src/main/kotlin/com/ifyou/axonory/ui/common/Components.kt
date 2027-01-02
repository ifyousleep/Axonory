package com.ifyou.axonory.ui.common

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Bar
import com.ifyou.axonory.designsystem.ProjectPlate
import com.ifyou.axonory.designsystem.ProjectTone
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.aboveBar
import com.ifyou.axonory.designsystem.attention
import com.ifyou.axonory.designsystem.bar
import com.ifyou.axonory.designsystem.mainAction
import com.ifyou.axonory.designsystem.outdented
import com.ifyou.axonory.designsystem.overlay
import com.ifyou.axonory.designsystem.path
import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.presentation.ProjectShade
import com.ifyou.axonory.presentation.projectInitial
import com.ifyou.axonory.presentation.projectShade
import com.ifyou.axonory.designsystem.ChoicePill as DesignChoicePill
import com.ifyou.axonory.designsystem.Options as DesignOptions
import com.ifyou.axonory.designsystem.Pill as DesignPill

internal val inset = Modifier.padding(horizontal = Space.l)

/** The end of a list under a floating button, so that the button never covers the last row. */
internal val BEHIND_FAB = 136.dp

@Composable
internal fun AppIcon(id: Int, tint: Color = LocalContentColor.current) = Icon(painterResource(id), contentDescription = null, tint = tint)

/** A row that leads further. */
@Composable
internal fun Chevron() = Icon(painterResource(R.drawable.next), null, Modifier.size(20.dp), MaterialTheme.colorScheme.outline)

/** The name of a group above its rows. */
@Composable
internal fun Heading(title: String, modifier: Modifier = Modifier) =
    Caption(title, modifier.then(inset).padding(top = Space.l, bottom = Space.s))

/** The same name inside a form, which has its own margins. */
@Composable
internal fun Caption(title: String, modifier: Modifier = Modifier) = Text(
    title,
    modifier.semantics { heading() },
    style = MaterialTheme.typography.labelLarge,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
)

/** A quiet sentence about the rows next to it. */
@Composable
internal fun Notice(text: String, modifier: Modifier = inset.padding(vertical = Space.s)) = Text(
    text,
    modifier,
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
)

/** How serious a message is. A text without a known cause asks for attention, only a known failure is a danger. */
internal enum class Tone(@param:DrawableRes val sign: Int) {
    GOOD(R.drawable.done),
    ATTENTION(R.drawable.warning),
    DANGER(R.drawable.warning),
}

internal val Tone.container: Color
    @Composable @ReadOnlyComposable
    get() = when (this) {
        Tone.GOOD -> MaterialTheme.colorScheme.surfaceContainerHigh
        Tone.ATTENTION -> MaterialTheme.attention.container
        Tone.DANGER -> MaterialTheme.colorScheme.errorContainer
    }

internal val Tone.content: Color
    @Composable @ReadOnlyComposable
    get() = when (this) {
        Tone.GOOD -> MaterialTheme.colorScheme.onSurface
        Tone.ATTENTION -> MaterialTheme.attention.onContainer
        Tone.DANGER -> MaterialTheme.colorScheme.onErrorContainer
    }

/** A message above the content that it is about. TalkBack reads it when it appears. */
@Composable
internal fun Banner(text: String, modifier: Modifier = Modifier, tone: Tone = Tone.ATTENTION) {
    Banner(modifier, tone) { Text(text, style = MaterialTheme.typography.bodyMedium) }
}

@Composable
internal fun Banner(modifier: Modifier, tone: Tone, content: @Composable () -> Unit) {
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
            Icon(painterResource(tone.sign), contentDescription = null, modifier = Modifier.size(20.dp))
            content()
        }
    }
}

/** What the window has to say, above a page. A long text scrolls and does not push the page away. */
@Composable
internal fun MessageBanner(message: String, tone: Tone = Tone.ATTENTION) {
    if (message.isEmpty()) return
    Box(Modifier.fillMaxWidth().heightIn(max = 112.dp).verticalScroll(rememberScrollState())) {
        Banner(message, inset.padding(vertical = Space.s), tone)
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
    // P0 is the strong tone of P1, so the two differ at a glance and nothing looks like a failure.
    val (bg, fg) = when (priority) {
        Priority.URGENT -> MaterialTheme.attention.strong to MaterialTheme.attention.onStrong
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
    Column(inset.padding(top = Space.xs, bottom = Space.l), Arrangement.spacedBy(Space.xs)) {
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
    titleColor: Color = Color.Unspecified,
    badge: @Composable () -> Unit = {},
) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, color = titleColor, style = MaterialTheme.typography.titleMedium, maxLines = lines, overflow = TextOverflow.Ellipsis)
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
        content(Modifier.widthIn(max = 420.dp).fillMaxWidth().heightIn(min = 56.dp))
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
            shape = MaterialTheme.shapes.medium,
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

/** The bar of a page. Its name stands there when the page has no larger title of its own, or once that one has scrolled away. */
@Composable
internal fun ScreenTopBar(
    title: String,
    enabled: Boolean,
    close: Boolean = false,
    /** False above a page that has a title of its own. */
    heading: Boolean = true,
    wrapTitle: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
    back: () -> Unit,
) = Bar(leading = { BackButton(enabled, close, back) }, actions = actions) {
    Text(
        title,
        modifier = if (heading) Modifier.semantics { heading() } else Modifier,
        style = MaterialTheme.typography.bar,
        maxLines = if (wrapTitle) Int.MAX_VALUE else 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** The way out of a page. A page that was opened to fill something in is closed. */
@Composable
internal fun BackButton(enabled: Boolean, close: Boolean = false, back: () -> Unit) = BarButton(
    if (close) R.drawable.close else R.drawable.back,
    stringResource(if (close) R.string.action_close else R.string.action_back),
    enabled,
    MaterialTheme.colorScheme.onSurface,
    back,
)

/** An action in a bar. All of them are quiet, and only a new thought has a plate. */
@Composable
internal fun BarButton(
    icon: Int,
    label: String?,
    enabled: Boolean,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    onClick: () -> Unit,
) = IconButton(onClick, enabled = enabled, colors = IconButtonDefaults.iconButtonColors(contentColor = tint)) {
    Icon(painterResource(icon), label)
}

/** The main action of a page. It has the same colours everywhere, on a floating button too. */
@Composable
internal fun MainButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) = with(MaterialTheme.mainAction) {
    Button(
        onClick,
        modifier,
        enabled,
        colors = ButtonDefaults.buttonColors(containerColor = container, contentColor = this.content),
        content = content,
    )
}

@Composable
internal fun BoxScope.CreateFab(label: String, icon: Int = R.drawable.plus, enabled: Boolean = true, action: () -> Unit) {
    val color = MaterialTheme.mainAction.container.copy(alpha = if (enabled) 1f else DISABLED)
    val content = MaterialTheme.mainAction.content.copy(alpha = if (enabled) 1f else DISABLED)
    Surface(
        onClick = action,
        modifier = Modifier.align(Alignment.BottomEnd).aboveBar().padding(Space.l).heightIn(min = 64.dp)
            .semantics {
                role = Role.Button
                contentDescription = label
            },
        enabled = enabled,
        shape = MaterialTheme.shapes.large,
        color = color,
        contentColor = content,
        shadowElevation = if (enabled) 6.dp else 0.dp,
    ) {
        Row(
            Modifier.padding(horizontal = 20.dp),
            Arrangement.spacedBy(Space.s),
            Alignment.CenterVertically,
        ) {
            AppIcon(icon)
            ButtonText(label)
        }
    }
}

private const val DISABLED = 0.38f

/** A menu in a title bar, so that a deletion always takes two steps before its question. */
@Composable
internal fun CardMenu(
    label: String,
    enabled: Boolean,
    reveal: () -> Unit,
    removable: Boolean = true,
    edit: (() -> Unit)? = null,
    /** When it was written and where its file is, for those who look for it. */
    note: KnowledgeNote? = null,
    delete: () -> Unit,
) = MoreMenu(stringResource(R.string.action_actions), enabled) {
    if (edit != null) entry(R.drawable.write, stringResource(R.string.action_open_file), action = edit)
    entry(R.drawable.folder, stringResource(R.string.action_reveal_in_files), action = reveal)
    entry(R.drawable.trash, label, removable, delete)
    if (note != null) {
        DateLines(note)
        PathLine(note.path)
    }
}

/** The rows of an open menu. Each has a sign, and a choice closes the menu. */
internal class MenuScope(private val close: () -> Unit) {
    @Composable
    fun entry(icon: Int, label: String, enabled: Boolean = true, action: () -> Unit) = DropdownMenuItem(
        { Text(label, style = MaterialTheme.typography.bodyLarge) },
        {
            close()
            action()
        },
        leadingIcon = { AppIcon(icon) },
        enabled = enabled,
        contentPadding = PaddingValues(horizontal = Space.l),
    )
}

/** What else can be done with the page. */
@Composable
internal fun MoreMenu(label: String, enabled: Boolean, content: @Composable MenuScope.() -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        BarButton(R.drawable.more, label, enabled) { open = true }
        Menu(open, { open = false }, content)
    }
}

@Composable
internal fun Menu(open: Boolean, close: () -> Unit, content: @Composable MenuScope.() -> Unit) =
    DropdownMenu(open, close, shape = MaterialTheme.shapes.medium, containerColor = MaterialTheme.overlay.card) {
        MenuScope(close).content()
    }

/** The path of a file at the end of its menu. */
@Composable
internal fun PathLine(path: String) = Text(
    path,
    Modifier.widthIn(max = 280.dp).padding(horizontal = Space.l, vertical = Space.s),
    style = MaterialTheme.typography.path,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
)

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
) = DesignOptions(
    labels,
    index,
    enabled,
    role = role,
    color = color,
    selectedIcon = { Icon(painterResource(R.drawable.check), null, Modifier.size(18.dp)) },
    select = select,
)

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
) = DesignPill(
    text,
    onClick,
    modifier,
    enabled,
    color,
    contentColor,
    weight,
    leading,
    trailing?.let { icon -> { Icon(painterResource(icon), null, Modifier.size(16.dp)) } },
)

/** A pill that is on or off. */
@Composable
internal fun ChoicePill(text: String, chosen: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, trailing: Int? = null) =
    DesignChoicePill(
        text,
        chosen,
        onClick,
        modifier,
        trailing?.let { icon -> { Icon(painterResource(icon), null, Modifier.size(16.dp)) } },
    )

/** The plate of a project in the tint that it has everywhere. */
@Composable
internal fun ProjectPlate(project: String, size: Dp = 44.dp) =
    ProjectPlate(projectInitial(project), projectShade(project).toTone(), size = size)

private fun ProjectShade.toTone() = when (this) {
    ProjectShade.TEAL -> ProjectTone.TEAL
    ProjectShade.PLUM -> ProjectTone.PLUM
    ProjectShade.SKY -> ProjectTone.SKY
    ProjectShade.ROSE -> ProjectTone.ROSE
}

/** A short message above the page, in the shape of the other messages. */
@Composable
internal fun BriefNotice(data: SnackbarData) =
    Snackbar(data, Modifier.padding(horizontal = Space.l, vertical = Space.m), shape = MaterialTheme.shapes.medium)

/** A question in front of the page. What it does is on the right, and a loss that nothing brings back is red. */
@Composable
internal fun Question(
    title: String,
    confirm: String,
    agree: () -> Unit,
    dismiss: String?,
    close: () -> Unit,
    danger: Boolean = false,
    enabled: Boolean = true,
    /** Keeps the window out of screenshots, recordings and the list of recent apps. */
    secret: Boolean = false,
    text: (@Composable () -> Unit)? = null,
) = AlertDialog(
    onDismissRequest = close,
    properties = DialogProperties(securePolicy = if (secret) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit),
    title = { Text(title, style = MaterialTheme.typography.bar) },
    text = text,
    confirmButton = {
        val color = with(MaterialTheme.colorScheme) { if (danger) error else primary }
        TextButton(agree, enabled = enabled, colors = ButtonDefaults.textButtonColors(contentColor = color)) { Text(confirm) }
    },
    dismissButton = dismiss?.let { { TextButton(close) { Text(it) } } },
    containerColor = MaterialTheme.overlay.card,
)

@Composable
internal fun ConfirmLeave(text: String, stay: () -> Unit, leave: () -> Unit) = Question(
    stringResource(R.string.confirm_leave_title),
    stringResource(R.string.action_close),
    leave,
    stringResource(R.string.confirm_leave_stay),
    stay,
) { Text(text) }

@Composable
internal fun AdvancedToggle(expanded: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val description = stringResource(if (expanded) R.string.backlog_expanded else R.string.backlog_collapsed)
    TextButton(
        onClick,
        Modifier.outdented().semantics { stateDescription = description },
        enabled = enabled,
    ) {
        Text(stringResource(R.string.form_advanced))
        Spacer(Modifier.width(Space.xs))
        Icon(
            painterResource(if (expanded) R.drawable.collapse else R.drawable.expand),
            contentDescription = null,
            modifier = Modifier.size(18.dp),
        )
    }
}
