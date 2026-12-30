package com.ifyou.axonory.designsystem

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp

/** One choice out of a few. In large letters the choices stand one under another. */
@Composable
public fun Options(
    labels: List<String>,
    index: Int,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    /** What the choices are, for TalkBack. */
    role: Role = Role.RadioButton,
    /** The choices lie on the ground. A sheet has the colour of a card, so there they need another one. */
    color: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    selectedIcon: (@Composable () -> Unit)? = null,
    select: (Int) -> Unit,
) {
    val outer = MaterialTheme.shapes.large.topStart
    val joint = MaterialTheme.shapes.extraSmall.topStart
    val stacked = LocalDensity.current.fontScale > 1.3f && role != Role.Tab
    val choice = @Composable { i: Int, itemModifier: Modifier ->
        val chosen = i == index
        val start = if (chosen || i == 0) outer else joint
        val end = if (chosen || i == labels.lastIndex) outer else joint
        Surface(
            selected = chosen,
            onClick = { select(i) },
            modifier = itemModifier.heightIn(min = 48.dp).semantics { this.role = role },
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
                if (chosen && role != Role.Tab) selectedIcon?.invoke()
                Text(labels[i], fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center)
            }
        }
    }
    if (stacked) {
        Column(modifier.fillMaxWidth().selectableGroup(), Arrangement.spacedBy(Space.joint)) {
            labels.indices.forEach { choice(it, Modifier.fillMaxWidth()) }
        }
    } else {
        Row(modifier.fillMaxWidth().height(IntrinsicSize.Min).selectableGroup(), Arrangement.spacedBy(Space.joint)) {
            labels.indices.forEach { choice(it, Modifier.weight(1f).fillMaxHeight()) }
        }
    }
}

/** A row that scrolls gives no width, and without one a pill would write its letters below each other. */
private val PILL = 320.dp

/** A small choice that stands in a row with others. It is filled, so it needs no border. */
@Composable
public fun Pill(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    weight: FontWeight? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Surface(onClick, modifier.widthIn(max = PILL).semantics { role = Role.Button }, enabled, CircleShape, color, contentColor) {
        Row(
            Modifier.heightIn(min = 40.dp).padding(horizontal = 14.dp, vertical = Space.xs).alpha(if (enabled) 1f else DISABLED),
            Arrangement.spacedBy(Space.s),
            Alignment.CenterVertically,
        ) {
            leading?.invoke()
            Text(text, Modifier.weight(1f, fill = false), fontWeight = weight, style = MaterialTheme.typography.labelLarge)
            trailing?.invoke()
        }
    }
}

/** A pill that is on or off. */
@Composable
public fun ChoicePill(
    text: String,
    chosen: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
): Unit = Pill(
    text,
    onClick,
    modifier,
    // A filter is not one of the rows below it, so it has not their colour.
    color = with(MaterialTheme.colorScheme) { if (chosen) secondaryContainer else surfaceContainerHigh },
    contentColor = with(MaterialTheme.colorScheme) { if (chosen) onSecondaryContainer else onSurface },
    trailing = trailing,
)

/** The dimming of Material for what cannot be used now. */
private const val DISABLED = 0.38f

@Preview(name = "Light", showBackground = true)
@Preview(name = "Dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
internal fun ControlsPreview() {
    AxonoryTheme {
        Surface {
            Column(Modifier.padding(Space.l), verticalArrangement = Arrangement.spacedBy(Space.m)) {
                Options(listOf("Task", "Note"), index = 0, enabled = true) {}
                Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                    Pill("Open", {})
                    ChoicePill("Status", chosen = true, onClick = {})
                    ChoicePill("Priority", chosen = false, onClick = {})
                }
            }
        }
    }
}
