package com.ifyou.axonory.presentation

import com.ifyou.axonory.vault.nfc
import kotlin.text.unicode.ExperimentalUnicodeApi
import kotlin.text.unicode.category
import kotlin.text.unicode.codePointAt
import kotlin.text.unicode.isLetterOrDigit
import kotlin.text.unicode.uppercase

/** Fixed order of tints shared between Android and macOS. Amber is reserved for attention. */
enum class ProjectShade { TEAL, PLUM, SKY, ROSE }

private const val KEYCAP = 0x20E3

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

/** First letter or digit across all Unicode planes with any combining marks attached, skipping emoji and unpaired surrogates. */
@OptIn(ExperimentalUnicodeApi::class)
fun projectInitial(project: String): String {
    val text = nfc(project)
    var i = 0
    while (i < text.length) {
        val cp = text.codePointAt(i)
        val next = i + cp.size
        if (cp.isLetterOrDigit()) {
            var end = next
            var keycap = false
            while (end < text.length) {
                val mark = text.codePointAt(end)
                if (mark.category !in COMBINING) break
                if (mark.code == KEYCAP) keycap = true
                end += mark.size
            }
            if (!keycap) {
                return if (end == next) cp.uppercase() else cp.uppercase() + text.substring(next, end)
            }
            i = end
        } else {
            i = next
        }
    }
    return "#"
}
