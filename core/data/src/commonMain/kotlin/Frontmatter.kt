package com.ifyou.axonory.storage

import com.ifyou.axonory.knowledge.*

/** Offsets refer to the unmodified UTF-16 source, including BOM and CRLF. */
internal class Header(
    val values: Map<String, Property>,
    val body: Int,
    private val ranges: Map<String, IntRange>
) {
    fun patch(source: String, key: String, value: String): String? {
        val start = if (source.startsWith('\uFEFF')) 1 else 0
        if (body == start) return if (key == "project" && value.isNotBlank()) headed(source, start, key, value) else null
        when (key) {
            "priority" -> if (Priority.entries.none { it.token == value }) return null
            "type" -> if (value != "task") return null
            "status" -> if (value != "filed" && TaskStatus.entries.none { it.token == value }) return null
            "project", "title" -> if (value.isBlank()) return null
            else -> return null
        }
        val quote = key == "project" || key == "title"
        val span = ranges[key]
        val changed = if (span == null) {
            if (key in values) return null
            val line = source.indexOf('\n') + 1
            if (line == 0) return null
            val newline = if (source[line - 2] == '\r') "\r\n" else "\n"
            val raw = if (quote) yamlString(value) else value
            source.replaceRange(line, line, "$key: $raw$newline")
        } else {
            val raw = when (source[span.first - 1]) {
                '\'' -> value.replace("'", "''")
                '"' -> value.replace("\\", "\\\\").replace("\"", "\\\"")
                else -> if (quote) yamlString(value) else value
            }
            source.replaceRange(span, raw)
        }
        return changed.takeIf { parseHeader(it)?.values == values + (key to Property.Scalar(value)) }
    }

    /** The text without a header follows its first one as it was, to the last sign. */
    private fun headed(source: String, start: Int, key: String, value: String): String? {
        val end = source.indexOf('\n')
        val newline = if (end > 0 && source[end - 1] == '\r') "\r\n" else "\n"
        val changed = source.replaceRange(start, start, "---$newline$key: ${yamlString(value)}$newline---$newline")
        return changed.takeIf { parseHeader(it)?.values == mapOf(key to Property.Scalar(value)) }
    }
}

internal fun yamlString(value: String) = "'" + value.replace("'", "''") + "'"

private val field = Regex("([A-Za-z_][A-Za-z0-9_-]*) *:( .*)?")
private val flow = setOf('[', ']', '{', '}', ',', '#')
private val indicators = "-?:!&*|>'\"%@`"

/** The span covers the raw text between the quotes, the value has escapes resolved. */
private class Token(val span: IntRange, val value: String)

// Restricted single-line YAML. Quotes are consumed before looking for comments or commas.
private class ValueReader(private val line: String, var pos: Int) {
    private fun spaces() {
        while (line.getOrNull(pos) == ' ') pos++
    }

    private fun quoted(quote: Char): Token {
        val start = ++pos
        val value = StringBuilder()
        while (true) {
            var next = line[pos]
            if (next == quote) {
                if (quote == '"' || line.getOrNull(pos + 1) != quote) break
                pos++ // '' inside single quotes
            } else if (quote == '"' && next == '\\') {
                next = line[++pos]
                require(next in "\"\\/")
            }
            value.append(next)
            pos++
        }
        return Token(start until pos++, value.toString())
    }

    /** Commas, brackets and a # inside a word end a plain value only between [ and ]. */
    private fun scalar(inList: Boolean): Token {
        spaces()
        val first = line[pos]
        if (first == '\'' || first == '"') return quoted(first)
        require(first !in indicators && first !in flow)
        val start = pos
        while (pos < line.length &&
            if (inList) line[pos] !in flow else line[pos] != '#' || line[pos - 1] != ' ') pos++
        val raw = line.substring(start, pos).trimEnd(' ')
        require(raw !in setOf("~", "null", "Null", "NULL"))
        require(raw.isNotEmpty() && ": " !in raw && !raw.endsWith(':'))
        return Token(start until start + raw.length, raw)
    }

    fun read(record: (IntRange) -> Unit): Property? {
        spaces()
        if (pos == line.length || line[pos] == '#') return null
        val value = if (line[pos] == '[') {
            pos++
            spaces()
            val items = mutableListOf<String>()
            if (line[pos] != ']') {
                while (true) {
                    items += scalar(true).value
                    spaces()
                    if (line[pos] == ']') break
                    require(line[pos++] == ',')
                }
            }
            pos++
            Property.Sequence(items)
        } else {
            val token = scalar(false)
            record(token.span)
            Property.Scalar(token.value)
        }
        spaces()
        require(pos == line.length || (line[pos] == '#' && line[pos - 1] == ' '))
        return value
    }
}

internal fun parseHeader(source: String): Header? = try {
    readHeader(source)
} catch (_: IllegalArgumentException) {
    null
} catch (_: IndexOutOfBoundsException) {
    null
}

private fun readHeader(source: String): Header {
    var offset = if (source.startsWith('\uFEFF')) 1 else 0
    val start = offset
    val fields = mutableMapOf<String, Property>()
    val ranges = mutableMapOf<String, IntRange>()
    val keys = mutableSetOf<String>()
    val childKeys = mutableSetOf<String>()
    var parent: String? = null
    var children = mutableMapOf<String, Property>()
    var list = mutableListOf<String>()
    while (offset < source.length) {
        val end = source.indexOf('\n', offset).let { if (it < 0) source.length else it }
        val line = source.substring(offset, end).removeSuffix("\r")
        val base = offset
        offset = minOf(end + 1, source.length)
        if (base == start) {
            if (line.trimEnd(' ') != "---") {
                require(line.trimEnd() != "---")
                return Header(fields, start, ranges)
            }
            continue
        }
        require(base - start <= 65536 && line.length <= 8192)
        require(line.none { it.isISOControl() || it in "\u2028\u2029\uFEFF\uFFFE\uFFFF" })
        if (line.trimEnd(' ') in listOf("---", "...")) return Header(fields, offset, ranges)
        if (line.trimStart(' ').let { it.isEmpty() || it.startsWith('#') }) continue
        val nested = line.startsWith("  ")
        if (nested && line.startsWith("  - ")) {
            require(children.isEmpty())
            val item = ValueReader(line, 4).read {}
            require(item is Property.Scalar)
            list += item.value
            fields[requireNotNull(parent)] = Property.Sequence(list)
            continue
        }
        val match = requireNotNull(field.matchEntire(if (nested) line.drop(2) else line))
        val key = match.groupValues[1]
        val colon = line.indexOf(':')
        require(colon - (if (nested) 2 else 0) <= 1024)
        val value = ValueReader(line, colon + 1).read {
            if (!nested) ranges[key] = base + it.first .. base + it.last
        }
        if (nested) {
            require(list.isEmpty() && childKeys.add(key.lowercase()))
            children[key] = requireNotNull(value)
            fields[requireNotNull(parent)] = Property.Mapping(children)
        } else {
            require(keys.add(key.lowercase()))
            childKeys.clear()
            fields[key] = value ?: Property.Invalid
            parent = key.takeIf { value == null }
            children = mutableMapOf()
            list = mutableListOf()
        }
    }
    require(start == offset)
    return Header(fields, start, ranges)
}
