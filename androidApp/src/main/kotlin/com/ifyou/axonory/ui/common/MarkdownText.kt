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
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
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
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.ifyou.axonory.AppLocale
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.attention
import com.ifyou.axonory.designsystem.path
import com.ifyou.axonory.designsystem.reading
import com.ifyou.axonory.presentation.MarkdownBlock
import com.ifyou.axonory.presentation.MarkdownKind
import com.ifyou.axonory.presentation.MarkdownRun
import com.ifyou.axonory.presentation.markdown
import com.ifyou.axonory.texts.sign
import com.ifyou.axonory.views.LinkState

private val LIST_KINDS = setOf(MarkdownKind.BULLET, MarkdownKind.NUMBER, MarkdownKind.CHECK)

internal fun gapBefore(previous: MarkdownBlock?, current: MarkdownBlock, page: Boolean = false): Dp = when {
    previous == null -> 0.dp
    current.kind == MarkdownKind.HEADING -> if (page) Space.l else Space.m
    previous.kind == MarkdownKind.HEADING -> Space.xs
    previous.kind in LIST_KINDS && current.kind in LIST_KINDS -> Space.xs
    else -> Space.m
}

/** A text for reading. It is only shown, the file keeps its signs. Aim is the block that has to be in sight. */
@Composable
internal fun MarkdownText(source: String, links: TextLinks, modifier: Modifier = Modifier, aim: Int? = null, aimed: Modifier = Modifier) {
    val blocks = remember(source) { markdown(source) }
    SelectionContainer(modifier) {
        Column {
            blocks.forEachIndexed { index, block ->
                val gap = gapBefore(blocks.getOrNull(index - 1), block)
                MarkdownPart(block, links, (if (index == aim) aimed else Modifier).padding(top = gap))
            }
        }
    }
}

/** The words of a block that a search has found, and the one that it stands at. */
@Immutable
internal class Found(val ranges: List<IntRange>, val active: IntRange?)

/** The same style in letters of another size. */
private fun TextStyle.scaled(scale: Float) = if (scale == 1f) this else copy(fontSize = fontSize * scale, lineHeight = lineHeight * scale)

