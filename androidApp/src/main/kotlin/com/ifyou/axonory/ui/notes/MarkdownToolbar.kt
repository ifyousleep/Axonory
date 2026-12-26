package com.ifyou.axonory.ui.notes

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.aboveBar
import com.ifyou.axonory.designsystem.end

@Composable
internal fun MarkdownToolbar(onAction: (MarkdownAction) -> Unit) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.fillMaxWidth().aboveBar().horizontalScroll(rememberScrollState())
                .padding(horizontal = Space.m, vertical = Space.s),
            horizontalArrangement = Arrangement.spacedBy(Space.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (action in MarkdownAction.entries) {
                Surface(
                    onClick = { onAction(action) },
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ) {
                    Text(
                        action.label,
                        modifier = Modifier.padding(horizontal = Space.m, vertical = Space.s),
                        style = MaterialTheme.typography.labelLarge,
                        fontFamily = if (action.code) FontFamily.Monospace else FontFamily.Default,
                        fontWeight = if (action.strong) FontWeight.Bold else FontWeight.Medium,
                    )
                }
            }
        }
    }
}

internal enum class MarkdownAction(val label: String, val strong: Boolean = false, val code: Boolean = false) {
    HEADING("H", strong = true),
    BOLD("B", strong = true),
    ITALIC("I"),
    BULLET("•"),
    CHECKBOX("☐"),
    WIKI_LINK("[[]]", code = true),
    CODE("`", code = true),
}

internal fun applyMarkdownAction(value: TextFieldValue, action: MarkdownAction): TextFieldValue {
    val text = value.text
    val start = value.selection.min.coerceIn(0, text.length)
    val end = value.selection.max.coerceIn(0, text.length)
    val selected = text.substring(start, end)
    fun wrap(prefix: String, suffix: String): TextFieldValue {
        val replacement = "$prefix$selected$suffix"
        val cursor = if (selected.isEmpty()) TextRange(start + prefix.length) else TextRange(start, start + replacement.length)
        return TextFieldValue(text.replaceRange(start, end, replacement), cursor)
    }
    fun prefixLine(prefix: String): TextFieldValue {
        val lineStart = text.lastIndexOf('\n', (start - 1).coerceAtLeast(0)).let { if (it < 0 || start == 0) 0 else it + 1 }
        return TextFieldValue(text.replaceRange(lineStart, lineStart, prefix), TextRange(start + prefix.length, end + prefix.length))
    }

    return when (action) {
        MarkdownAction.HEADING -> prefixLine("## ")
        MarkdownAction.BULLET -> prefixLine("- ")
        MarkdownAction.CHECKBOX -> prefixLine("- [ ] ")
        MarkdownAction.BOLD -> wrap("**", "**")
        MarkdownAction.ITALIC -> wrap("*", "*")
        MarkdownAction.CODE -> wrap("`", "`")
        MarkdownAction.WIKI_LINK -> wrap("[[", "]]")
    }
}
