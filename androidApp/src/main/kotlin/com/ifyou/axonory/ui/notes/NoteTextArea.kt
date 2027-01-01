package com.ifyou.axonory.ui.notes

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.LocalEditorFontSize
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.aboveBar
import com.ifyou.axonory.designsystem.attention
import com.ifyou.axonory.designsystem.end
import com.ifyou.axonory.designsystem.proseKeyboard
import com.ifyou.axonory.views.MarkdownLink
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

@Composable
internal fun NoteTextArea(
    notes: NoteController,
    note: OpenNote,
    writable: Boolean,
    modifier: Modifier,
    bottomInset: Boolean,
    find: FindState = FindState(),
    follow: (MarkdownLink) -> Unit,
) {
    val session = note.session
    val textFieldState = note.text

    /** The page that is going away must not touch the note that is opened next. */
    fun current() = notes.textState === textFieldState

    // A task may take its text along to another project. The field there goes on with the keyboard of this one.
    val route = notes.route
    val keyboard = LocalSoftwareKeyboardController.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    fun live() = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
    val accent = MaterialTheme.colorScheme.primary
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val codeBg = MaterialTheme.colorScheme.surfaceContainerHigh
    val matchBg = MaterialTheme.colorScheme.secondaryContainer
    val activeMatchBg = MaterialTheme.attention.container
    val matchesForText = find.open && find.forText(textFieldState.text.toString())
    val findHighlights = if (matchesForText) find.matches else emptyList()
    val activeRange = if (matchesForText) find.activeRange else null
    val palette = remember(accent, muted, codeBg, matchBg, activeMatchBg) {
        MarkdownHighlightPalette(
            accent = accent,
            muted = muted,
            codeBackground = codeBg,
            link = accent,
            frontmatter = muted,
            matchBackground = matchBg,
            activeMatchBackground = activeMatchBg,
        )
    }
    val source = note.document.source
    val highlighter = remember(palette, session, source) { MarkdownHighlighter(palette, source) }
    LaunchedEffect(highlighter, textFieldState) {
        snapshotFlow { textFieldState.text }.conflate().collect { highlighter.follow(it.toString()) }
    }
    val focused = remember(session) { mutableStateOf(false) }
    val transformation = remember(palette, highlighter, findHighlights, activeRange, focused) {
        MarkdownOutputTransformation(
            palette = palette,
            highlighter = highlighter,
            findMatches = findHighlights,
            activeMatch = activeRange,
            focused = { focused.value },
        )
    }
    val fontSize = LocalEditorFontSize.current
    val lineHeight = fontSize * 1.6f
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val height = maxHeight
        // About 72 characters of the editor font.
        val width = with(LocalDensity.current) { (fontSize * 38).toDp() } + Space.l * 2
        key(session) {
            val scroll = remember { ScrollState(0) }
            val focus = remember { FocusRequester() }
            val typing = remember { notes.typing }
            val layout = remember { mutableStateOf<TextLayoutResult?>(null) }
            LaunchedEffect(Unit) {
                val first = snapshotFlow { layout.value }.filterNotNull().first()
                val anchor = notes.anchor.coerceAtMost(first.layoutInput.text.length)
                if (anchor > 0) scroll.scrollTo(first.getLineTop(first.getLineForOffset(anchor)).toInt())
                if (typing || (notes.draft.text.isEmpty() && notes.status.trouble == null)) focus.requestFocus()
                snapshotFlow { scroll.value }.drop(1).collect { y ->
                    if (!current()) return@collect
                    val text = layout.value ?: return@collect
                    notes.anchor = text.getLineStart(text.getLineForVerticalPosition(y.toFloat()))
                }
            }
            LaunchedEffect(Unit) {
                snapshotFlow { scroll.isScrollInProgress }.drop(1).collect { moving ->
                    if (!moving && !notes.typing && current()) {
                        notes.edit(session, notes.draft.copy(selection = TextRange(notes.anchor)))
                    }
                }
            }
            LaunchedEffect(find.open, find.jump) {
                val range = find.activeRange ?: return@LaunchedEffect
                if (!find.open) return@LaunchedEffect
                val textLayout = layout.value ?: return@LaunchedEffect
                val safeOffset = range.first.coerceIn(0, textLayout.layoutInput.text.length)
                val targetY = textLayout.getLineTop(textLayout.getLineForOffset(safeOffset)).toInt()
                scroll.animateScrollTo(targetY.coerceIn(0, scroll.maxValue))
            }
            val padModifier = Modifier.widthIn(max = width).fillMaxWidth().heightIn(min = height)
                .padding(start = Space.l, end = Space.l, top = Space.m, bottom = Space.xxl)
                .let { if (bottomInset) it.aboveBar() else it }
                .focusRequester(focus)
                .onFocusChanged {
                    focused.value = it.isFocused
                    if (live() && current() && notes.route == route) {
                        if (notes.typing && !it.isFocused) keyboard?.hide()
                        notes.typing = it.isFocused
                    }
                }
            val editorCd = stringResource(R.string.editor_text_cd)
            Box(Modifier.verticalScroll(scroll).fillMaxWidth()) {
                BasicTextField(
                    state = textFieldState,
                    modifier = padModifier.semantics { contentDescription = editorCd },
                    keyboardOptions = proseKeyboard,
                    readOnly = !writable,
                    onTextLayout = { getResult ->
                        val next = getResult()
                        // A sign that comes or goes may change the number of lines above. The line of the cursor stays.
                        val jump = next?.let { layout.value?.jumpTo(it, textFieldState.selection.end) } ?: 0f
                        layout.value = next
                        if (focused.value && jump != 0f) scroll.dispatchRawDelta(jump)
                    },
                    outputTransformation = transformation,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        fontSize = fontSize,
                        lineHeight = lineHeight,
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    decorator = { innerTextField ->
                        Box(
                            Modifier.live(
                                { layout.value },
                                { transformation.looks(textFieldState.text.toString(), textFieldState.selection).parts },
                                fontSize,
                                canTick = writable && !source,
                                webAt = { offset ->
                                    val selection = textFieldState.selection.takeIf { focused.value || !it.collapsed }
                                    if (current() && !source && textFieldState.composition == null) {
                                        highlighter.webAt(textFieldState.text.toString(), offset, selection)
                                    } else {
                                        null
                                    }
                                },
                                follow = follow,
                            ) { place -> notes.edit(session, ticked(notes.draft, place)) },
                        ) {
                            if (textFieldState.text.isEmpty()) {
                                Text(
                                    stringResource(R.string.editor_placeholder),
                                    fontSize = fontSize,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            innerTextField()
                        }
                    },
                )
            }
        }
    }
}

/** How much lower the line at [place] is in [next], if that is the same text in the same room with other looks. */
internal fun TextLayoutResult.jumpTo(next: TextLayoutResult, place: Int): Float {
    val before = layoutInput
    val after = next.layoutInput
    val same = before.text.text == after.text.text && place <= after.text.length &&
        before.constraints.maxWidth == after.constraints.maxWidth && before.style == after.style && before.density == after.density
    return if (same) next.getLineTop(next.getLineForOffset(place)) - getLineTop(getLineForOffset(place)) else 0f
}
