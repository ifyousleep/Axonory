package com.ifyou.axonory.designsystem

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/** The middle of the first target in a row with a padding of [Space.xs]. */
private val NODE_CENTER = 28.dp

/** A glyph of 24 and a little air around it, so that the line never runs into an open circle. */
private val NODE_GAP = 14.dp
private val LINE = 2.dp
private const val FAINT = 0.3f

/**
 * The line that joins the nodes of one block, drawn over a [BlockRow] with a node of 48 at its start.
 * A row draws its own half [above] the node, and [below] it the half that crosses the joint to the next row.
 * It only decorates: the order of the rows says the same.
 */
@Composable
public fun Modifier.axonLine(above: Boolean, below: Boolean): Modifier {
    // Faint accent, so that it is seen on a card and on a chosen row alike.
    val color = MaterialTheme.colorScheme.primary.copy(alpha = FAINT)
    return drawWithContent {
        drawContent()
        val start = NODE_CENTER.toPx()
        val x = if (layoutDirection == LayoutDirection.Ltr) start else size.width - start
        val node = size.height / 2
        val gap = NODE_GAP.toPx()
        val width = LINE.toPx()
        if (above) drawLine(color, Offset(x, 0f), Offset(x, node - gap), width, StrokeCap.Butt)
        if (below) drawLine(color, Offset(x, node + gap), Offset(x, size.height + Space.joint.toPx()), width, StrokeCap.Butt)
    }
}

/** The node of the task in progress: the impulse on its way along the line. The words next to it name the status. */
@Composable
public fun ImpulseNode(modifier: Modifier = Modifier) {
    val impulse = MaterialTheme.impulse
    Spacer(
        modifier.size(24.dp).drawBehind {
            val unit = size.minDimension / 24
            drawCircle(impulse.plate, 10 * unit)
            drawCircle(impulse.dot, 4 * unit)
        },
    )
}
