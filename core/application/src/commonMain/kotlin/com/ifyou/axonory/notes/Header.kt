package com.ifyou.axonory.notes

/** Where the text begins behind the header, whose comments, unknown keys and line ends nobody reads here. */
fun bodyStart(text: String): Int {
    val start = if (text.startsWith('\uFEFF')) 1 else 0
    var offset = start
    while (offset < text.length) {
        val end = text.indexOf('\n', offset).let { if (it < 0) text.length else it }
        val line = text.substring(offset, end).removeSuffix("\r").trimEnd(' ', '\t')
        val next = minOf(end + 1, text.length)
        if (offset == start) {
            if (line != "---") return start
        } else if (line == "---" || line == "...") {
            return next
        }
        offset = next
    }
    return start
}
