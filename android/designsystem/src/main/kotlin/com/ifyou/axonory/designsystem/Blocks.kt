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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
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
    padding: PaddingValues = PaddingValues(horizontal = Space.l, vertical = Space.m),
    spacing: Dp = Space.m,
    content: @Composable RowScope.() -> Unit,
) {
    val shape = blockShape(index, count)
    val row = @Composable {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(padding),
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
        Column(Modifier.padding(Space.l), spacing, content = content)
    }
}

/** The plate under the icon of a project, a folder or a file. */
@Composable
public fun IconPlate(accent: Boolean, modifier: Modifier = Modifier, icon: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier.size(40.dp),
        MaterialTheme.shapes.medium,
        if (accent) colors.primaryContainer else colors.surfaceContainerHigh,
        if (accent) colors.onPrimaryContainer else colors.onSurfaceVariant,
    ) { Box(contentAlignment = Alignment.Center) { icon() } }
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
                        IconPlate(accent = true) { Text("P") }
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
