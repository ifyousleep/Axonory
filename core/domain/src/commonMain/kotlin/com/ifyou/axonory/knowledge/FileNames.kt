package com.ifyou.axonory.knowledge

/** Names of files as a person sees them. */
public object FileNames {
    private val technical = Regex("(inbox-)?[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}", RegexOption.IGNORE_CASE)

    private fun stem(name: String) = if (name.endsWith(".md", true)) name.dropLast(3) else name

    /** Such a name was given by the app and tells a person nothing. */
    public fun technical(name: String): Boolean = technical.matches(stem(name))

    /** The name without its extension. Null when it cannot serve as a title. */
    public fun readable(name: String): String? = stem(name).trim().takeIf { it.isNotEmpty() && !technical(name) }
}
