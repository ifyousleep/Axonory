package com.ifyou.axonory.presentation

import com.ifyou.axonory.vault.nfc

/** Fixed order of tints shared between Android and macOS. Amber is reserved for attention. */
enum class ProjectShade { TEAL, PLUM, SKY, ROSE }

private val COMBINING = setOf(
    CharCategory.NON_SPACING_MARK,
    CharCategory.COMBINING_SPACING_MARK,
    CharCategory.ENCLOSING_MARK,
)

/**
 * Which tint a project has. Both apps give it the same one, whatever the case and the Unicode form of its name.
 * The hash of a string is not the same on every platform, so it is worked out here.
 */
fun projectShade(project: String): ProjectShade {
    val hash = nfc(project).lowercase().fold(0) { acc, char -> 31 * acc + char.code }
    // The low bits alone tell little about a short name.
    return ProjectShade.entries[(hash xor (hash ushr 20)).mod(ProjectShade.entries.size)]
}

/** First letter or digit with any combining marks attached, skipping surrogate pairs such as emoji. */
fun projectInitial(project: String): String {
    val text = nfc(project)
    var i = 0
    while (i < text.length) {
        val ch = text[i]
        val pair = ch.isHighSurrogate() && text.getOrNull(i + 1)?.isLowSurrogate() == true
        if (pair) {
            i += 2
        } else if (ch.isLetterOrDigit()) {
            var end = i + 1
            while (end < text.length && text[end].category in COMBINING) end++
            return text.substring(i, end).uppercase()
        } else {
            i++
        }
    }
    return "#"
}
