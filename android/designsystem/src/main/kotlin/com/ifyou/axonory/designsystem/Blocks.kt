package com.ifyou.axonory.designsystem

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The outer corners of a block belong to its first and last rows. Between the rows the corners are small. */
@Composable
@ReadOnlyComposable
internal fun blockShape(index: Int, count: Int): Shape {
    val outer = MaterialTheme.shapes.large.topStart
    val joint: CornerSize = MaterialTheme.shapes.extraSmall.topStart
    val top = if (index == 0) outer else joint
    val bottom = if (index == count - 1) outer else joint
    return MaterialTheme.shapes.large.copy(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}

/**
 * One row of a list that reads as a single block. The list puts [Space.joint] between its rows.
 * Without [onClick] the row is not a target. A row with targets of its own inside gives them a smaller [padding].
 */
@Composable
public fun BlockRow(
    index: Int,
    count: Int,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    color: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    padding: PaddingValues = PaddingValues(horizontal = Space.l, vertical = 14.dp),
    spacing: Dp = Space.m,
    content: @Composable RowScope.() -> Unit,
) {
    val shape = blockShape(index, count)
    val row = @Composable {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(padding),
            horizontalArrangement = Arrangement.spacedBy(spacing),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
    if (onClick == null) {
        Surface(modifier.fillMaxWidth(), shape, color, content = row)
    } else {
        Surface(onClick, modifier.fillMaxWidth(), enabled, shape, color, content = row)
    }
}

/** A card with content of its own: a text, a form or the first step. */
@Composable
public fun Panel(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    spacing: Arrangement.Vertical = Arrangement.spacedBy(Space.s),
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(modifier.fillMaxWidth(), MaterialTheme.shapes.large, color, contentColor) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = Space.l), spacing, content = content)
    }
}

private val PLATE = 44.dp

/** The plate under the icon of a folder or a file. */
@Composable
public fun IconPlate(accent: Boolean, modifier: Modifier = Modifier, icon: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier.size(PLATE),
        PlateShape,
        if (accent) colors.primaryContainer else colors.surfaceContainerHigh,
        if (accent) colors.onPrimaryContainer else colors.onSurfaceVariant,
    ) { Box(contentAlignment = Alignment.Center) { icon() } }
}

/**
 * The plate of a project: the first letter of its [name] on the tint that its [key] chooses.
 * The name always stands next to it, so a screen reader skips the letter, and large text leaves its size alone.
 */
@Composable
public fun ProjectPlate(name: String, key: Int, modifier: Modifier = Modifier, size: Dp = PLATE) {
    val tints = MaterialTheme.projectTints
    val tint = tints[key.mod(tints.size)]
    // A corner of a third of the side, as on a plate of the usual size.
    val shape = if (size == PLATE) PlateShape else RoundedCornerShape(size * 0.32f)
    Surface(modifier.size(size).clearAndSetSemantics {}, shape, tint.container, tint.onContainer) {
        Box(contentAlignment = Alignment.Center) {
            val letter = with(LocalDensity.current) { (size * 0.45f).toSp() }
            Text(initial(name), style = MaterialTheme.typography.titleLarge.copy(fontSize = letter, lineHeight = letter))
        }
    }
}

/** A symbol outside the basic plane takes two chars and must not be torn apart. */
internal fun initial(name: String): String {
    val text = name.trim()
    return if (text.isEmpty()) "" else text.substring(0, text.offsetByCodePoints(0, 1)).uppercase()
}

@Preview(name = "Light", showBackground = true)
@Preview(name = "Dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
internal fun DesignSystemBlocksPreview() {
    AxonoryTheme {
        Surface {
            Column(Modifier.padding(Space.l), verticalArrangement = Arrangement.spacedBy(Space.m)) {
                Panel {
                    Text("Panel", style = MaterialTheme.typography.titleMedium)
                    Text("Semantic surface with elevated contrast", style = MaterialTheme.typography.bodySmall)
                }
                Column(verticalArrangement = Arrangement.spacedBy(Space.joint)) {
                    BlockRow(0, 2, onClick = {}) {
                        ProjectPlate("Forest", key = 0)
                        Text("Forest", style = MaterialTheme.typography.titleMedium)
                    }
                    BlockRow(1, 2, onClick = {}) {
                        IconPlate(accent = false) { Text("N") }
                        Text("Garden", style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
    }
}
