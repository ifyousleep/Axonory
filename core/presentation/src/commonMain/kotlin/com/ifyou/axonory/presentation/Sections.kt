package com.ifyou.axonory.presentation

import com.ifyou.axonory.vault.nfc
import kotlin.native.HiddenFromObjC

/** The words of a heading. Links write them with hyphens or without signs. */
private fun headingKey(text: String) = nfc(text).lowercase().map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("")
    .split(' ').filter { it.isNotEmpty() }

/** The block that a link means by its heading. Every # goes on below the last heading. The title that a page shows above the text
 * stands for its beginning. Null when there is no such heading, or the link means a paragraph. */
@HiddenFromObjC
fun section(blocks: List<MarkdownBlock>, title: String?, heading: String): Int? {
    val parts = heading.split('#').filter { it.isNotBlank() }
    val steps = parts.map(::headingKey)
    if (steps.isEmpty() || steps.any { it.isEmpty() } || parts.last().trim().startsWith('^')) return null
    fun follow(steps: List<List<String>>): Int? {
        var at = -1
        for (step in steps) {
            at = (at + 1..blocks.lastIndex).find { blocks[it].kind == MarkdownKind.HEADING && headingKey(blocks[it].text) == step }
                ?: return null
        }
        return maxOf(at, 0)
    }
    return follow(steps) ?: if (title != null && steps.first() == headingKey(title)) follow(steps.drop(1)) else null
}
