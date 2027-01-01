package com.ifyou.axonory.forms

import com.ifyou.axonory.knowledge.FileNames
import com.ifyou.axonory.knowledge.TitleFlaw
import com.ifyou.axonory.knowledge.UNSUPPORTED
import com.ifyou.axonory.knowledge.labelFlaw
import com.ifyou.axonory.knowledge.validLabel
import com.ifyou.axonory.vault.FolderNames
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.vault.nfc
import com.ifyou.axonory.views.Backlog
import kotlin.native.HiddenFromObjC

enum class PathFlaw { NO_NAME, LONG_NAME, NOT_A_PATH, BAD_NAME, TRAILING_SPACE, NOT_PORTABLE, TAKEN, SEPARATOR, ONLY_CASE }

/** Why a new folder cannot get its name. */
enum class FolderFlaw { SEPARATOR, LONG_NAME, TOO_DEEP, NOT_PORTABLE, TAKEN }

/** One less than a note may have, so that a note fits into every folder. */
private const val MAX_FOLDER_DEPTH = 63

private val COMBINING_MARKS = setOf(
    CharCategory.NON_SPACING_MARK,
    CharCategory.ENCLOSING_MARK,
    CharCategory.COMBINING_SPACING_MARK,
)

/** What a form of either app may tell before a command is sent. The commands check everything again.
 * A field that is still empty has no flaw, the form is just not ready. */
object CardRules {
    /** A name of a file is limited to 120 bytes together with its extension. */
    private const val STEM = 117

    /** A proposed title fits a row of a list. The user may type a longer one. */
    private const val TITLE = 80

    /** The title as the commands take it. Keyboards append a space after a suggestion. */
    fun label(title: String) = title.trim()

    /** A title made of what a note calls itself. A long line ends after a whole word. Empty when nothing can serve as a title. */
    fun suggestedTitle(heading: String?): String {
        val line = heading.orEmpty().map { if (it.isISOControl() || it in UNSUPPORTED) ' ' else it }.joinToString("").trim()
        val title = if (line.length <= TITLE) {
            line
        } else {
            var end = TITLE
            while (end > 0 && joined(line, end)) end--
            val word = line.lastIndexOf(' ', end)
            line.take(if (word > TITLE / 2) word else end).trimEnd { it.isWhitespace() || it in ",;:-–—" }
        }
        return title.takeIf { labelFlaw(it) == null }.orEmpty()
    }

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

    /** What to offer for a note that gets this title. A readable name was somebody's choice and stays,
     * a technical one gives way to the title. A number keeps notes with one title apart. */
    fun filedName(title: String, project: String?, note: Version, board: Backlog?): String {
        val now = note.address.name
        if (!FileNames.technical(now)) return now
        val name = suggestedName(title, project)
        if (name.isEmpty()) return ""
        fun free(name: String) = Paths.child(note.address.folder, name).let {
            same(it, note.address.path) || board?.containsPath(it) != true
        }
        return if (free(name)) {
            name
        } else {
            generateSequence(2) { it + 1 }.map { " $it.md" }
                .map { cut(name.dropLast(3), STEM + 3 - it.length).trim() + it }.first(::free)
        }
    }

    /** The name as it was typed, with the extension that people leave out. */
    fun fileName(typed: String) = typed.trim().let { if (it.isEmpty() || it.endsWith(".md", ignoreCase = true)) it else "$it.md" }

    /** Why a note cannot get this name in its own folder. The present name is always fine. */
    fun nameFlaw(typed: String, note: Version, portable: Boolean, board: Backlog?): PathFlaw? {
        val name = fileName(typed)
        return when {
            name == note.address.name -> null
            name.any { it in "/\\" } -> PathFlaw.SEPARATOR
            name.isEmpty() -> null
            else -> pathFlaw(note.address.vault, Paths.child(note.address.folder, name), true, portable, board, note)
        }
    }

