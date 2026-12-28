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

    override fun equals(other: Any?): Boolean = other is Item &&
        name == other.name &&
        directory == other.directory &&
        hasDraft == other.hasDraft &&
        unsupported == other.unsupported &&
        note == other.note

    override fun hashCode(): Int = listOf(name, directory, hasDraft, unsupported, note).hashCode()
}

private const val MAX_SEGMENT_BYTES = 255
private const val MAX_NOTE_NAME_BYTES = 120
private val WINDOWS_RESERVED = setOf(
    "CON",
    "PRN",
    "AUX",
    "NUL",
    "COM1",
    "COM2",
    "COM3",
    "COM4",
    "COM5",
    "COM6",
    "COM7",
    "COM8",
    "COM9",
    "LPT1",
    "LPT2",
    "LPT3",
    "LPT4",
    "LPT5",
    "LPT6",
    "LPT7",
    "LPT8",
    "LPT9",
)

private fun hasUnpairedSurrogate(text: String): Boolean {
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if (c.isHighSurrogate()) {
            if (i + 1 >= text.length || !text[i + 1].isLowSurrogate()) return true
            i += 2
            continue
        }
        if (c.isLowSurrogate()) return true
        i++
    }
    return false
}

private fun replaceUnpairedSurrogates(text: String): String = buildString(text.length) {
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if (c.isHighSurrogate()) {
            if (i + 1 < text.length && text[i + 1].isLowSurrogate()) {
                append(c)
                append(text[i + 1])
                i += 2
            } else {
                append('-')
                i++
            }
        } else if (c.isLowSurrogate()) {
            append('-')
            i++
        } else {
            append(c)
            i++
        }
    }
}

public object Paths {
    public fun directoryKey(vault: String, folder: String): String = "${vault.length}:$vault$folder"

    public fun validName(name: String): Boolean = name.isNotBlank() && name != "." && name != ".." &&
        name.none { it.isISOControl() || it == '/' || it == '\\' || it in "\u2028\u2029\uFEFF\uFFFE\uFFFF" } &&
        !hasUnpairedSurrogate(name)

    public fun validFolder(path: String): Boolean = path.isEmpty() ||
        path.split('/').all { validName(it) && it.encodeToByteArray().size <= MAX_SEGMENT_BYTES }

    public fun document(vault: String, path: String): DocumentId? {
        val name = path.substringAfterLast('/')
        val invalidRoot = vault.isBlank() || !validFolder(path)
        val invalidFile =
            !name.endsWith(".md", true) || name.encodeToByteArray().size > MAX_NOTE_NAME_BYTES || path.count { it == '/' } >= 64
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
        val names = entries.map { nfc(it.name).lowercase() }
        if (names.distinct().size != names.size) return null
        val files = entries.filter { validName(it.name) && (it.directory || it.name.endsWith(".md", true)) }
            .associateBy { it.name }.toMutableMap()
        for (name in drafts) {
            if (!validName(name) || !name.endsWith(".md", true) || files[name]?.directory == true) return null
            val existing = files[name]
            files[name] = Item(
                name = name,
                directory = false,
                hasDraft = true,
                unsupported = existing?.unsupported == true,
                note = existing?.note,
            )
        }
        if (files.keys.map { nfc(it).lowercase() }.distinct().size != files.size) return null
        return files.values.sortedWith(compareBy({ !it.directory }, { it.name }))
    }
}

/** Names in a folder that other programs and systems see too. */
public object FolderNames {
    /** Names that every supported system keeps as they are. Hidden names are left to the system and the service folder. */
    public fun valid(name: String): Boolean = Paths.validName(name) && portable(name) == name

    /** The closest name that a visible vault accepts. */
    public fun portable(name: String): String {
        val clean = replaceUnpairedSurrogates(name)
            .map { if (it in "\"*/:<>?\\|" || it.isISOControl() || it in "\u2028\u2029\uFEFF\uFFFE\uFFFF") '-' else it }
            .joinToString("").trim()
        val end = clean.trimEnd('.', ' ')
        val trimmed = if (end.length < clean.length) end + "-".repeat(clean.length - end.length) else clean
        val hiddenSafe = when {
            trimmed.equals(".md", true) -> "-$trimmed"
            trimmed.startsWith('.') -> "-" + trimmed.drop(1)
            else -> trimmed
        }
        val base = hiddenSafe.substringBefore('.').uppercase()
        return if (base in WINDOWS_RESERVED) "-$hiddenSafe" else hiddenSafe
    }
}

public data class Version(val address: DocumentId, val noteId: String, val revision: String)
