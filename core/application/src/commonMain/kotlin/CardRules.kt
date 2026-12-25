package com.ifyou.axonory.forms

import com.ifyou.axonory.knowledge.*
import com.ifyou.axonory.vault.*
import com.ifyou.axonory.views.Backlog

enum class PathFlaw { NO_NAME, LONG_NAME, NOT_A_PATH, BAD_NAME, TRAILING_SPACE, NOT_PORTABLE, TAKEN }

/** What a form of either app may tell before a command is sent. The commands check everything again.
 * A field that is still empty has no flaw, the form is just not ready. */
object CardRules {
    /** A name of a file is limited to 120 bytes together with its extension. */
    private const val STEM = 117

    /** The title as the commands take it. Keyboards append a space after a suggestion. */
    fun label(title: String) = title.trim()

    fun titleFlaw(title: String, project: Boolean, board: Backlog?): TitleFlaw? = when {
        title.isEmpty() -> null
        else -> labelFlaw(label(title), project)
            ?: TitleFlaw.PROJECT_EXISTS.takeIf { project && board?.hasDescription(label(title)) == true }
    }

    /** The name follows the title until the user types another one. A long title is cut, never refused. */
    fun suggestedName(title: String, project: String?): String {
        val label = label(title)
        if (label.isEmpty()) return ""
        val line = ((if (project == null) "" else "$project — ") + label)
            .map { if (it in UNSUPPORTED) '-' else it }.joinToString("")
        return cut(FolderNames.portable(line)).trim() + ".md"
    }

    private fun cut(name: String): String {
        var end = minOf(name.length, STEM) // no character is shorter than a byte, and a pasted title may be huge
        while (end > 0 && (joined(name, end) || name.substring(0, end).encodeToByteArray().size > STEM)) end--
        // One symbol with a pile of accents may be longer than the limit.
        return if (end > 0) name.substring(0, end) else "-"
    }

    /** The cut would tear an accent or a part of an emoji from its symbol. */
    private fun joined(name: String, end: Int): Boolean {
        val next = name.getOrNull(end) ?: return false
        return next.isLowSurrogate() || next == '\u200D' || name[end - 1] == '\u200D' ||
            next.category in setOf(CharCategory.NON_SPACING_MARK, CharCategory.ENCLOSING_MARK, CharCategory.COMBINING_SPACING_MARK)
    }

    /** Strict names are the ones that the commands for cards accept. Portable names suit a folder of the user.
     * Without the board a taken path is found only by the vault. A moved note may change the case of its own name. */
    fun pathFlaw(
        vault: String, path: String, strict: Boolean, portable: Boolean, board: Backlog?, moving: Version?
    ): PathFlaw? {
        val name = path.substringAfterLast('/')
        val stem = name.dropLast(3)
        return when {
            path.isEmpty() -> null
            name.isEmpty() || name.equals(".md", ignoreCase = true) -> PathFlaw.NO_NAME
            name.encodeToByteArray().size > 120 -> PathFlaw.LONG_NAME
            !name.endsWith(".md", ignoreCase = true) || !Paths.validFolder(Paths.parent(path)) -> PathFlaw.NOT_A_PATH
            Paths.document(vault, path) == null -> PathFlaw.BAD_NAME
            strict && stem.last().isWhitespace() -> PathFlaw.TRAILING_SPACE
            strict && !validLabel(stem) -> PathFlaw.BAD_NAME
            portable && !FolderNames.valid(name) -> PathFlaw.NOT_PORTABLE
            board?.containsPath(path) == true && (moving == null || !same(moving.address.path, path)) -> PathFlaw.TAKEN
            else -> null
        }
    }

    private fun same(first: String, second: String) = nfc(first).lowercase() == nfc(second).lowercase()
}
