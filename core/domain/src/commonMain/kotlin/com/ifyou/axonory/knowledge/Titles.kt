package com.ifyou.axonory.knowledge

import kotlin.native.HiddenFromObjC

/** Names of files as a person sees them. */
public object FileNames {
    private val technical = Regex("(inbox-)?[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}", RegexOption.IGNORE_CASE)

    private fun stem(name: String) = if (name.endsWith(".md", true)) name.dropLast(3) else name

    /** Such a name was given by the app and tells a person nothing. */
    public fun technical(name: String): Boolean = technical.matches(stem(name))

    /** The name without its extension. Null when it cannot serve as a title. */
    public fun readable(name: String): String? = stem(name).trim().takeIf { it.isNotEmpty() && !technical(name) }
}

private const val LEAD = 120
private val block = Regex("""^(?:#{1,6}\s+|>\s*|[-*+]\s+(?:\[[ xX]]\s+)?|\d{1,9}[.)]\s+)+""")
private val wiki = Regex("""!?\[\[([^\[\]|]+)(?:\|([^\[\]]+))?]]""")
private val link = Regex("""!?\[([^\[\]]+)]\([^()\s]*\)""")
private val marks = Regex("""\*\*|__|~~|`""")

/** The first line of a text that says something, without the signs of Markdown. Only the beginning is looked at. */
@HiddenFromObjC
public fun leadLine(text: String): String? = text.take(4096).lineSequence().filterNot { it.trimStart().startsWith("```") }.map { raw ->
    raw.trim().take(4 * LEAD).replace(block, "")
        .replace(wiki) { it.groupValues[2].ifEmpty { it.groupValues[1] } }
        .replace(link) { it.groupValues[1] }
        .replace(marks, "").trim()
}.firstOrNull { line -> line.any { it.isLetterOrDigit() || it.isSurrogate() } }?.take(LEAD)?.dropLastWhile { it.isHighSurrogate() }?.trim()
