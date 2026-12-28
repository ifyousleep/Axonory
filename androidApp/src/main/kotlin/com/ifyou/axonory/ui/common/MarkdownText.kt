package com.ifyou.axonory.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.path
import com.ifyou.axonory.designsystem.reading
import com.ifyou.axonory.presentation.MarkdownBlock
import com.ifyou.axonory.presentation.MarkdownKind
import com.ifyou.axonory.presentation.MarkdownRun
import com.ifyou.axonory.presentation.markdown

private val LIST_KINDS = setOf(MarkdownKind.BULLET, MarkdownKind.NUMBER, MarkdownKind.CHECK)

private fun gapBefore(previous: MarkdownBlock?, current: MarkdownBlock): Dp = when {
    previous == null -> 0.dp
    current.kind == MarkdownKind.HEADING -> Space.m
    previous.kind == MarkdownKind.HEADING -> Space.xs
    previous.kind in LIST_KINDS && current.kind in LIST_KINDS -> Space.xs
    else -> Space.m
}

/** A text for reading. It is only shown, the file keeps its signs. */
@Composable
internal fun MarkdownText(source: String, modifier: Modifier = Modifier) {
    val blocks = remember(source) { markdown(source) }
    SelectionContainer(modifier) {
        Column {
            blocks.forEachIndexed { index, block ->
                val gap = gapBefore(blocks.getOrNull(index - 1), block)
                MarkdownPart(block, Modifier.padding(top = gap))
            }
        }
    }
}

@Composable
private fun MarkdownPart(block: MarkdownBlock, modifier: Modifier = Modifier) {
    val style = MaterialTheme.typography.reading
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    when (block.kind) {
        MarkdownKind.TEXT -> Text(letters(block.runs), modifier, style = style)

        MarkdownKind.HEADING -> Text(
            letters(block.runs),
            modifier.semantics { heading() },
            style = with(MaterialTheme.typography) { if (block.level < 3) titleLarge else titleMedium },
        )

        MarkdownKind.BULLET -> MarkdownItem(block, modifier) {
            DisableSelection { Text("•", style = style, color = quiet) }
        }

        MarkdownKind.NUMBER -> MarkdownItem(block, modifier) {
            DisableSelection { Text(block.number, style = style, color = quiet) }
        }

        MarkdownKind.CHECK -> MarkdownItem(block, modifier) {
            DisableSelection { MarkdownCheck(block.done) }
        }

        MarkdownKind.QUOTE -> Row(modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(Space.m)) {
            Box(Modifier.width(3.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant, CircleShape))
            Text(letters(block.runs), style = style, color = quiet)
        }

        MarkdownKind.CODE -> Surface(
            modifier.fillMaxWidth(),
            MaterialTheme.shapes.small,
            MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Text(
                block.text,
                Modifier.horizontalScroll(rememberScrollState()).padding(Space.m),
                style = MaterialTheme.typography.path,
                softWrap = false,
            )
        }

        MarkdownKind.RULE -> DisableSelection {
            HorizontalDivider(modifier.padding(vertical = Space.xs), color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

/** It shows the text and is no control. Muted styling distinguishes it from an interactive checkbox. */
@Composable
private fun MarkdownCheck(done: Boolean) {
    val spoken = stringResource(if (done) R.string.status_done else R.string.status_open)
    val colors = MaterialTheme.colorScheme
    val look = if (done) {
        Modifier.background(colors.surfaceContainerHigh, CheckShape)
    } else {
        Modifier.border(1.5.dp, colors.outline, CheckShape)
    }
    Box(Modifier.size(18.dp).then(look).semantics { contentDescription = spoken }, Alignment.Center) {
        if (done) Icon(painterResource(R.drawable.check), null, Modifier.size(13.dp), colors.onSurfaceVariant)
    }
}

private val CheckShape = RoundedCornerShape(5.dp)

@Composable
private fun MarkdownItem(block: MarkdownBlock, modifier: Modifier = Modifier, sign: @Composable () -> Unit) {
    // The sign stands in the middle of the first line, however large the letters are.
    val line = with(LocalDensity.current) { MaterialTheme.typography.reading.lineHeight.toDp() }
    Row(
        modifier.padding(start = Space.l * block.level).semantics(mergeDescendants = true) {},
        Arrangement.spacedBy(if (block.kind == MarkdownKind.CHECK) Space.m else Space.s),
    ) {
        Box(Modifier.widthIn(min = 20.dp).heightIn(min = line), Alignment.Center) { sign() }
        Text(
            letters(block.runs),
            style = MaterialTheme.typography.reading,
            color = with(MaterialTheme.colorScheme) { if (block.done) onSurfaceVariant else onSurface },
        )
    }
}

@Composable
private fun letters(runs: List<MarkdownRun>): AnnotatedString {
    val codeBg = MaterialTheme.colorScheme.surfaceContainerHigh
    val linkBg = MaterialTheme.colorScheme.secondaryContainer
    val linkFg = MaterialTheme.colorScheme.onSecondaryContainer
    return remember(runs, codeBg, linkBg, linkFg) {
        buildAnnotatedString {
            for (run in runs) {
                val style = SpanStyle(
                    color = if (run.isLink) linkFg else Color.Unspecified,
                    fontWeight = when {
                        run.strong -> FontWeight.SemiBold
                        run.isLink && !run.code -> FontWeight.Medium
                        else -> null
                    },
                    fontStyle = FontStyle.Italic.takeIf { run.emphasis },
                    fontFamily = FontFamily.Monospace.takeIf { run.code },
                    background = when {
                        run.isLink -> linkBg
                        run.code -> codeBg
                        else -> Color.Unspecified
                    },
                    textDecoration = TextDecoration.LineThrough.takeIf { run.struck },
                )
                withStyle(style) { append(run.text) }
            }
        }
    }
}
