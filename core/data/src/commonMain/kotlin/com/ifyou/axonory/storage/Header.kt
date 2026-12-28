package com.ifyou.axonory.storage

import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.knowledge.Property
import com.ifyou.axonory.knowledge.TaskStatus

/** Offsets refer to the unmodified UTF-16 source, including BOM and CRLF. */
internal class Header(val values: Map<String, Property>, val body: Int, private val ranges: Map<String, IntRange>) {
    private fun validScalarValue(key: String, value: String): Boolean = when (key) {
        "priority" -> Priority.entries.any { it.token == value }
        "type" -> value == "task"
        "status" -> value == "filed" || TaskStatus.entries.any { it.token == value }
        "project", "title" -> value.isNotBlank()
        else -> false
    }

    private fun renderPatch(source: String, key: String, value: String, quote: Boolean): String? {
        val span = ranges[key] ?: return insertField(source, key, value, quote)
        val raw = when (source[span.first - 1]) {
            '\'' -> value.replace("'", "''")
            '"' -> value.replace("\\", "\\\\").replace("\"", "\\\"")
            else -> if (quote) yamlString(value) else value
        }
        return source.replaceRange(span, raw)
    }

    private fun insertField(source: String, key: String, value: String, quote: Boolean): String? {
        if (key in values) return null
        val line = source.indexOf('\n') + 1
        if (line == 0) return null
        val newline = if (source[line - 2] == '\r') "\r\n" else "\n"
        val raw = if (quote) yamlString(value) else value
        return source.replaceRange(line, line, "$key: $raw$newline")
    }

    fun patch(source: String, key: String, value: String): String? {
        val start = if (source.startsWith('\uFEFF')) 1 else 0
        if (body == start) return if (key == "project" && value.isNotBlank()) headed(source, start, key, value) else null
        if (!validScalarValue(key, value)) return null
        val quote = key == "project" || key == "title"
        val changed = renderPatch(source, key, value, quote) ?: return null
        return changed.takeIf { parseHeader(it)?.values == values + (key to Property.Scalar(value)) }
    }

    /** The line of the property goes, a comment in it gets the line for itself. A value in several lines belongs to the user
     * and stays. */
    fun drop(source: String, key: String): String? {
        val span = ranges[key]?.takeIf { key == "priority" } ?: return null
        val end = source.indexOf('\n', span.last) + 1
        // Behind the value there can only be its quote, blanks and a comment.
        val comment = source.indexOf('#', span.last + 1).takeIf { it in 0..<end }
        val changed = source.removeRange(source.lastIndexOf('\n', span.first) + 1, comment ?: end)
        return changed.takeIf { parseHeader(it)?.values == values - key }
    }

    /** The text without a header follows its first one as it was, to the last sign. */
    private fun headed(source: String, start: Int, key: String, value: String): String? {
        val end = source.indexOf('\n')
        val newline = if (end > 0 && source[end - 1] == '\r') "\r\n" else "\n"
        val changed = source.replaceRange(start, start, "---$newline$key: ${yamlString(value)}$newline---$newline")
        return changed.takeIf { parseHeader(it)?.values == mapOf(key to Property.Scalar(value)) }
    }
}
