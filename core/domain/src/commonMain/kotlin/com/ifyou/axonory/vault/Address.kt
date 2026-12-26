package com.ifyou.axonory.vault

import com.ifyou.axonory.knowledge.FileNames
import com.ifyou.axonory.knowledge.KnowledgeNote

public enum class Status { OK, CONFLICT, FAILED, ACCESS }

/** Why a file was refused, left out or renamed. The words for the user belong to the outer layer. */
public enum class Reason {
    FOLDER_MISSING,
    FOLDER_UNREADABLE,
    FILE_MISSING,
    FILE_UNREADABLE,
    FILE_CHANGED,
    HAS_DRAFT,
    DRAFT_DIFFERS,
    PATH_TAKEN,
    FILE_EXISTS,
    BAD_NAME,
    LONG_NAME,
    NOT_PORTABLE,
    CASE_COLLISION,
    TOO_DEEP,
    NOT_A_FILE,
    BAD_TEXT,
    BAD_ATTACHMENT,
    NOT_COPIED,
    NOT_EXPORTED,
    NOT_ERASED,

    /** The note exists under another path. */
    RENAMED,

    /** The user did not want to wait for the end of a long reading. */
    STOPPED,
}

public data class Problem(val path: String, val reason: Reason, val target: String? = null) {
    /** For logs and tests only. */
    override fun toString(): String = "$path · $reason"
}

@ConsistentCopyVisibility
public data class DocumentId internal constructor(val vault: String, val path: String) {
    public val folder: String get() = path.substringBeforeLast('/', "")
    public val name: String get() = path.substringAfterLast('/')
    public val directoryKey: String get() = Paths.directoryKey(vault, folder)
    public val draftName: String get() = name.encodeToByteArray().toHexString() + ".draft"
}

/** Unsupported marks links and special files, which an import skips and reports.
 * The note is null when it could not be read or described. Its links are left out. */
public class Item(
    public val name: String,
    public val directory: Boolean,
    public val hasDraft: Boolean = false,
    public val unsupported: Boolean = false,
    public val note: KnowledgeNote? = null,
) {
    /** What a note calls itself, null when it has nothing but a technical name. */
    public val heading: String? get() = if (directory) {
        null
    } else if (note == null) {
        FileNames.readable(name)
    } else {
        note.heading
    }
}

public object Paths {
    public fun directoryKey(vault: String, folder: String): String = "${vault.length}:$vault$folder"

    public fun validName(name: String): Boolean = name.isNotBlank() && name != "." && name != ".." &&
        name.none { it.isISOControl() || it == '/' || it == '\\' } &&
        name.encodeToByteArray().decodeToString() == name

    public fun validFolder(path: String): Boolean = path.isEmpty() || path.split('/').all(::validName)

    public fun document(vault: String, path: String): DocumentId? {
        val name = path.substringAfterLast('/')
        val invalidRoot = vault.isBlank() || !validFolder(path)
        val invalidFile = !name.endsWith(".md", true) || name.encodeToByteArray().size > 120 || path.count { it == '/' } >= 64
        if (invalidRoot || invalidFile) return null
        return DocumentId(vault, path)
    }

    public fun child(folder: String, name: String): String = if (folder.isEmpty()) name else "$folder/$name"
    public fun parent(path: String): String = path.substringBeforeLast('/', "")

    public fun fromDraft(filename: String): String? = runCatching {
        if (!filename.endsWith(".draft")) return null
        filename.removeSuffix(".draft").hexToByteArray().decodeToString(throwOnInvalidSequence = true)
            .takeIf { validName(it) && it.endsWith(".md", true) }
    }.getOrNull()

    public fun listing(entries: List<Item>, drafts: List<String>): List<Item>? {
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
public object FolderNames {
    /** Names that every supported system keeps as they are. Hidden names are left to the system and the service folder. */
    public fun valid(name: String): Boolean = Paths.validName(name) && portable(name) == name

    /** The closest name that a visible vault accepts. */
    public fun portable(name: String): String {
        val clean = name.map { if (it in "\"*/:<>?\\|" || it.isISOControl()) '-' else it }.joinToString("").trim()
        val end = clean.trimEnd('.', ' ')
        return (if (end.length < clean.length) end + "-".repeat(clean.length - end.length) else clean)
            .let {
                if (it.equals(".md", true)) {
                    "-$it"
                } else if (it.startsWith('.')) {
                    "-" + it.drop(1)
                } else {
                    it
                }
            }
    }
}

public data class Version(val address: DocumentId, val noteId: String, val revision: String)
