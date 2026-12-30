package com.ifyou.axonory.ui.notes

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.aboveBar
import com.ifyou.axonory.notes.bodyStart
import com.ifyou.axonory.presentation.MarkdownEdit
import com.ifyou.axonory.presentation.MarkdownMarkKind
import com.ifyou.axonory.presentation.markdownCheck
import com.ifyou.axonory.presentation.markdownTick
import com.ifyou.axonory.presentation.markdownToggle

/** It floats above the keyboard like the bar with the areas above the system bar. */
@Composable
internal fun MarkdownToolbar(onAction: (MarkdownAction) -> Unit) {
    Box(Modifier.fillMaxWidth().aboveBar().padding(horizontal = Space.l, vertical = Space.s), Alignment.Center) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            shadowElevation = 6.dp,
        ) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 2.dp)) {
                for (action in MarkdownAction.entries) {
                    IconButton({ onAction(action) }) { Icon(painterResource(action.icon), stringResource(action.descriptionRes)) }
                }
            }
        }
    }
}

internal enum class MarkdownAction(val icon: Int, val descriptionRes: Int) {
    HEADING(R.drawable.heading, R.string.markdown_heading_cd),
    BOLD(R.drawable.bold, R.string.markdown_bold_cd),
    ITALIC(R.drawable.italic, R.string.markdown_italic_cd),
    BULLET(R.drawable.bullets, R.string.markdown_bullet_cd),
    CHECKBOX(R.drawable.checkbox, R.string.markdown_checkbox_cd),
    WIKI_LINK(R.drawable.link, R.string.markdown_wiki_link_cd),
    CODE(R.drawable.code, R.string.markdown_code_cd),
}

/** The check at [place] is ticked, or its tick is taken away. If none is there, nothing changes. */
internal fun ticked(value: TextFieldValue, place: Int): TextFieldValue {
    val edit = markdownTick(value.text, place) ?: return value
    return TextFieldValue(value.text.replaceRange(edit.start, edit.end, edit.text), value.selection)
}

/** Bold, italic and checks go by the rules of the core, and with [source] they leave the header of the file alone. */
internal fun applyMarkdownAction(value: TextFieldValue, action: MarkdownAction, source: Boolean = false): TextFieldValue {
    val text = value.text
    val start = value.selection.min.coerceIn(0, text.length)
    val end = value.selection.max.coerceIn(0, text.length)
    val selected = text.substring(start, end)
    fun wrap(prefix: String, suffix: String): TextFieldValue {
        val replacement = "$prefix$selected$suffix"
        val cursor = if (selected.isEmpty()) TextRange(start + prefix.length) else TextRange(start, start + replacement.length)
        return TextFieldValue(text.replaceRange(start, end, replacement), cursor)
    }
    fun applied(edit: MarkdownEdit?): TextFieldValue {
        if (edit == null) return value
        return TextFieldValue(text.replaceRange(edit.start, edit.end, edit.text), TextRange(edit.from, edit.to))
    }
    fun toggle(kind: MarkdownMarkKind) = applied(markdownToggle(text, kind, start, end, if (source) bodyStart(text) else 0))
    fun prefixLine(prefix: String): TextFieldValue {
        val lineStart = text.lastIndexOf('\n', (start - 1).coerceAtLeast(0)).let { if (it < 0 || start == 0) 0 else it + 1 }
        return TextFieldValue(text.replaceRange(lineStart, lineStart, prefix), TextRange(start + prefix.length, end + prefix.length))
    }

    return when (action) {
        MarkdownAction.HEADING -> prefixLine("## ")
        MarkdownAction.BULLET -> prefixLine("- ")
        MarkdownAction.CHECKBOX -> applied(markdownCheck(text, start, end, if (source) bodyStart(text) else 0))
        MarkdownAction.BOLD -> toggle(MarkdownMarkKind.STRONG)
        MarkdownAction.ITALIC -> toggle(MarkdownMarkKind.EMPHASIS)
        MarkdownAction.CODE -> wrap("`", "`")
        MarkdownAction.WIKI_LINK -> wrap("[[", "]]")
    }
}
