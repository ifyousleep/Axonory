package com.ifyou.axonory.storage

import com.ifyou.axonory.vault.Item
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Status

class FileValue(val text: String?)

/** Confined to a serial worker. Missing differs from unreadable.
 * put stages, compares immediately before publication and verifies after publication.
 * Null expected means exclusive creation, null value removes any file but the registry. Binary payloads use Base64 across the bridge.
 *
 * A private vault is one flat directory with a UUID for every name. In a visible vault the user has chosen the folder:
 * a name that starts with a slash is the path of a note there, every other name belongs to the service folder.
 * Drafts always stay on the device. */
interface WorkingFiles {
    val identity: String
    val visible: Boolean

    /** Make one new directory of a visible vault. */
    @Throws(Exception::class)
    fun mkdir(path: String): Status
    fun digest(text: String): String

    @Throws(Exception::class)
    fun fetch(name: String): FileValue

    @Throws(Exception::class)
    fun put(name: String, expected: String?, value: String?): Status
}

/** New folders of a visible vault get their names with something of ours already in them. */
interface StagedFolders {
    /** Gives a directory its name together with what is in it. Never overwrites: a name that is taken is a conflict. */
    @Throws(Exception::class)
    fun publish(stage: String, path: String): Status

    /** Removes an empty directory. */
    @Throws(Exception::class)
    fun rmdir(path: String): Status
}

/** Storage where every access is slow, so a scan asks for all its files at once. */
interface BatchFiles {
    /** Names that cannot be read are left out. */
    fun fetchAll(names: List<String>): Map<String, FileValue>
}

/** Storage that overwrites unreferenced backup slots in place without reading the old slot first. */
interface UncheckedSlots {
    @Throws(Exception::class)
    fun putSlot(name: String, value: String): Status
}

/** Storage that tells a changed file from an unchanged one without reading it. Only showing notes relies on this,
 * a write always compares the contents. */
interface StampedFiles {
    /** What changes together with the contents of a file. Left out: files that are missing or cannot be looked at, and
     * files changed so recently that the next change could keep the stamp. Those are read. */
    fun stamps(names: List<String>): Map<String, String>

    /** Names of all drafts on this device. */
    @Throws(Exception::class)
    fun drafts(): List<String>

    /** Descriptions of the notes, kept on this device only. They may be lost at any time. */
    fun recall(): String?
    fun remember(data: String)
}

/** Derived full-text search index kept on this device only. May be lost or ignored at any time.
 * Each part is a file of its own, see [VaultFolder.search]. */
interface SearchFiles {
    fun recallSearch(part: Int): String?

    /** True only when the new text is in place. After any other answer, or a failure, the old one may still hold words of
     * removed notes, so the part is written again. */
    fun rememberSearch(part: Int, data: String): Boolean
}

/** Storage that finds out whether files are there without reading them. */
interface ListedFiles {
    /** Those of these names that certainly have no file. One that cannot be looked at is not among them. */
    fun missing(names: List<String>): Set<String>
}

/** Storage that can show that it is new. A backup is restored into nothing else. */
interface StagingFiles {
    /** Names of everything that is there: hidden files, links, folders and caches too. In a visible vault also what lies in the
     * service folder and in the private files on the device, but not the service folder itself. */
    @Throws(Exception::class)
    fun leftovers(): List<String>
}

internal fun WorkingFiles.get(name: String) = fetch(name).text

interface ImportSource {
    /** The source that its private checkpoints belong to. */
    val identity: String get() = ""

    /** Private checkpoint written by a plain-file editor, scoped to this source and path. */
    @Throws(Exception::class)
    fun privateDraft(path: String): FileValue = FileValue(null)

    @Throws(Exception::class)
    fun childrenAt(folder: String): List<Item>

    @Throws(Exception::class)
    fun load(path: String, binary: Boolean): String
}

interface ExportTarget {
    /** Each entry must be new, including directories. */
    @Throws(Exception::class)
    fun add(path: String, binary: Boolean, data: String?): Status
}

/** What a folder must hold to be opened again as the same vault. */
object VaultFolder {
    /** Registry, revisions and previous versions. Travels together with the notes. */
    const val SERVICE = ".axonory"

    /** All rows of the registry as they were a while ago, and what has changed since then. See Registry. */
    const val INDEX = "index"
    const val LOG = "log"
    fun registry(name: String) = name == INDEX || name == LOG

    /** One of the two slots for the previous version of a note. */
    fun previous(name: String) = !name.startsWith('/') && (name.endsWith(".0") || name.endsWith(".1"))

    /** A new folder before it gets its name, next to its place. Only the step with this row makes one. */
    internal fun stage(row: Entry) = Paths.child(Paths.parent(row.path), mark(row))

    /** An empty directory in the new folder, until the registry knows it. A folder with this mark was made by the step with this row. */
    internal fun mark(row: Entry) = ".${row.id}$SERVICE"

    /** Enough for about 80 000 notes. Files of notes have a limit of their own. */
    const val REGISTRY_LIMIT = 16 * 1024 * 1024

    /** The file with StampedFiles.remember, beside the drafts on the device. */
    const val COPY = "notes.cache"

    /** Number of files with the search index. To erase a note, one of them is written again. Another number needs another format. */
    const val SEARCH_PARTS = 32

    /** A part of the derived full-text search index, stored beside the note drafts on the device. */
    fun search(part: Int): String = if (part == 0) "search.cache" else "search.cache.$part"

    /** Files beside the drafts that can be made again. They have words of the notes, so they go when a vault is forgotten. */
    val derived: List<String> = List(SEARCH_PARTS, ::search) + COPY

    /** Unsent capture text for this vault, stored beside the note drafts on the device. */
    const val THOUGHT_DRAFT = "thought.draft"

    /** The UUID recorded in a registry, or null when it is not one. The vault checks the rest when it reads it. */
    fun identity(index: String?): String? = index?.split('\n', limit = 3)?.getOrNull(1)?.split('\t')
        ?.takeIf { it.size == 4 && it[0] == FORMAT && it[1] == VISIBLE }?.get(2)?.takeIf { runCatching { validId(it) }.getOrDefault(false) }
}
