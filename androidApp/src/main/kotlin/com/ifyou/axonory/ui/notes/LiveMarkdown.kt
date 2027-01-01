package com.ifyou.axonory.ui.notes

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.views.MarkdownLink

/** The colours of a page, for what the editor draws. */
private class LiveColors(val quiet: Color, val outline: Color, val line: Color, val ground: Color)

/** The bar of a quote and the ground of code reach into the margin beside the letters. */
private val MARGIN = Space.s

/** A finger may miss the box by as much. More would take the first letter of the words from the cursor. */
private val REACH = Space.s

/** The middle of the small letters above the line that they stand on, and the sizes of the pictures, in letters. */
private const val MIDDLE = 0.34f
private const val DOT = 0.13f
private const val BOX = 1.1f

/**
 * Draws behind the text what a page shows for the signs that are out of the way: bullets, checks, rules, the bar of a quote and
 * the ground of code. A tap on a check goes to [tick] with its place, and the field hears nothing of it.
 */
@Composable
internal fun Modifier.live(
    layout: () -> TextLayoutResult?,
    parts: () -> List<LivePart>,
    size: TextUnit,
    canTick: Boolean,
    webAt: (Int) -> MarkdownLink?,
    follow: (MarkdownLink) -> Unit,
    tick: (Int) -> Unit,
): Modifier {
    val colors = with(MaterialTheme.colorScheme) { LiveColors(onSurfaceVariant, outline, outlineVariant, surfaceContainerHigh) }
    val check = painterResource(R.drawable.check)
    val currentLayout by rememberUpdatedState(layout)
    val currentParts by rememberUpdatedState(parts)
    val currentWeb by rememberUpdatedState(webAt)
    val currentFollow by rememberUpdatedState(follow)
    val currentTick by rememberUpdatedState(tick)
    val ticking by rememberUpdatedState(canTick)
    return drawBehind {
        val text = layout() ?: return@drawBehind
        for (part in parts()) if (part.end <= text.layoutInput.text.length) draw(part, text, size.toPx(), colors, check)
    }.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown()
            val text = currentLayout() ?: return@awaitEachGesture
            val part = currentParts().find {
                val isCheck = it.kind == LiveKind.OPEN || it.kind == LiveKind.DONE
                isCheck && it.end <= text.layoutInput.text.length && text.around(it, REACH.toPx()).contains(down.position)
            }
            if (part != null) {
                if (!ticking) return@awaitEachGesture
                if (awaitLiveTap(down, text.around(part, REACH.toPx())) && ticking) currentTick(part.start)
            } else {
                val at = text.letterAt(down.position) ?: return@awaitEachGesture
                val link = currentWeb(at) ?: return@awaitEachGesture
                val box = text.getBoundingBox(at).inflate(viewConfiguration.touchSlop)
                if (!awaitLiveTap(down, box)) return@awaitEachGesture
                if (currentWeb(at) == link && currentLayout() === text) currentFollow(link)
            }
        }
    }
}

/** getOffsetForPosition rounds to the nearest caret, even far beyond a line. */
private fun TextLayoutResult.letterAt(point: Offset): Int? {
    val caret = getOffsetForPosition(point)
    return (caret - 1..caret).firstOrNull { it in layoutInput.text.indices && getBoundingBox(it).contains(point) }
}

/**
 * Waits for release without consuming down, so parent scrolling can take over on a drag.
 * Returns true only for a short tap that ends inside [box].
 */
private suspend fun AwaitPointerEventScope.awaitLiveTap(down: PointerInputChange, box: Rect): Boolean {
    val slop = viewConfiguration.touchSlop
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Main)
        val change = event.changes.firstOrNull { it.id == down.id } ?: return false
        if (change.isConsumed || change.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis) return false
        val inside = box.contains(change.position) && (change.position - down.position).getDistance() <= slop
        if (!change.pressed) {
            if (inside) change.consume()
            return inside
        }
        if (!inside) return false
    }
}

/** From side to side of the letters, as high as their line. */
private fun TextLayoutResult.around(part: LivePart, more: Float = 0f): Rect {
    val line = getLineForOffset(part.start)
    val ends = listOf(getHorizontalPosition(part.start, true), getHorizontalPosition(part.end, true))
    return Rect(ends.min() - more, getLineTop(line), ends.max() + more, getLineBottom(line))
}

private fun DrawScope.draw(part: LivePart, text: TextLayoutResult, letter: Float, colors: LiveColors, check: Painter) {
    val margin = MARGIN.toPx()
    val line = text.getLineForOffset(part.start)
    val top = text.getLineTop(line)
    val height by lazy { text.getLineBottom(text.getLineForOffset(part.end)) - top }
    val center by lazy { Offset(text.around(part).center.x, text.getLineBaseline(line) - letter * MIDDLE) }
    when (part.kind) {
        LiveKind.PLATE ->
            drawRoundRect(colors.ground, Offset(-margin, top), Size(size.width + 2 * margin, height), CornerRadius(margin))

        LiveKind.BAR -> drawRect(colors.line, Offset(-margin, top), Size(3.dp.toPx(), height))

        LiveKind.DOT -> drawCircle(colors.quiet, letter * DOT, center)

        LiveKind.RULE -> drawLine(colors.line, Offset(0f, center.y), Offset(size.width, center.y), 1.dp.toPx())

        LiveKind.OPEN, LiveKind.DONE -> box(part.kind == LiveKind.DONE, center, letter * BOX, colors, check)
    }
}

/** The same box as on a page, as large as the letters. */
private fun DrawScope.box(done: Boolean, center: Offset, side: Float, colors: LiveColors, check: Painter) {
    val stroke = 1.5.dp.toPx()
    val inset = if (done) 0f else stroke / 2
    val corner = center - Offset(side / 2, side / 2)
    val place = Size(side - 2 * inset, side - 2 * inset)
    val style = if (done) Fill else Stroke(stroke)
    drawRoundRect(
        if (done) colors.ground else colors.outline,
        corner + Offset(inset, inset),
        place,
        CornerRadius(side * 0.28f),
        style,
    )
    if (!done) return
    val sign = side * 0.72f
    translate(center.x - sign / 2, center.y - sign / 2) {
        with(check) { draw(Size(sign, sign), colorFilter = ColorFilter.tint(colors.quiet)) }
    }
}
