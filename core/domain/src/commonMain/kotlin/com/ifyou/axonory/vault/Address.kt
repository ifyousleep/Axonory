package com.ifyou.axonory.vault

import com.ifyou.axonory.knowledge.FileNames
import com.ifyou.axonory.knowledge.KnowledgeNote

enum class Status { OK, CONFLICT, FAILED, ACCESS }

/** Why a file was refused, left out or renamed. The words for the user belong to the outer layer. */
enum class Reason {
    FOLDER_MISSING, FOLDER_UNREADABLE, FILE_MISSING, FILE_UNREADABLE, FILE_CHANGED, HAS_DRAFT, DRAFT_DIFFERS,
    PATH_TAKEN, FILE_EXISTS, BAD_NAME, LONG_NAME, NOT_PORTABLE, CASE_COLLISION, TOO_DEEP,
    NOT_A_FILE, BAD_TEXT, BAD_ATTACHMENT, NOT_COPIED, NOT_EXPORTED, NOT_ERASED,
    /** The note exists under another path. */
    RENAMED,
    /** The user did not want to wait for the end of a long reading. */
    STOPPED
}

data class Problem(val path: String, val reason: Reason, val target: String? = null) {
    /** For logs and tests only. */
    override fun toString() = "$path · $reason"
}

@ConsistentCopyVisibility
data class DocumentId internal constructor(val vault: String, val path: String) {
    val folder get() = path.substringBeforeLast('/', "")
    val name get() = path.substringAfterLast('/')
    val directoryKey get() = Paths.directoryKey(vault, folder)
    val draftName get() = name.encodeToByteArray().toHexString() + ".draft"
}

/** Unsupported marks links and special files, which an import skips and reports.
 * The note is null when it could not be read or described. Its links are left out. */
class Item(
    val name: String, val directory: Boolean, val hasDraft: Boolean = false, val unsupported: Boolean = false,
    val note: KnowledgeNote? = null
) {
    /** What a note calls itself, null when it has nothing but a technical name. */
    val heading get() = if (directory) null else if (note == null) FileNames.readable(name) else note.heading
}

object Paths {
    fun directoryKey(vault: String, folder: String) = "${vault.length}:$vault$folder"

    fun validName(name: String): Boolean =
        name.isNotBlank() && name != "." && name != ".." &&
            name.none { it.isISOControl() || it == '/' || it == '\\' } &&
            name.encodeToByteArray().decodeToString() == name

    fun validFolder(path: String) = path.isEmpty() || path.split('/').all(::validName)

    fun document(vault: String, path: String): DocumentId? {
        val name = path.substringAfterLast('/')
        val invalidRoot = vault.isBlank() || !validFolder(path)
        val invalidFile = !name.endsWith(".md", true) || name.encodeToByteArray().size > 120 || path.count { it == '/' } >= 64
        if (invalidRoot || invalidFile) return null
        return DocumentId(vault, path)
    }

    fun child(folder: String, name: String) = if (folder.isEmpty()) name else "$folder/$name"
    fun parent(path: String) = path.substringBeforeLast('/', "")

    fun fromDraft(filename: String): String? = runCatching {
        if (!filename.endsWith(".draft")) return null
        filename.removeSuffix(".draft").hexToByteArray().decodeToString(throwOnInvalidSequence = true)
            .takeIf { validName(it) && it.endsWith(".md", true) }
    }.getOrNull()

    fun listing(entries: List<Item>, drafts: List<String>): List<Item>? {
        val names = entries.map { it.name.lowercase() }
        if (names.distinct().size != names.size) return null
        val files = entries.filter { validName(it.name) && (it.directory || it.name.endsWith(".md", true)) }
            .associateBy { it.name }.toMutableMap()
        for (name in drafts) {
            if (!validName(name) || !name.endsWith(".md", true) || files[name]?.directory == true) return null
            files[name] = Item(name, false, true)
        }
        if (files.keys.map { it.lowercase() }.distinct().size != files.size) return null
        return files.values.sortedWith(compareBy({ !it.directory }, { it.name }))
    }
}

/** Names in a folder that other programs and systems see too. */
object FolderNames {
    /** Names that every supported system keeps as they are. Hidden names are left to the system and the service folder. */
    fun valid(name: String) = Paths.validName(name) && portable(name) == name

    /** The closest name that a visible vault accepts. */
    fun portable(name: String): String {
        val clean = name.map { if (it in "\"*/:<>?\\|" || it.isISOControl()) '-' else it }.joinToString("").trim()
        val end = clean.trimEnd('.', ' ')
        return (if (end.length < clean.length) end + "-".repeat(clean.length - end.length) else clean)
            .let { if (it.equals(".md", true)) "-$it" else if (it.startsWith('.')) "-" + it.drop(1) else it }
    }
}

data class Version(val address: DocumentId, val noteId: String, val revision: String)
