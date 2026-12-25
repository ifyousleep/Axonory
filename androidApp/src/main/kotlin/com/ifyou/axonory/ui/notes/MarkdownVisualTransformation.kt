package com.ifyou.axonory.ui.notes

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration

internal data class MarkdownHighlightPalette(
    val accent: Color,
    val muted: Color,
    val codeBackground: Color,
    val link: Color,
    val frontmatter: Color,
)

/**
 * Pure 1-to-1 VisualTransformation highlighting Markdown syntax without changing text offsets or raw bytes.
 */
internal class MarkdownVisualTransformation(
    private val palette: MarkdownHighlightPalette,
) : VisualTransformation {

    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        val builder = AnnotatedString.Builder(raw)

        // Optional YAML frontmatter block at the top of the file.
        var bodyStart = 0
        val frontmatterMatch = FRONTMATTER_REGEX.find(raw)
        if (frontmatterMatch != null) {
            bodyStart = frontmatterMatch.range.last + 1
            builder.addStyle(
                SpanStyle(
                    color = palette.frontmatter,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Normal,
                ),
                frontmatterMatch.range.first,
                bodyStart,
            )
        }

        // Line-based styles: headings, bullets, checklists.
        var lineStart = bodyStart
        while (lineStart < raw.length) {
            val lineEnd = raw.indexOf('\n', lineStart).let { if (it < 0) raw.length else it }
            val line = raw.substring(lineStart, lineEnd)
            val heading = HEADING_REGEX.find(line)
            if (heading != null) {
                val markerEnd = lineStart + heading.groupValues[1].length
                builder.addStyle(SpanStyle(color = palette.muted, fontWeight = FontWeight.Medium), lineStart, markerEnd)
                builder.addStyle(SpanStyle(color = palette.accent, fontWeight = FontWeight.SemiBold), markerEnd, lineEnd)
            } else {
                val task = TASK_REGEX.find(line)
                if (task != null) {
                    builder.addStyle(
                        SpanStyle(color = palette.accent, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium),
                        lineStart + task.range.first,
                        lineStart + task.range.last + 1,
                    )
                } else {
                    val bullet = BULLET_REGEX.find(line)
                    if (bullet != null) {
                        builder.addStyle(
                            SpanStyle(color = palette.accent, fontWeight = FontWeight.Bold),
                            lineStart + bullet.range.first,
                            lineStart + bullet.range.last + 1,
                        )
                    }
                }
            }
            lineStart = lineEnd + 1
        }

        // Inline styles within body.
        for (match in CODE_REGEX.findAll(raw, bodyStart)) {
            builder.addStyle(
                SpanStyle(
                    fontFamily = FontFamily.Monospace,
                    background = palette.codeBackground,
                ),
                match.range.first,
                match.range.last + 1,
            )
        }
        for (match in WIKI_LINK_REGEX.findAll(raw, bodyStart)) {
            builder.addStyle(
                SpanStyle(
                    color = palette.link,
                    textDecoration = TextDecoration.Underline,
                ),
                match.range.first,
                match.range.last + 1,
            )
        }
        for (match in BOLD_REGEX.findAll(raw, bodyStart)) {
            builder.addStyle(
                SpanStyle(fontWeight = FontWeight.Bold),
                match.range.first,
                match.range.last + 1,
            )
        }
        for (match in ITALIC_REGEX.findAll(raw, bodyStart)) {
            builder.addStyle(
                SpanStyle(fontStyle = FontStyle.Italic),
                match.range.first,
                match.range.last + 1,
            )
        }

        return TransformedText(builder.toAnnotatedString(), OffsetMapping.Identity)
    }

    private companion object {
        val FRONTMATTER_REGEX = Regex("^\\uFEFF?---\\r?\\n[\\s\\S]*?\\r?\\n(?:---|\\.\\.\\.)(?:\\r?\\n|$)")
        val HEADING_REGEX = Regex("^(#{1,6}\\s+)")
        val TASK_REGEX = Regex("^\\s*[-*+]\\s\\[[ xX]]")
        val BULLET_REGEX = Regex("^\\s*[-*+](?=\\s)")
        val CODE_REGEX = Regex("`[^`\\n]+`")
        val WIKI_LINK_REGEX = Regex("\\[\\[[^\\]\\n]+]]")
        val BOLD_REGEX = Regex("\\*\\*[^*\\n]+\\*\\*")
        val ITALIC_REGEX = Regex("(?<!\\*)\\*[^*\\n]+\\*(?!\\*)")
    }
}
