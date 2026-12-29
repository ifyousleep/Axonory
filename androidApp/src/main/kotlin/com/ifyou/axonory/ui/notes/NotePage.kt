package com.ifyou.axonory.ui.notes

import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.LocalEditorFontSize
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.end
import com.ifyou.axonory.presentation.MarkdownKind
import com.ifyou.axonory.presentation.markdown
import com.ifyou.axonory.ui.common.Found
import com.ifyou.axonory.ui.common.MarkdownPart
import com.ifyou.axonory.ui.common.TextLinks
import com.ifyou.axonory.ui.common.gapBefore
import com.ifyou.axonory.window.Landing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.drop

/** A block of a page, and how much of it lies above the place. */
internal data class Spot(val block: Int, val part: Float = 0f)

/** The text of a note in blocks. Places are kept as characters of the source, which the editor has, too. */
@Immutable
internal class NotePage(private val source: String) {
    val blocks = markdown(source)

    /** Where every block begins in [text]. */
    private val starts = IntArray(blocks.size)

    /** What can be found: the words without the signs of Markdown. */
    val text = buildString {
        blocks.forEachIndexed { i, block ->
            if (i > 0) append('\n')
            starts[i] = this.length
            append(block.text)
        }
    }

    fun anchor(spot: Spot): Int {
        val block = blocks.getOrNull(spot.block) ?: return 0
        if (spot.part <= 0f || block.text.isEmpty()) return block.start
        val pos = block.sourceOf((block.text.length * spot.part.coerceIn(0f, 1f)).toInt()).coerceIn(0, source.length)
        return if (pos in 1 until source.length && source[pos].isLowSurrogate()) pos - 1 else pos
    }

    fun spot(anchor: Int): Spot {
        val found = blocks.binarySearchBy(anchor) { it.start }
        val block = if (found < 0) -found - 2 else found
        if (block < 0) return Spot(0)
        val length = blocks[block].text.length
        if (length == 0) return Spot(block)
        return Spot(block, (blocks[block].shownOf(anchor).toFloat() / length).coerceIn(0f, 1f))
    }

    private fun block(match: IntRange) = starts.binarySearch(match.first).let { if (it < 0) -it - 2 else it }

    /** A query has no line breaks, so a match never leaves its block. */
    fun spot(match: IntRange): Spot {
        if (blocks.isEmpty()) return Spot(0)
        val block = block(match).coerceAtLeast(0)
        val words = blocks[block].text
        val before = match.first - starts[block]
        // The lines of a code are not wrapped, and one of them may be very long.
        val part = if (blocks[block].kind == MarkdownKind.CODE) {
            words.take(before).count { it == '\n' }.toFloat() / (words.count { it == '\n' } + 1)
        } else {
            before.toFloat() / words.length.coerceAtLeast(1)
        }
        return Spot(block, part)
    }

    /** The matches by their blocks, as places in the text of the block. */
    fun found(find: FindState): Map<Int, Found> {
        if (!find.open || blocks.isEmpty() || !find.forText(text)) return emptyMap()
        val active = find.activeRange
        return find.matches.groupBy(::block).filterKeys { it >= 0 }.mapValues { (block, matches) ->
            val start = starts[block]
            fun IntRange.inside() = first - start..last - start
            Found(matches.map { it.inside() }, active?.takeIf { it in matches }?.inside())
        }
    }
}

private fun LazyListState.item(index: Int) = layoutInfo.visibleItemsInfo.find { it.index == index }

/** The place comes to the top. */
private suspend fun LazyListState.show(spot: Spot) {
    scrollToItem(spot.block)
    val size = item(spot.block)?.size ?: return
    if (spot.part > 0f) scrollBy(size * spot.part)
}

/** The user may take over a movement of the page. What comes after it goes on. */
private suspend fun steady(move: suspend () -> Unit) = try {
    move()
} catch (_: CancellationException) {
    currentCoroutineContext().ensureActive()
}

/** The place comes into sight, not at the very edge. Nothing moves when it is there already. */
private suspend fun LazyListState.reveal(spot: Spot) {
    val height = layoutInfo.viewportSize.height
    fun top() = item(spot.block)?.let { it.offset + it.size * spot.part }
    val margin = height / 6f
    if (top()?.let { it in margin..height - margin * 2 } == true) return
    if (item(spot.block) == null) scrollToItem(spot.block)
    top()?.let { scrollBy(it - height / 3f) }
}

