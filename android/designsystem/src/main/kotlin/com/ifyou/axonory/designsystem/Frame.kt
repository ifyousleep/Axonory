package com.ifyou.axonory.designsystem

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp

/**
 * The bar at the top of every page: the way back, what the page is about and its actions.
 * All pages share its height and its margins, so nothing jumps between them, and a sign of 24 at either end stands on the edge of the cards.
 * A [low] window gives it less height.
 */
@Composable
public fun Bar(
    modifier: Modifier = Modifier,
    low: Boolean = false,
    leading: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable () -> Unit,
) {
    Row(
        modifier.fillMaxWidth().heightIn(min = if (low) 48.dp else 64.dp).padding(horizontal = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading?.invoke()
        Box(Modifier.weight(1f).padding(horizontal = Space.xs), Alignment.CenterStart) { content() }
        actions()
    }
}

/** A button of words has a margin inside. This puts its words on the edge that the text around it has. */
public fun Modifier.outdented(): Modifier = offset(x = -Space.m)

/** What lies over a page: a sheet, a menu or a question. [card] is for the rows on the [ground]. */
@Immutable
public data class Overlay(val ground: Color, val card: Color)

/** In the dark a shadow is not seen, so what lies higher is lighter. */
public val MaterialTheme.overlay: Overlay
    @Composable @ReadOnlyComposable
    get() = with(colorScheme) {
        if (surface.luminance() < 0.5f) {
            Overlay(surfaceContainerLow, surfaceContainerHigh)
        } else {
            Overlay(surface, surfaceContainerLow)
        }
    }
