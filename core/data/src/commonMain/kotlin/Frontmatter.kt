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

private const val BLANK = " \t"
private const val INDICATORS = ",[]{}#&*!|>'\"%@`"
private val empty = setOf("~", "null", "Null", "NULL")
private fun String.blank() = all { it in BLANK }
/** Blank lines and those with nothing but a comment. */
private fun String.silent() = trimStart(' ', '\t').let { it.isEmpty() || it.startsWith('#') }

/** The app works with values of one line. Others belong to the user and are left alone. */
private fun line(value: String): Property {
    val broken = value.indices.any {
        val c = value[it]
        c.isISOControl() || c in "\u2028\u2029" ||
            c.isHighSurrogate() && value.getOrNull(it + 1)?.isLowSurrogate() != true ||
            c.isLowSurrogate() && value.getOrNull(it - 1)?.isHighSurrogate() != true
    }
    return if (broken) Property.Invalid else Property.Scalar(value)
}

/** The span covers the raw text between the quotes, the value has escapes resolved. */
private class Token(val span: IntRange, val value: String, val plain: Boolean)

/** YAML as Obsidian and people write it. Quotes are consumed before looking for comments or commas.
 * A sound value that the app cannot use is Invalid, and only a broken one stops the reading of the header. */
private class ValueReader(private val line: String, var pos: Int) {
    private fun spaces() {
        while (pos < line.length && line[pos] in BLANK) pos++
    }

    private fun comment() = line[pos] == '#' && (pos == 0 || line[pos - 1] in BLANK)

    private fun quoted(): Token {
        val quote = line[pos]
        val start = ++pos
        val value = StringBuilder()
        while (true) {
            val next = line[pos]
            if (next == quote) {
                if (quote == '"' || line.getOrNull(pos + 1) != quote) break
                pos++ // '' inside single quotes
            } else if (quote == '"' && next == '\\') {
                pos++
                escaped(value)
                continue
            }
            value.append(next)
            pos++
        }
        return Token(start until pos++, value.toString(), false)
    }

    private fun escaped(value: StringBuilder) {
        val sign = line[pos++]
        val size = when (sign) { 'x' -> 2; 'u' -> 4; 'U' -> 8; else -> 0 }
        if (size == 0) {
            val at = "0abt\tnvfre \"/\\N_LP".indexOf(sign)
            require(at >= 0)
            value.append("\u0000\u0007\b\t\t\n\u000B\u000C\r\u001B \"/\\\u0085\u00A0\u2028\u2029"[at])
            return
        }
        val digits = line.substring(pos, pos + size)
        require(digits.all { it in '0'..'9' || it.lowercaseChar() in 'a'..'f' })
        pos += size
        val code = digits.toLong(16)
        require(code <= 0x10FFFF)
        if (code < 0x10000) value.append(code.toInt().toChar())
        else (code.toInt() - 0x10000).let { value.append((0xD800 + (it shr 10)).toChar()).append((0xDC00 + (it and 0x3FF)).toChar()) }
    }

    /** Commas and brackets end a plain value only between [ and ]. */
    private fun scalar(inList: Boolean): Token {
        spaces()
        val first = line[pos]
        if (first == '\'' || first == '"') return quoted()
        val next = line.getOrNull(pos + 1)
        require(first !in INDICATORS && (first !in "-?:" || next != null && next !in BLANK && !(inList && next in ",[]{}")))
        val start = pos
        while (pos < line.length && !comment() && !(inList && line[pos] in ",[]{}")) pos++
        val raw = line.substring(start, pos).trimEnd(' ', '\t')
        require(": " !in raw && ":\t" !in raw && !raw.endsWith(':'))
        return Token(start until start + raw.length, raw, true)
    }