@Composable
internal fun MarkdownPart(
    block: MarkdownBlock,
    links: TextLinks,
    modifier: Modifier = Modifier,
    /** The letters of the running text. Headings and code keep their proportion to it. */
    size: TextUnit = MaterialTheme.typography.reading.fontSize,
    found: Found? = null,
) {
    val scale = size.value / MaterialTheme.typography.reading.fontSize.value
    val style = MaterialTheme.typography.reading.scaled(scale)
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    when (block.kind) {
        MarkdownKind.TEXT -> Letters(block.runs, links, style, modifier, found = found)

        MarkdownKind.HEADING -> Letters(
            block.runs,
            links,
            when (block.level) {
                1 -> style.copy(
                    fontSize = style.fontSize * 1.5f,
                    lineHeight = style.lineHeight * 1.35f,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.3).sp,
                )

                2 -> style.copy(
                    fontSize = style.fontSize * 1.25f,
                    lineHeight = style.lineHeight * 1.2f,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.2).sp,
                )

                3 -> style.copy(
                    fontSize = style.fontSize * 1.1f,
                    lineHeight = style.lineHeight * 1.1f,
                    fontWeight = FontWeight.SemiBold,
                )

                else -> style.copy(fontWeight = FontWeight.SemiBold)
            },
            modifier.semantics { heading() },
            found = found,
        )

        MarkdownKind.BULLET -> MarkdownItem(block, links, style, found, modifier) {
            DisableSelection { Text("•", style = style, color = quiet) }
        }

        MarkdownKind.NUMBER -> MarkdownItem(block, links, style, found, modifier) {
            DisableSelection { Text(block.number, style = style, color = quiet) }
        }

        MarkdownKind.CHECK -> MarkdownItem(block, links, style, found, modifier) {
            DisableSelection { MarkdownCheck(block.done) }
        }

        MarkdownKind.QUOTE -> Row(modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(Space.m)) {
            Box(Modifier.width(3.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant, CircleShape))
            Letters(block.runs, links, style, color = quiet, found = found)
        }

        MarkdownKind.CODE -> Surface(
            modifier.fillMaxWidth(),
            MaterialTheme.shapes.small,
            MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            val marks = found.styles()
            Text(
                remember(block, marks) { buildAnnotatedString { append(block.text, 0, marks) } },
                Modifier.horizontalScroll(rememberScrollState()).padding(Space.m),
                style = MaterialTheme.typography.path.scaled(scale),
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
private fun MarkdownItem(
    block: MarkdownBlock,
    links: TextLinks,
    style: TextStyle,
    found: Found?,
    modifier: Modifier = Modifier,
    sign: @Composable () -> Unit,
) {
    // The sign stands in the middle of the first line, however large the letters are.
    val line = with(LocalDensity.current) { style.lineHeight.toDp() }
    Row(
        modifier.padding(start = Space.l * block.level).semantics(mergeDescendants = true) {},
        Arrangement.spacedBy(if (block.kind == MarkdownKind.CHECK) Space.m else Space.s),
    ) {
        Box(Modifier.widthIn(min = 20.dp).heightIn(min = line), Alignment.Center) { sign() }
        Letters(
            block.runs,
            links,
            style,
            color = with(MaterialTheme.colorScheme) { if (block.done) onSurfaceVariant else onSurface },
            found = found,
        )
    }
}

/** The colour behind every found word. */
@Composable
private fun Found?.styles(): List<Pair<IntRange, SpanStyle>> {
    val usual = MaterialTheme.colorScheme.secondaryContainer
    val current = MaterialTheme.attention.container
    return remember(this, usual, current) {
        this?.ranges.orEmpty().map { it to SpanStyle(background = if (it == this?.active) current else usual) }
    }
}

/** Start is the place of the run in its block. The signs of links stand between the runs and are no part of it. */
private fun AnnotatedString.Builder.append(text: String, start: Int, marks: List<Pair<IntRange, SpanStyle>>) {
    val shift = length - start
    append(text)
    for ((range, style) in marks) {
        val from = maxOf(range.first, start)
        val to = minOf(range.last + 1, start + text.length)
        if (from < to) addStyle(style, from + shift, to + shift)
    }
}

/** The runs of a block. A link that opens nothing has a sign behind it, which is read aloud as words. */
@Composable
private fun Letters(
    runs: List<MarkdownRun>,
    links: TextLinks,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    found: Found? = null,
) {
    val marks = found.styles()
    val ground = MaterialTheme.colorScheme.surfaceContainerHigh
    val accent = MaterialTheme.colorScheme.primary
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    // The words of the signs change with the language of the app.
    val text = remember(runs, links, marks, ground, accent, quiet, AppLocale.version) {
        buildAnnotatedString {
            var start = 0
            for ((i, run) in runs.withIndex()) {
                val at = start
                start += run.text.length
                val look = run.look(ground)
                val link = run.link
                if (link == null) {
                    withStyle(look) { append(run.text, at, marks) }
                    continue
                }
                val way = links.way(link)
                val sign = way.sign
                val shown = look.copy(
                    color = if (sign == null) accent else quiet,
                    textDecoration = TextDecoration.combine(listOfNotNull(TextDecoration.Underline, look.textDecoration)),
                )
                withLink(LinkAnnotation.Clickable(way.state.name, TextLinkStyles(shown)) { links.follow(link) }) {
                    append(run.text, at, marks)
                    if (sign != null && runs.getOrNull(i + 1)?.link != link) appendInlineContent(way.state.name, " ($sign)")
                }
            }
        }
    }
    Text(text, modifier, style = style, color = color, inlineContent = signs)
}

private fun MarkdownRun.look(ground: Color) = SpanStyle(
    fontWeight = FontWeight.SemiBold.takeIf { strong },
    fontStyle = FontStyle.Italic.takeIf { emphasis },
    fontFamily = FontFamily.Monospace.takeIf { code },
    background = if (code) ground else Color.Unspecified,
    textDecoration = TextDecoration.LineThrough.takeIf { struck },
)

/** They grow with the letters. */
private val signs = mapOf(
    LinkState.MISSING to R.drawable.warning,
    LinkState.AMBIGUOUS to R.drawable.layers,
    LinkState.ATTACHMENT to R.drawable.file,
    LinkState.EXTERNAL to R.drawable.outside,
).entries.associate { (state, icon) ->
    state.name to InlineTextContent(Placeholder(1.15.em, 1.em, PlaceholderVerticalAlign.TextCenter)) {
        val tint = if (state == LinkState.MISSING ||
            state == LinkState.AMBIGUOUS
        ) {
            MaterialTheme.attention.color
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        }
        Icon(painterResource(icon), null, Modifier.fillMaxSize().padding(start = 2.dp), tint)
    }
}