    /** The beginning of a name within the limit in bytes. */
    @HiddenFromObjC
    fun cut(name: String, limit: Int = STEM): String {
        var end = minOf(name.length, limit) // no character is shorter than a byte, and a pasted title may be huge
        while (end > 0 && (joined(name, end) || name.substring(0, end).encodeToByteArray().size > limit)) end--
        // One symbol with a pile of accents may be longer than the limit.
        return if (end > 0) name.substring(0, end) else "-"
    }

    /** The cut would tear an accent or a part of an emoji from its symbol. */
    private fun joined(name: String, end: Int): Boolean {
        if (end > 0 && name[end - 1].isHighSurrogate()) return true
        val next = name.getOrNull(end) ?: return false
        return next.isLowSurrogate() || next == '\u200D' || name[end - 1] == '\u200D' ||
            next.category in COMBINING_MARKS
    }

    /** Strict names are the ones that the commands for cards accept. Portable names suit a folder of the user.
     * Without the board a taken path is found only by the vault. A moved note may change the case of its own name,
     * but not in a folder of the user: most disks take both names for one file. */
    fun pathFlaw(vault: String, path: String, strict: Boolean, portable: Boolean, board: Backlog?, moving: Version?): PathFlaw? {
        if (path.isEmpty()) return null
        val name = path.substringAfterLast('/')
        val stem = name.dropLast(3)
        val structuralFlaw = structuralPathFlaw(vault, path, name)
        if (structuralFlaw != null) return structuralFlaw
        if (strict) {
            if (stem.last().isWhitespace()) return PathFlaw.TRAILING_SPACE
            if (!validLabel(stem)) return PathFlaw.BAD_NAME
        }
        return collisionPathFlaw(path, name, portable, board, moving)
    }

    /** Whether a folder with this path would lie too deep. */
    @HiddenFromObjC
    fun tooDeep(path: String) = path.count { it == '/' } >= MAX_FOLDER_DEPTH

    /** The rules are the same in every vault. A name that only a file unknown to the vault has is found by the vault itself. */
    fun folderFlaw(name: String, parent: String, board: Backlog?): FolderFlaw? {
        val path = Paths.child(parent, name)
        return when {
            name.isEmpty() -> null
            name.any { it in "/\\" } -> FolderFlaw.SEPARATOR
            !Paths.validFolder(path) && Paths.validName(name) -> FolderFlaw.LONG_NAME
            !FolderNames.valid(name) -> FolderFlaw.NOT_PORTABLE
            tooDeep(path) -> FolderFlaw.TOO_DEEP
            board != null && (board.containsPath(path) || board.folders.any { same(it, path) }) -> FolderFlaw.TAKEN
            else -> null
        }
    }

    private fun structuralPathFlaw(vault: String, path: String, name: String): PathFlaw? = when {
        name.isEmpty() || name.equals(".md", ignoreCase = true) -> PathFlaw.NO_NAME
        name.encodeToByteArray().size > 120 -> PathFlaw.LONG_NAME
        !name.endsWith(".md", ignoreCase = true) || !Paths.validFolder(Paths.parent(path)) -> PathFlaw.NOT_A_PATH
        Paths.document(vault, path) == null -> PathFlaw.BAD_NAME
        else -> null
    }

    private fun collisionPathFlaw(path: String, name: String, portable: Boolean, board: Backlog?, moving: Version?): PathFlaw? {
        val isTaken = board?.containsPath(path) == true && (moving == null || !same(moving.address.path, path))
        val isOnlyCaseChange = portable && moving != null && moving.address.path != path && same(moving.address.path, path)
        return when {
            portable && !FolderNames.valid(name) -> PathFlaw.NOT_PORTABLE
            isTaken -> PathFlaw.TAKEN
            isOnlyCaseChange -> PathFlaw.ONLY_CASE
            else -> null
        }
    }

    private fun same(first: String, second: String) = nfc(first).lowercase() == nfc(second).lowercase()
}