    /** Moves behind the bracket that closes the one here. True for a list of single values. */
    private fun balanced(): Boolean {
        val open = StringBuilder()
        var single = line[pos] == '['
        var fresh = true // quotes mean something only where a value starts
        do {
            val next = line[pos]
            require(!comment())
            if (next in "'\"" && fresh) {
                quoted()
                fresh = false
                continue
            }
            when (next) {
                '[', '{' -> { if (open.isNotEmpty()) single = false; open.append(if (next == '[') ']' else '}') }
                ']', '}' -> { require(open.last() == next); open.deleteAt(open.length - 1) }
                ':' -> if (line.getOrNull(pos + 1)?.let { it in BLANK } == true) single = false
            }
            if (next !in BLANK) fresh = next in "[{,:"
            pos++
        } while (open.isNotEmpty())
        return single
    }

    private fun flow(): Property {
        val start = pos
        if (!balanced()) return Property.Invalid
        pos = start + 1
        val items = mutableListOf<Property?>()
        spaces()
        while (line[pos] != ']') {
            items += scalar(true).property()
            spaces()
            if (line[pos] != ']') require(line[pos++] == ',')
            spaces()
        }
        pos++
        return sequence(items)
    }

    private fun Token.property() = if (plain && value in empty) null else line(value)

    /** Null when nothing is written there. */
    fun read(record: (IntRange) -> Unit = {}): Property? {
        spaces()
        if (pos == line.length || comment()) return null
        val value = if (line[pos] in "[{") flow() else scalar(false).let { token ->
            token.property().also { if (it is Property.Scalar) record(token.span) }
        }
        spaces()
        require(pos == line.length || comment())
        return value
    }

    /** The name of a property. The position moves behind its colon. */
    fun key(): String {
        val start = pos
        val name = if (line[pos] in "'\"") quoted().value.also { spaces() } else {
            require(line[pos] !in INDICATORS && (line[pos] !in "-?:" || line.getOrNull(pos + 1)?.let { it !in BLANK } == true))
            while (line[pos] != ':' || line.getOrNull(pos + 1)?.let { it !in BLANK } == true) {
                require(!comment())
                pos++
            }
            line.substring(start, pos).trimEnd(' ', '\t')
        }
        require(line[pos] == ':' && line.getOrNull(pos + 1).let { it == null || it in BLANK } && pos - start <= 1024)
        pos++
        return name
    }

    /** Whether something is written before a comment. */
    fun more(): Boolean {
        spaces()
        return pos < line.length && !comment()
    }
}

/** An empty item says nothing. One that cannot be used spoils the list. */
private fun sequence(items: List<Property?>): Property =
    if (Property.Invalid in items) Property.Invalid else Property.Sequence(items.mapNotNull { (it as? Property.Scalar)?.value })

private fun String.item() = this == "-" || startsWith("- ") || startsWith("-\t")

/** One level under a property: a list or named values. Deeper levels are sound, but nothing here needs them. */
private fun nested(lines: List<String>): Property {
    val rows = lines.filterNot { it.silent() }
    if (rows.isEmpty()) return Property.Invalid
    fun depth(row: String) = row.indexOfFirst { it != ' ' }.also { require(row[it] != '\t') }
    val indent = depth(rows[0])
    val list = rows[0].drop(indent).item()
    val items = mutableListOf<Property?>()
    val fields = mutableMapOf<String, Property>()
    val names = mutableSetOf<String>()
    var deep = false
    for (row in rows) {
        val at = depth(row)
        require(at >= indent)
        if (at > indent) {
            deep = true
            continue
        }
        val text = row.drop(indent)
        require(text.item() == list)
        if (list) {
            val inner = text.drop(1).trimStart(' ', '\t')
            val branch = inner.item() || inner.startsWith('|') || inner.startsWith('>') ||
                runCatching { ValueReader(inner, 0).key() }.isSuccess
            if (branch) deep = true else items += ValueReader(text, 1).read()
        } else {
            val reader = ValueReader(text, 0)
            val key = reader.key()
            require(names.add(key.lowercase()))
            if (reader.more() && text[reader.pos] in "|>") deep = true
            else fields[key] = reader.read() ?: Property.Invalid
        }
    }
    return if (deep) Property.Invalid else if (list) sequence(items) else Property.Mapping(fields)
}