/** Moves the page like a text. False for any other key. */
internal suspend fun LazyListState.turn(key: Key): Boolean {
    val height = layoutInfo.viewportSize.height
    when (key) {
        Key.DirectionDown -> animateScrollBy(height / 8f)
        Key.DirectionUp -> animateScrollBy(-height / 8f)
        Key.PageDown, Key.Spacebar -> animateScrollBy(height * 0.9f)
        Key.PageUp -> animateScrollBy(-height * 0.9f)
        Key.MoveHome -> scrollToItem(0)
        Key.MoveEnd -> scrollToItem(layoutInfo.totalItemsCount.coerceAtLeast(1) - 1)
        else -> return false
    }
    return true
}

/** The keys that [turn] knows. */
internal val PAGE_KEYS = setOf(Key.DirectionDown, Key.DirectionUp, Key.PageDown, Key.PageUp, Key.Spacebar, Key.MoveHome, Key.MoveEnd)

/** The page of the open note. The place goes on in the editor and back. */
@Composable
internal fun OpenPage(
    notes: NoteController,
    note: OpenNote,
    page: NotePage,
    links: TextLinks,
    list: LazyListState,
    find: FindState,
    landed: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val session = note.session
    val latest by rememberUpdatedState(page)

    /** The page that is going away must not touch the note that is opened next. */
    fun current() = notes.opened == session && notes.page != null
    LaunchedEffect(list) {
        if (note.landing == null) steady { list.show(latest.spot(notes.anchor)) }
        snapshotFlow { list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset }.drop(1).collect { (block, above) ->
            val size = list.item(block)?.size?.takeIf { it > 0 && current() } ?: return@collect
            notes.anchor = latest.anchor(Spot(block, above.toFloat() / size))
        }
    }
    LaunchedEffect(list) {
        snapshotFlow { list.isScrollInProgress }.drop(1).collect { moving ->
            if (!moving && current()) notes.edit(session, notes.draft.copy(selection = TextRange(notes.anchor)))
        }
    }
    LaunchedEffect(list, note.landing) {
        val landing: Landing = note.landing ?: return@LaunchedEffect
        steady { list.show(Spot(landing.block)) }
        landed()
    }
    // A search that was open over the editor leaves the page at the place of the text.
    var skip by remember(list) { mutableStateOf(find.open) }
    LaunchedEffect(list, find.open, find.jump) {
        if (!find.open) {
            skip = false
            return@LaunchedEffect
        }
        if (skip) {
            skip = false
            return@LaunchedEffect
        }
        val match = find.activeRange?.takeIf { find.forText(latest.text) } ?: return@LaunchedEffect
        list.reveal(latest.spot(match))
    }
    PageColumn(page, links, list, modifier, remember(page, find) { page.found(find) })
}

/** The blocks that are in sight. Only they are laid out, so a long note opens as fast as a short one. */
@Composable
private fun PageColumn(
    page: NotePage,
    links: TextLinks,
    list: LazyListState,
    modifier: Modifier = Modifier,
    found: Map<Int, Found> = emptyMap(),
) {
    val fontSize = LocalEditorFontSize.current
    val label = stringResource(R.string.editor_text_cd)
    Box(modifier.fillMaxWidth()) {
        // The same lines as in the editor.
        val width = with(LocalDensity.current) { (fontSize * 38).toDp() }
        SelectionContainer {
            LazyColumn(
                Modifier.fillMaxSize().semantics { contentDescription = label },
                list,
                PaddingValues(start = Space.l, end = Space.l, top = Space.m, bottom = Space.xxl),
            ) {
                itemsIndexed(page.blocks, contentType = { _, block -> block.kind }) { i, block ->
                    Box(
                        Modifier.widthIn(max = width).fillMaxWidth()
                            .padding(top = gapBefore(page.blocks.getOrNull(i - 1), block, page = true)),
                    ) {
                        MarkdownPart(block, links, size = fontSize, found = found[i])
                    }
                }
                end()
            }
        }
    }
}

/** A page that is seen while the way back leads to it. */
@Composable
internal fun PageBelow(page: NotePage, links: TextLinks, anchor: Int, modifier: Modifier = Modifier) {
    val spot = remember(page, anchor) { page.spot(anchor) }
    val list = rememberLazyListState(spot.block)
    LaunchedEffect(list, spot) { list.show(spot) }
    PageColumn(page, links, list, modifier)
}