private val block = Regex("[|>](?:[1-9][+-]?|[+-][1-9]?)?(?:[ \t]+(?:#.*)?)?")

/** A text in lines of its own. Obsidian folds a long value this way, and that one is a single line again. */
private fun folded(head: String, lines: List<String>): Property {
    require(block.matches(head))
    val rows = lines.dropLastWhile { it.blank() }
    val indent = rows.firstOrNull()?.indexOfFirst { it != ' ' } ?: return Property.Invalid
    val plain = rows.all { !it.blank() && it.indexOfFirst { c -> c != ' ' } == indent && it[indent] != '\t' }
    return if (plain && head.trimEnd(' ', '\t') == ">-") line(rows.joinToString(" ") { it.drop(indent) }) else Property.Invalid
}

/** A value that goes on in the next lines. */
private fun joined(first: String, lines: List<String>): Property {
    require(lines.none { it.silent() } && " #" !in first && "\t#" !in first)
    require(lines.dropLast(1).none { " #" in it || "\t#" in it })
    // An escaped line break joins without a space. Nobody writes it by hand.
    if ((listOf(first) + lines.dropLast(1)).any { it.endsWith('\\') }) return Property.Invalid
    return ValueReader((listOf(first) + lines).joinToString(" ") { it.trim(' ', '\t') }, 0).read() ?: Property.Invalid
}

internal fun parseHeader(source: String): Header? = try {
    readHeader(source)
} catch (_: IllegalArgumentException) {
    null
} catch (_: IndexOutOfBoundsException) {
    null
}

/** Only comments, keys and items of a list may stand at the very left. All the rest belongs to the key above,
 * so a value that is not understood cannot hide where the next one begins. */
private fun readHeader(source: String): Header {
    val start = if (source.startsWith('\uFEFF')) 1 else 0
    val body = bodyStart(source)
    val fields = mutableMapOf<String, Property>()
    val ranges = mutableMapOf<String, IntRange>()
    // Without the closing line the first one is a rule above the text.
    if (body == start) return Header(fields, start, ranges)
    require(body - start <= 65536)
    val lines = mutableListOf<Pair<Int, String>>()
    var offset = source.indexOf('\n', start) + 1
    while (offset < body) {
        val end = source.indexOf('\n', offset).let { if (it < 0) source.length else it }
        val line = source.substring(offset, end).removeSuffix("\r")
        require(line.length <= 8192 && line.none { it.isISOControl() && it != '\t' || it in "\u2028\u2029\uFEFF\uFFFE\uFFFF" })
        lines += offset to line
        offset = end + 1
    }
    lines.removeAt(lines.lastIndex) // the closing line
    val keys = mutableSetOf<String>()
    var next = 0
    while (next < lines.size) {
        val (base, line) = lines[next++]
        if (line.silent()) continue
        require(line[0] !in BLANK)
        val reader = ValueReader(line, 0)
        val key = reader.key()
        require(keys.add(key.lowercase()))
        val written = reader.more()
        val from = next
        while (next < lines.size && lines[next].second.let { it.blank() || it[0] in BLANK || !written && (it.item() || it[0] == '#') }) next++
        val below = lines.subList(from, next).map { it.second }
        val rest = line.drop(reader.pos)
        fields[key] = when {
            !written -> nested(below)
            rest[0] in "|>" -> folded(rest, below)
            below.all { it.silent() } -> reader.read { ranges[key] = base + it.first .. base + it.last } ?: Property.Invalid
            else -> joined(rest, below.dropLastWhile { it.silent() })
        }
    }
    return Header(fields, body, ranges)
}
