package com.ifyou.axonory.storage

import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.notes.*
import com.ifyou.axonory.vault.*
import com.ifyou.axonory.workflow.NoteStore
import kotlin.time.Clock
import kotlin.uuid.Uuid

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
    @Throws(Exception::class) fun mkdir(path: String): Status
    fun digest(text: String): String
    @Throws(Exception::class) fun fetch(name: String): FileValue
    @Throws(Exception::class) fun put(name: String, expected: String?, value: String?): Status
}

/** Storage where every access is slow, so a scan asks for all its files at once. */
interface BatchFiles {
    /** Names that cannot be read are left out. */
    fun fetchAll(names: List<String>): Map<String, FileValue>
}

/** Storage that tells a changed file from an unchanged one without reading it. Only showing notes relies on this,
 * a write always compares the contents. */
interface StampedFiles {
    /** What changes together with the contents of a file. Left out: files that are missing or cannot be looked at, and
     * files changed so recently that the next change could keep the stamp. Those are read. */
    fun stamps(names: List<String>): Map<String, String>
    /** Names of all drafts on this device. */
    @Throws(Exception::class) fun drafts(): List<String>
    /** Descriptions of the notes, kept on this device only. They may be lost at any time. */
    fun recall(): String?
    fun remember(data: String)
}

private fun WorkingFiles.get(name: String) = fetch(name).text

interface ImportSource {
    @Throws(Exception::class) fun legacy(path: String): FileValue
    @Throws(Exception::class) fun childrenAt(folder: String): List<Item>
    @Throws(Exception::class) fun load(path: String, binary: Boolean): String
}

interface ExportTarget {
    /** Each entry must be new, including directories. */
    @Throws(Exception::class) fun add(path: String, binary: Boolean, data: String?): Status
}

private class Rejected(val status: Status, val problem: Problem? = null) : Exception()
private fun ensure(ok: Boolean, status: Status = Status.CONFLICT) {
    if (!ok) throw Rejected(status)
}
private fun attempt(action: () -> VaultResult): VaultResult = try {
    action()
} catch (e: Rejected) {
    VaultResult(e.status, problem = e.problem)
} catch (_: Exception) {
    VaultResult(Status.FAILED)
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
    /** Enough for about 80 000 notes. Files of notes have a limit of their own. */
    const val REGISTRY_LIMIT = 16 * 1024 * 1024
    /** The file with StampedFiles.remember, beside the drafts on the device. */
    const val COPY = "notes.cache"

    /** The UUID recorded in a registry, or null when it is not one. The vault checks the rest when it reads it. */
    fun identity(index: String?): String? = index?.split('\n', limit = 3)?.getOrNull(1)?.split('\t')
        ?.takeIf { it.size == 4 && it[0] == FORMAT && it[1] == VISIBLE }?.get(2)?.takeIf { runCatching { validId(it) }.getOrDefault(false) }
}

/** Files that are read before the reader may be stopped, and those that are only looked at. */
private const val PORTION = 256
private const val GLANCES = 1024

private const val FORMAT = "SBV3"
private const val PRIVATE = "private"
private const val VISIBLE = "folder"

/** In the trash. The text waits in the service folder, or under its old private name. */
private const val DELETED = "del"
/** Removed for good. The mark keeps the UUID taken and will tell other devices about the deletion. */
private const val GONE = "gone"

private fun uuid() = Uuid.random().toString()
private fun validId(value: String) = Uuid.parse(value).toString() == value

private data class Entry(
    val id: String, val revision: String, val kind: String, val hash: String,
    val backup: String, val path: String,
    /** When the note was deleted, in milliseconds. */
    val removed: Long? = null
) {
    val draft get() = "$id.draft"
    private var lower: String? = null
    /** Unique among the live rows. */
    val key get() = lower ?: path.lowercase().also { lower = it }
    /** The row alone has passed the check, which costs more than all the comparisons between rows. */
    var sound = false
    val live get() = removed == null
    fun encode() = listOfNotNull(id, revision, kind, hash, backup, path, removed?.toString()).joinToString("\t")
    fun version(vault: String) = Version(requireNotNull(Paths.document(vault, path)), id, revision)

    companion object {
        fun decode(line: String): Entry {
            val p = line.split('\t')
            require(p.size == if (p[2] == DELETED || p[2] == GONE) 7 else 6)
            return Entry(p[0], p[1], p[2], p[3], p[4], p[5], p.getOrNull(6)?.toLong())
        }
    }
}

private class Index(val entries: List<Entry>, val pending: Entry? = null) {
    fun replace(next: Entry) = Index(entries.toMutableList().also { rows ->
        val at = rows.indexOfFirst { it.id == next.id }
        if (at < 0) rows += next else rows[at] = next
    })
    fun find(version: Version): Entry {
        val row = entries.singleOrNull { it.id == version.noteId && it.kind == "md" }
        ensure(row != null && row.revision == version.revision && row.path == version.address.path)
        return row!!
    }
    fun trashed(version: Version): Entry {
        val row = entries.singleOrNull { it.id == version.noteId && it.kind == DELETED }
        ensure(row != null && row.revision == version.revision)
        return row!!
    }
}

/** Rows of all notes, folders and attachments in two files.
 *
 * The index holds every row and is written rarely. The log holds the rows that differ from it, those that have left it
 * and the pending intent, so a step writes a few kilobytes in a vault of any size. Both start with their digest.
 * Every index has a number. The log names the number and the digest of its index:
 * - the same number: the log is applied, and any other index is a damage;
 * - a smaller one: a new index was written, which holds all of that log, and then the work has stopped. The log is over;
 * - a missing log or a greater number: a part of the folder has been lost or not copied yet, nothing is guessed.
 * The log is created before the index, which makes a folder a vault. */
private class Registry(private val files: WorkingFiles, kind: String) {
    private val title = "$FORMAT\t$kind\t${files.identity}"

    private class Base(val number: Int, val digest: String, val rows: Map<String, Entry>)
    private var base: Base? = null
    /** The log as it was read or written last, and what both files say together. */
    private var snapshot: String? = null
    private var state: Index? = null

    private fun put(name: String, expected: String?, value: String) {
        require(value.length <= VaultFolder.REGISTRY_LIMIT)
        val status = files.put(name, expected, value)
        ensure(status == Status.OK, status)
    }

    private fun sealed(body: String) = files.digest(body) + "\n" + body
    private fun opened(text: String) = text.substringAfter('\n').also { require(text.substringBefore('\n') == files.digest(it)) }

    private fun readBase(): Base {
        val text = requireNotNull(files.get(VaultFolder.INDEX))
        val lines = opened(text).split('\n')
        require(lines.first().substringBeforeLast('\t') == title)
        val rows = LinkedHashMap<String, Entry>(lines.size * 2)
        for (i in 1 until lines.size) Entry.decode(lines[i]).let { require(rows.put(it.id, it) == null) }
        return Base(lines.first().substringAfterLast('\t').toInt(), text.substringBefore('\n'), rows)
    }

    /** The log is read every time, so a change by somebody else is noticed. The index only when the log asks for it. */
    fun read(check: (Index) -> Unit): Index {
        val text = requireNotNull(files.get(VaultFolder.LOG))
        if (text == snapshot) state?.let { return it }
        val lines = opened(text).split('\n')
        val head = lines[0].split('\t')
        require(head.size == 5 && lines[0].startsWith("$title\t"))
        val number = head[3].toInt()
        val from = base?.takeIf { it.number == number && it.digest == head[4] } ?: readBase()
        val index = if (number < from.number) Index(from.rows.values.toList()) else {
            require(number == from.number && head[4] == from.digest)
            val rows = LinkedHashMap(from.rows)
            for (i in 2 until lines.size) {
                val line = lines[i]
                if (line.startsWith(LEFT)) requireNotNull(rows.remove(line.removePrefix(LEFT)))
                else Entry.decode(line).let { rows[it.id] = it }
            }
            Index(rows.values.toList(), lines[1].takeIf { it.isNotEmpty() }?.let(Entry::decode))
        }
        check(index)
        base = from
        snapshot = text
        state = index
        return index
    }

    private fun log(on: Base, changed: List<Entry>, left: Collection<String>, pending: Entry?) = sealed(buildString {
        append(title).append('\t').append(on.number).append('\t').append(on.digest).append('\n')
        if (pending != null) append(pending.encode())
        for (row in changed) append('\n').append(row.encode())
        for (id in left) append('\n').append(LEFT).append(id)
    })

    private fun encode(number: Int, rows: List<Entry>) = sealed(buildString {
        append(title).append('\t').append(number)
        for (row in rows) append('\n').append(row.encode())
    })

    fun create(index: Index) {
        forget()
        ensure(files.get(VaultFolder.INDEX) == null)
        val text = encode(1, index.entries)
        val first = Base(1, text.substringBefore('\n'), index.entries.associateBy { it.id })
        val log = log(first, emptyList(), emptyList(), null)
        put(VaultFolder.LOG, null, log)
        put(VaultFolder.INDEX, null, text)
        accept(first, log, index)
    }

    fun write(index: Index) {
        val on = checkNotNull(base)
        val changed = index.entries.filter { on.rows[it.id] != it }
        val left = if (index.entries.size - changed.count { it.id !in on.rows } == on.rows.size) emptyList()
            else on.rows.keys - index.entries.mapTo(HashSet()) { it.id }
        val text = log(on, changed, left, index.pending)
        // After a failure nobody knows which bytes are there, so they are read again.
        val before = snapshot
        put(VaultFolder.LOG, before, text)
        accept(on, text, index)
        // The path of an erased note must not stay in the index either.
        val erased = changed.any { it.kind == GONE && on.rows[it.id]?.kind.let { kind -> kind != null && kind != GONE } }
        // The step itself is confirmed by the log. When this fails, the next step tries again.
        if (index.pending == null && (erased || changed.size + left.size > LOG_ROWS)) runCatching { fold(on, index) }.onFailure { forget() }
    }

    private fun fold(on: Base, index: Index) {
        val old = requireNotNull(files.get(VaultFolder.INDEX))
        require(old.substringBefore('\n') == on.digest)
        val before = snapshot
        val text = encode(on.number + 1, index.entries)
        put(VaultFolder.INDEX, old, text)
        val next = Base(on.number + 1, text.substringBefore('\n'), index.entries.associateBy { it.id })
        val log = log(next, emptyList(), emptyList(), null)
        put(VaultFolder.LOG, before, log)
        accept(next, log, index)
    }

    private fun accept(on: Base, text: String, index: Index) {
        base = on
        snapshot = text
        state = index
    }

    private fun forget() {
        base = null
        snapshot = null
        state = null
    }

    private companion object {
        const val LEFT = "-\t"
        /** A log of this size is written as fast as a note. */
        const val LOG_ROWS = 200
    }
}

/** One writer per managed vault. No filesystem paths supplied by the editor reach private I/O. */
class WorkingVault(private val files: WorkingFiles) : Notes {
    override val identity = files.identity
    private val visible = files.visible
    private val registry = Registry(files, if (visible) VISIBLE else PRIVATE)

    private val stamped = files as? StampedFiles
    private val known = mutableMapOf<String, Known>()
    private var recalled = false
    /** Descriptions that the copy on the device does not have yet. */
    private var fresh = 0

    /** The same notes for the scenarios, which know nothing of files. */
    val store: NoteStore = MarkdownStore(this)

    init { require(validId(identity)) }

    private fun name(row: Entry) = when {
        visible -> if (row.kind == DELETED) "${row.id}.trash" else "/" + row.path
        row.kind == "md" || row.kind == DELETED -> "${row.id}.md"
        else -> "${row.id}.bin"
    }

    private fun put(name: String, expected: String?, value: String?) {
        val status = files.put(name, expected, value)
        ensure(status == Status.OK, status)
    }

    private fun validate(rows: List<Entry>) {
        val names = mutableMapOf<String, String>()
        val ids = mutableSetOf<String>()
        for (row in rows) {
            checkAlone(row)
            require(ids.add(row.id))
            // A deleted note only remembers its path, others may take it.
            if (row.live) ensure(names.put(row.key, row.path) == null)
        }
        val dirs = rows.filter { it.kind == "dir" }.map { it.path }.toSet()
        for (row in rows) if (row.live) Paths.parent(row.path).let {
            if (it.isNotEmpty() && it !in dirs) throw Rejected(Status.CONFLICT, Problem(it, Reason.FOLDER_MISSING))
        }
    }

    private fun checkAlone(row: Entry) {
        if (row.sound) return
        require(validId(row.id) && validId(row.revision))
        require(row.backup in listOf("-", "0", "1"))
        require(row.kind in if (row.live) listOf("md", "dir", "bin") else listOf(DELETED, GONE))
        if (row.kind != GONE) {
            require(row.path.isNotEmpty() && Paths.validFolder(row.path) && row.path.count { it == '/' } < 64)
            val note = row.kind == "md" || row.kind == DELETED
            require(row.kind == "dir" || note == row.path.endsWith(".md", true))
            if (note) require(Paths.document(identity, row.path) != null)
        }
        row.sound = true
    }

    private fun commit(index: Index) {
        validate(index.entries)
        registry.write(index)
    }

    private fun current(): Index {
        val index = registry.read { validate(it.entries) }
        val next = index.pending ?: return index

        // Create and update span two publications. Never replay a write over unknown bytes.
        require(next.kind != "dir" && next.kind != "bin")
        validate(index.replace(next).entries)
        if (next.kind == GONE) return settlePurge(index, next)
        if (next.backup == "-") {
            if (visible && index.entries.any { it.id == next.id }) return settleMove(index, next)
            ensure(index.entries.none { it.id == next.id })
            val data = files.get(name(next))
            ensure(visible || data == null || files.digest(data) == next.hash)
            // The path was free before the intent, so in a visible folder other bytes are a later edit of this note.
            val recovered = if (data == null) index else index.replace(next.with(data))
            commit(recovered)
            return recovered
        }
        val old = index.entries.single { it.id == next.id }
        if (visible && (next.path != old.path || next.kind != old.kind)) return settleMove(index, next)
        require(next.path == old.path && next.kind == old.kind && next.backup in listOf("0", "1"))
        ensure(files.get("${old.id}.${next.backup}")?.let(files::digest) == old.hash)
        val hash = files.get(name(old))?.let(files::digest)
        val recovered = when {
            hash == next.hash -> index.replace(next)
            // Publication in a visible folder is atomic. Other bytes came later from outside and are met as such.
            hash == old.hash || visible -> index
            else -> throw Rejected(Status.CONFLICT)
        }
        commit(recovered)
        return recovered
    }

    private fun Entry.with(data: String) = files.digest(data).let { if (it == hash) this else copy(hash = it, revision = uuid()) }

    /** A visible file moves as a verified copy followed by removal of the old one, so its text always exists.
     * The way to the trash and back is the same move. */
    private fun settleMove(index: Index, next: Entry): Index {
        val old = index.entries.single { it.id == next.id }
        require(next.hash == old.hash && next.backup == old.backup)
        fun remove(row: Entry, text: String) =
            runCatching { files.put(name(row), text, null) }.getOrNull() == Status.OK
        val before = files.get(name(old))
        val after = files.get(name(next))
        val same = after != null && files.digest(after) == next.hash
        val recovered = when {
            after == null -> index
            before == null -> index.replace(next.with(after))
            // Whoever changed either copy keeps it. An untouched copy at the new path is only a leftover.
            files.digest(before) == old.hash && same && remove(old, before) -> index.replace(next)
            else -> index.also { if (same) remove(next, after) }
        }
        commit(recovered)
        return recovered
    }

    /** Removes what is left of a deleted note. The text goes last: until then the note can still be restored. */
    private fun settlePurge(index: Index, next: Entry): Index {
        val old = index.entries.single { it.id == next.id && it.kind == DELETED }
        val done = runCatching {
            for (file in remains(old)) files.get(file)?.let { put(file, it, null) }
        }.isSuccess
        return (if (done) index.replace(next) else index).also(::commit)
    }

    private fun remains(row: Entry) = listOf("${row.id}.0", "${row.id}.1", name(row))

    private fun problem(row: Entry, missing: Boolean) =
        Problem(row.path, if (missing) Reason.FILE_MISSING else Reason.FILE_CHANGED)

    private fun content(row: Entry): String {
        val text = files.get(name(row))
        if (text == null || files.digest(text) != row.hash) throw Rejected(Status.CONFLICT, problem(row, text == null))
        return text
    }

    /** An attachment has no editor that would accept an edit from outside, and a folder of the user is what it holds. */
    private fun outgoing(row: Entry) = if (!visible) content(row)
        else files.get(name(row)) ?: throw Rejected(Status.CONFLICT, problem(row, true))

    /** Names that are in use. Filled once, so that many new ones can be checked against it. */
    private class Names(rows: List<Entry> = emptyList()) {
        private val paths = mutableMapOf<String, String>()
        private val folders = mutableSetOf<String>()
        init { rows.forEach(::add) }
        private fun key(path: String) = nfc(path).lowercase()
        fun add(row: Entry) {
            if (!row.live) return
            paths.getOrPut(key(row.path)) { row.path }
            if (row.kind == "dir") folders += row.path
        }
        fun taken(path: String) = paths[key(path)]
        fun folder(path: String) = path.isEmpty() || path in folders
    }

    // Checked for new names only. Older vaults that already hold such twins must stay readable.
    private fun ensureFree(names: Names, path: String) {
        names.taken(path)?.let { throw Rejected(Status.CONFLICT, Problem(it, Reason.PATH_TAKEN)) }
        if (!visible) return
        if (!path.split('/').all(FolderNames::valid)) {
            throw Rejected(Status.FAILED, Problem(path, Reason.NOT_PORTABLE))
        }
        val parent = Paths.parent(path)
        if (!names.folder(parent)) {
            throw Rejected(Status.CONFLICT, Problem(parent, Reason.FOLDER_MISSING))
        }
        // Files that the vault does not know belong to the user.
        // A system that ignores case refuses to read a file under another spelling of its name.
        if (runCatching { files.get("/$path") }.getOrDefault("") != null) throw Rejected(Status.CONFLICT, Problem(path, Reason.FILE_EXISTS))
    }

    /** Fill a new vault with committed notes of another one. Notes keep their UUIDs, the other vault stays as it is. */
    fun initializeFrom(other: WorkingVault): VaultResult = attempt {
        require(other.identity != identity)
        ensure(files.get(VaultFolder.INDEX) == null)
        val skipped = mutableListOf<Problem>()
        val renamed = mutableListOf<Problem>()
        val rows = mutableListOf<Entry>()
        val names = Names()
        for (row in other.current().entries.sortedBy { it.path.count { c -> c == '/' } }) {
            if (row.kind == GONE) {
                rows += row
                continue
            }
            val path = if (visible) row.path.split('/').joinToString("/", transform = FolderNames::portable) else row.path
            val data = if (row.kind == "dir") "" else try {
                other.outgoing(row)
            } catch (e: Exception) {
                skipped += (e as? Rejected)?.problem ?: Problem(row.path, Reason.FILE_UNREADABLE)
                continue
            }
            val next = row.copy(path = path, backup = "-")
            try {
                if (row.live) ensureFree(names, path)
                checkAlone(next)
                if (row.kind != "dir") put(name(next), null, data)
                else if (visible) files.mkdir(path).let { ensure(it == Status.OK, it) }
            } catch (e: Exception) {
                throw Rejected((e as? Rejected)?.status ?: Status.FAILED,
                    (e as? Rejected)?.problem ?: Problem(row.path, Reason.NOT_COPIED))
            }
            if (path != row.path && row.live) renamed += Problem(row.path, Reason.RENAMED, path)
            rows += next
            names.add(next)
        }
        validate(rows)
        registry.create(Index(rows))
        VaultResult(Status.OK, skipped = skipped, renamed = renamed)
    }

    fun initialize(source: ImportSource?): VaultResult = attempt {
        ensure(files.get(VaultFolder.INDEX) == null)
        val rows = mutableListOf<Entry>()
        val skipped = mutableListOf<Problem>()
        fun <T> guarded(path: String, reason: Reason, action: () -> T): T = try {
            action()
        } catch (_: Exception) {
            throw Rejected(Status.FAILED, Problem(path, reason))
        }
        fun visit(folder: String) {
            val shown = folder.ifEmpty { "/" }
            guarded(shown, Reason.TOO_DEEP) { require(folder.count { it == '/' } < 63) }
            val children = guarded(shown, Reason.FOLDER_UNREADABLE) { source!!.childrenAt(folder) }
            guarded(shown, Reason.CASE_COLLISION) {
                require(children.distinctBy { it.name.lowercase() }.size == children.size)
            }
            for (item in children) {
                val path = Paths.child(folder, item.name)
                if (item.unsupported) {
                    skipped += Problem(path, Reason.NOT_A_FILE)
                    continue
                }
                guarded(path, Reason.BAD_NAME) { require(Paths.validName(item.name)) }
                val kind = if (item.directory) "dir" else if (path.endsWith(".md", true)) "md" else "bin"
                if (kind == "md") guarded(path, Reason.LONG_NAME) { requireNotNull(Paths.document(identity, path)) }
                val data = when (kind) {
                    "dir" -> ""
                    "md" -> guarded(path, Reason.BAD_TEXT) { source!!.load(path, false) }
                    else -> try {
                        source!!.load(path, true)
                    } catch (_: Exception) {
                        skipped += Problem(path, Reason.BAD_ATTACHMENT)
                        continue
                    }
                }
                val row = Entry(uuid(), uuid(), kind, files.digest(data), "-", path)
                if (!item.directory) put(name(row), null, data)
                else if (visible) files.mkdir(path).let { ensure(it == Status.OK, it) }
                if (kind == "md") source!!.legacy(path).text?.let { checkpoint ->
                    val session = requireNotNull(Recovery.open(data, checkpoint))
                    if (session.damagedDraft || session.conflict) {
                        throw Rejected(Status.CONFLICT, Problem(path, Reason.DRAFT_DIFFERS))
                    }
                    if (session.recovered) put(row.draft, null, checkpoint)
                }
                rows += row
                if (item.directory) visit(path)
            }
        }
        if (source != null) visit("")
        validate(rows)
        registry.create(Index(rows))
        VaultResult(Status.OK, skipped = skipped)
    }

    /** A damaged source entry is skipped and reported. A failing target stops the export. The trash stays here. */
    fun exportTo(target: ExportTarget): VaultResult = attempt {
        val skipped = mutableListOf<Problem>()
        for (row in current().entries.filter { it.live }.sortedBy { it.path.count { c -> c == '/' } }) {
            val data = if (row.kind == "dir") null else try {
                outgoing(row)
            } catch (e: Exception) {
                skipped += (e as? Rejected)?.problem ?: Problem(row.path, Reason.FILE_UNREADABLE)
                continue
            }
            val status = try {
                target.add(row.path, row.kind == "bin", data)
            } catch (_: Exception) {
                Status.FAILED
            }
            if (status != Status.OK) throw Rejected(status, Problem(row.path, Reason.NOT_EXPORTED))
        }
        VaultResult(Status.OK, skipped = skipped)
    }

    override fun list(folder: String): VaultResult = attempt {
        require(Paths.validFolder(folder))
        val rows = current().entries
        ensure(folder.isEmpty() || rows.any { it.path == folder && it.kind == "dir" })
        val found = rows.filter { it.live && it.kind != "bin" && Paths.parent(it.path) == folder }
        val readings = survey(found.filter { it.kind == "md" })
        val drafts = drafts()
        val items = found.map {
            val name = it.path.substringAfterLast('/')
            // A note that cannot be read stays in the list under the name of its file.
            if (it.kind == "dir") Item(name, true) else Item(name, false, drafts(it), note = readings[it.id]?.note?.at(it))
        }
        VaultResult(Status.OK, items = requireNotNull(Paths.listing(items, emptyList())).sortedWith(
            compareBy({ !it.directory }, { !it.directory && it.heading == null }, { it.heading?.lowercase().orEmpty() })))
    }

    private fun KnowledgeNote.at(row: Entry) = row.version(identity).let { if (it == version) this else copy(version = it) }

    /** Whether a note has a draft. Asked for many notes, it looks into the folder only once. */
    private fun drafts(): (Entry) -> Boolean {
        val names = stamped?.drafts()?.toSet() ?: return { files.get(it.draft) != null }
        return { it.draft in names }
    }

    /** What the file of a note says now. Null hash and note mean that there is no file. */
    private class Reading(val hash: String?, val note: KnowledgeNote?)

    /** What the files of these notes say now, by the id of the note. Those that cannot be read are left out.
     * A file is read when its stamp or the registered hash is not the one of the last reading.
     * For changes of our own the hash is enough, because every write ends with a comparison. */
    private fun survey(
        rows: List<Entry>, own: Boolean = false, watch: ((Int, Int) -> Boolean)? = null
    ): Map<String, Reading> {
        remind()
        fun pause(left: Int) {
            if (watch?.invoke(rows.size - left, rows.size) != false) return
            keep()
            throw Rejected(Status.FAILED, Problem("", Reason.STOPPED))
        }
        val stamps = if (own) emptyMap() else stamps(rows) { pause(rows.count { known[it.id] == null }) }
        val result = HashMap<String, Reading>(rows.size * 2)
        val stale = rows.filter { row ->
            val last = known[row.id]
            val same = last != null && last.hash == row.hash && (own || last.stamp != null && last.stamp == stamps[name(row)])
            if (same) result[row.id] = Reading(last.hash, last.note)
            !same
        }
        for ((part, some) in stale.chunked(PORTION).withIndex()) {
            pause(stale.size - part * PORTION)
            val batch = (files as? BatchFiles)?.fetchAll(some.map(::name))
            for (row in some) {
                val text = try {
                    (if (batch == null) files.fetch(name(row)) else batch.getValue(name(row))).text
                } catch (_: Exception) {
                    known.remove(row.id)
                    continue
                }
                if (text == null) {
                    known.remove(row.id)
                    result[row.id] = Reading(null, null)
                    continue
                }
                // The stamp is older than the reading, so a change in between shows itself the next time.
                val next = Known(files.digest(text), stamps[name(row)], describe(row.version(identity), text))
                known[row.id] = next
                fresh++
                result[row.id] = Reading(next.hash, next.note)
            }
        }
        return result
    }

    /** Folder by folder, because some storage lists the whole folder for a single stamp. */
    private fun stamps(rows: List<Entry>, pause: () -> Unit): Map<String, String> {
        val device = stamped ?: return emptyMap()
        val result = HashMap<String, String>(rows.size * 2)
        val some = mutableListOf<String>()
        fun look() {
            if (some.isEmpty()) return
            pause()
            result += device.stamps(some.toList())
            some.clear()
        }
        for (names in rows.map(::name).groupBy { it.substringBeforeLast('/') }.values) {
            some += names
            if (some.size >= GLANCES) look()
        }
        look()
        return result
    }

    private fun remind() {
        val device = stamped ?: return
        if (recalled) return
        recalled = true
        val last = runCatching { device.recall() }.getOrNull() ?: return
        NoteCache.decode(identity, files::digest, last)?.let { known.putAll(it) }
    }

    private fun keep() {
        val device = stamped ?: return
        if (fresh == 0) return
        // Without this copy the next start is slower, nothing else.
        if (runCatching { device.remember(NoteCache.encode(identity, files::digest, known)) }.isSuccess) fresh = 0
    }

    /** The whole copy is written at once, so a few changed notes wait: reading them again costs less. */
    private fun settle(index: Index) {
        val rows = index.entries.filter { it.kind == "md" || it.kind == DELETED }
        known.keys.retainAll(rows.mapTo(HashSet()) { it.id })
        if (fresh > minOf(PORTION / 4, rows.size / 50)) keep()
    }

    override fun folders(folder: String): VaultResult = attempt {
        require(Paths.validFolder(folder))
        val rows = current().entries.filter { it.kind == "dir" }
        ensure(folder.isEmpty() || rows.any { it.path == folder })
        VaultResult(Status.OK, items = rows.filter { Paths.parent(it.path) == folder }
            .map { Item(it.path.substringAfterLast('/'), true) }.sortedBy { it.name })
    }

    override fun read(path: String): VaultResult = open(path, false)

    override fun readSource(path: String): VaultResult = open(path, true)

    private fun open(path: String, source: Boolean): VaultResult = attempt {
        val index = current()
        var row = index.entries.single { it.path == path && it.kind == "md" }
        val data = files.get(row.draft)
        val disk = files.get(name(row))
        // In a folder of the user an edit from outside is normal. Without a draft there is nothing to choose from.
        if (visible && disk != null && data == null && files.digest(disk) != row.hash) {
            // A folder that cannot be written stays readable, the difference is then shown as a conflict.
            val next = row.with(disk)
            if (runCatching { commit(index.replace(next)) }.isSuccess) row = next
        }
        val changed = disk == null || files.digest(disk) != row.hash
        val session = if (changed && data == null) Note(disk.orEmpty(), source).let { EditingSession(it, it.body, true) }
            else requireNotNull(Recovery.open(if (changed) null else disk, data, source))
        require(!session.damagedDraft)
        val binding = Binding(this, row.version(identity), data)
        val notice = when {
            disk == null -> OpenNotice.FILE_MISSING
            changed || session.conflict -> OpenNotice.FILE_CHANGED
            session.recovered -> OpenNotice.DRAFT_RESTORED
            else -> null
        }
        if (!changed && !session.conflict && !session.recovered && data != null) {
            ensure(binding.checkpoint(null), Status.FAILED)
        }
        VaultResult(Status.OK, WorkingDocument(binding, session.note, session.draft, notice, changed || session.conflict, disk == null))
    }

    override fun create(path: String, text: String): VaultResult = createCommitted(uuid(), path, text)

    internal fun createCommitted(id: String, path: String, text: String): VaultResult = attempt {
        require(validId(id) && text.encodeToByteArray(throwOnInvalidSequence = true).size <= 4194304)
        val index = current()
        require(Paths.document(identity, path) != null)
        ensure(index.entries.none { it.id == id })
        val row = Entry(id, uuid(), "md", files.digest(text), "-", path)
        val next = index.replace(row)
        ensureFree(Names(index.entries), path)
        validate(next.entries)
        ensure((listOf(row.draft, "$id.0", "$id.1") + if (visible) emptyList() else listOf("$id.md", "$id.bin"))
            .all { files.get(it) == null })
        commit(Index(index.entries, row))
        put(name(row), null, text)
        commit(next)
        confirmed(row, text, false)
    }

    override fun rename(version: Version, path: String): VaultResult = attempt {
        ensure(version.address.vault == identity)
        val index = current()
        val row = index.find(version)
        require(Paths.document(identity, path) != null)
        ensure(files.get(row.draft) == null && path != row.path)
        ensureFree(Names(index.entries - row), path)
        val text = content(row)
        val next = row.copy(path = path, revision = uuid())
        validate(index.replace(next).entries)
        shift(index, row, next, text)
        read(path)
    }

    /** A private file keeps its name wherever its note goes, so there the registry alone decides. */
    private fun shift(index: Index, row: Entry, next: Entry, text: String) {
        if (visible) {
            commit(Index(index.entries, next))
            // Only an earlier attempt could have left this note in the trash. A file at a path belongs to the user.
            put(name(next), if (next.live) null else files.get(name(next)), text)
            put(name(row), text, null)
        }
        commit(index.replace(next))
    }

    private fun now() = Clock.System.now().toEpochMilliseconds()

    /** Move a note to the trash of this vault. Unsaved text is never thrown away, so a draft must be settled before.
     * A repeated command finds the note in the trash and succeeds. */
    fun delete(version: Version): VaultResult = attempt {
        ensure(version.address.vault == identity)
        val index = current()
        if (index.entries.any { it.id == version.noteId && !it.live }) return@attempt VaultResult(Status.OK)
        val row = index.find(version)
        if (files.get(row.draft) != null) {
            throw Rejected(Status.CONFLICT, Problem(row.path, Reason.HAS_DRAFT))
        }
        val text = content(row)
        shift(index, row, row.copy(revision = uuid(), kind = DELETED, removed = now()), text)
        VaultResult(Status.OK)
    }

    /** Bring a note back with its UUID and history. A taken name gets an addition, no other file is replaced. */
    fun restore(version: Version): VaultResult = attempt {
        ensure(version.address.vault == identity)
        val index = current()
        index.entries.find { it.id == version.noteId && it.kind == "md" }?.let { return@attempt read(it.path) }
        val row = index.trashed(version)
        val text = content(row)
        val next = row.copy(path = vacant(index.entries, row.path), revision = uuid(), kind = "md", removed = null)
        validate(index.replace(next).entries)
        shift(index, row, next, text)
        read(next.path)
    }

    private fun vacant(rows: List<Entry>, path: String): String {
        val used = Names(rows)
        val stem = path.substringAfterLast('/').dropLast(3)
        val names = listOf(path.substringAfterLast('/'), "$stem (восстановлено).md", "$stem (${uuid().take(8)}).md",
            "восстановлено-${uuid().take(8)}.md")
        var taken: Rejected? = null
        for (name in names) {
            val next = Paths.child(Paths.parent(path), name)
            if (Paths.document(identity, next) == null) continue
            try {
                ensureFree(used, next)
                return next
            } catch (e: Rejected) {
                taken = e
            }
        }
        throw taken!!
    }

    /** Remove a note from the trash for good, together with its previous versions. */
    fun purge(version: Version): VaultResult = attempt {
        ensure(version.address.vault == identity)
        val index = current()
        if (index.entries.any { it.id == version.noteId && it.kind == GONE }) return@attempt VaultResult(Status.OK)
        val row = index.trashed(version)
        // Files are compared as text before they are removed. Other bytes are left for the user to look at.
        for (file in remains(row)) if (runCatching { files.get(file) }.isFailure) {
            throw Rejected(Status.FAILED, Problem(if (visible) "${VaultFolder.SERVICE}/$file" else file,
                Reason.NOT_ERASED))
        }
        val next = Entry(row.id, uuid(), GONE, "-", "-", "-", now())
        commit(Index(index.entries, next))
        ensure(next in settlePurge(index, next).entries, Status.ACCESS)
        VaultResult(Status.OK)
    }

    /** The newest deletion comes first. A null note means that it cannot be read or was changed by somebody. */
    internal fun trash(visit: (Version, Long, KnowledgeNote?) -> Unit): VaultResult = attempt {
        val rows = current().entries.filter { it.kind == DELETED }.sortedByDescending { it.removed }
        val readings = survey(rows)
        for (row in rows) visit(row.version(identity), row.removed!!, readings[row.id]?.takeIf { it.hash == row.hash }?.note?.at(row))
        VaultResult(Status.OK)
    }

    /** Null when the registry cannot be read. */
    fun contents(): Contents? = runCatching {
        val rows = current().entries
        val notes = rows.filter { it.kind == "md" }
        Contents(notes.size, notes.count(drafts()), rows.count { it.kind == DELETED },
            rows.count { it.kind == "bin" })
    }.getOrNull()

    fun previous(version: Version): FileValue = try {
        ensure(version.address.vault == identity)
        val row = current().find(version)
        FileValue(if (row.backup == "-") null else files.get("${row.id}.${row.backup}"))
    } catch (_: Exception) {
        FileValue(null)
    }

    /** Current bytes behind a registered revision. Null when the registry cannot vouch for it. */
    internal fun disk(version: Version): FileValue? = runCatching {
        ensure(version.address.vault == identity)
        files.fetch(name(current().find(version)))
    }.getOrNull()

    internal fun checkpoint(version: Version, expected: String?, value: String?): Boolean = runCatching {
        ensure(version.address.vault == identity)
        if (expected == value) {
            // Leaving an already checkpointed editor requires no write, even after recovery advanced its revision.
            ensure(files.get("${version.noteId}.draft") == expected)
        } else {
            val row = current().find(version)
            put(row.draft, expected, value)
        }
    }.isSuccess

    internal fun update(version: Version, base: Note, text: String, draft: String): VaultResult = attempt {
        ensure(version.address.vault == identity)
        val index = current()
        finished(index, version, text, draft)?.let { return@attempt confirmed(it, text, base.reopened(text).source) }
        val row = index.find(version)
        ensure(files.get(row.draft) == draft)
        val before = content(row)
        ensure(base.matches(before))
        publish(index, row, before, text, base.reopened(text).source)
    }

    // The same draft and text under a newer revision mean that recovery completed this session's save.
    private fun finished(index: Index, version: Version, text: String, draft: String): Entry? =
        index.entries.singleOrNull { it.id == version.noteId && it.kind == "md" && it.path == version.address.path }
            ?.takeIf { it.revision != version.revision && files.get(it.draft) == draft && content(it) == text }

    internal fun published(version: Version, base: Note, text: String, draft: String): VaultResult = attempt {
        ensure(version.address.vault == identity)
        val row = finished(current(), version, text, draft) ?: throw Rejected(Status.CONFLICT)
        confirmed(row, text, base.reopened(text).source)
    }

    /** Resolve a conflict in favour of the disk. The entry of a deleted file is dropped, its backup slots stay. */
    internal fun adopt(version: Version, draft: String?): VaultResult = attempt {
        ensure(version.address.vault == identity)
        val index = current()
        val row = index.find(version)
        ensure(files.get(row.draft) == draft)
        val disk = files.get(name(row))
        commit(if (disk == null) Index(index.entries - row)
            else index.replace(row.copy(revision = uuid(), hash = files.digest(disk))))
        if (draft != null) put(row.draft, draft, null)
        if (disk == null) VaultResult(Status.OK) else read(row.path)
    }

    internal fun createCopy(id: DocumentId, text: String): VaultResult {
        val tag = uuid().take(8)
        val path = listOf("${id.name.dropLast(3)} (конфликт $tag).md", "конфликт-$tag.md")
            .map { Paths.child(id.folder, it) }.first { Paths.document(identity, it) != null }
        return create(path, text)
    }

    /** The registered text has moved on under an open session that has no draft yet. */
    internal fun superseded(version: Version): Version? = runCatching {
        ensure(visible && version.address.vault == identity)
        val row = current().entries.single { it.id == version.noteId && it.kind == "md" }
        ensure(row.path == version.address.path && row.revision != version.revision && files.get(row.draft) == null)
        row.version(identity)
    }.getOrNull()

    /** Committed Markdown only. Never open or consume editor checkpoints during a scan. */
    internal fun scan(watch: ((Int, Int) -> Boolean)? = null, visit: (KnowledgeNote) -> Unit): VaultResult = attempt {
        val index = current()
        val readings = survey(index.entries.filter { it.kind == "md" }, watch = watch)
        shown = null
        if (visible) return@attempt scanFolder(index, readings, visit)
        for (row in index.entries) if (row.kind == "md") {
            val reading = checkNotNull(readings[row.id])
            if (reading.hash != row.hash) throw Rejected(Status.CONFLICT, problem(row, reading.hash == null))
            visit(reading.note!!.at(row))
        }
        shown = Shown(index)
        settle(index)
        VaultResult(Status.OK)
    }

    /** One file that is gone or unreadable must not hide the others. Edits from outside become new revisions,
     * unless a draft still waits for the choice of the user. */
    private fun scanFolder(index: Index, readings: Map<String, Reading>, visit: (KnowledgeNote) -> Unit): VaultResult {
        val skipped = mutableMapOf<String, Problem>()
        val found = mutableListOf<Pair<Entry, KnowledgeNote>>()
        val rows = index.entries.map { row ->
            if (row.kind != "md") return@map row
            val reading = readings[row.id]
            if (reading == null) {
                skipped[row.id] = Problem(row.path, Reason.FILE_UNREADABLE)
                return@map row
            }
            if (reading.hash == null) {
                skipped[row.id] = problem(row, true)
                return@map row
            }
            val next = if (reading.hash == row.hash || files.get(row.draft) != null) row
                else row.copy(hash = reading.hash, revision = uuid())
            next.also { found.add(it to reading.note!!) }
        }
        // A folder that cannot be written stays readable. The old revisions then refuse every change.
        val changed = rows.indices.any { rows[it] !== index.entries[it] }
        val kept = !changed || runCatching { commit(Index(rows)) }.isSuccess
        val before = if (kept) emptyMap() else index.entries.associateBy { it.id }
        for ((row, note) in found) visit(note.at(if (kept) row else before.getValue(row.id)))
        shown = Shown(if (kept) Index(rows) else index, skipped)
        settle(index)
        return VaultResult(Status.OK, skipped = skipped.values.toList())
    }

    /** The notes as the scenarios know them, and those that could not be read. */
    private class Shown(index: Index, val skipped: Map<String, Problem> = emptyMap()) {
        val rows = index.entries.filter { it.kind == "md" }.associateBy { it.id }
    }
    private var shown: Shown? = null

    /** The notes that the registry vouches for, from the copy on the device. Only the few that it lacks are read. */
    internal fun recall(visit: (KnowledgeNote) -> Unit): Boolean = runCatching {
        val index = current()
        val rows = index.entries.filter { it.kind == "md" }
        remind()
        if (rows.count { known[it.id]?.hash != it.hash } > PORTION / 2) return false
        val readings = survey(rows, own = true)
        val skipped = mutableMapOf<String, Problem>()
        val found = rows.mapNotNull { row ->
            val reading = readings[row.id]
            when {
                reading != null && reading.hash == row.hash -> reading.note!!.at(row)
                !visible -> return false
                // As in scanFolder: one file must not hide the others, and a draft waits for the user.
                reading == null -> null.also { skipped[row.id] = Problem(row.path, Reason.FILE_UNREADABLE) }
                reading.hash == null -> null.also { skipped[row.id] = problem(row, true) }
                files.get(row.draft) != null -> reading.note!!.at(row)
                else -> return false
            }
        }
        found.forEach(visit)
        shown = Shown(index, skipped)
    }.isSuccess

    /** The registry tells what has changed since then, so nothing else is looked at. */
    internal fun update(visit: (KnowledgeNote) -> Unit, gone: (String) -> Unit): VaultResult = attempt {
        val last = shown ?: throw Rejected(Status.CONFLICT)
        val index = current()
        val rows = index.entries.filter { it.kind == "md" }
        val changed = rows.filter { last.rows[it.id] != it }
        val left = last.rows.keys - rows.mapTo(HashSet()) { it.id }
        val readings = survey(changed, own = true)
        // Somebody else has been here, too. Only a scan can tell the rest.
        for (row in changed) ensure(readings[row.id]?.hash == row.hash)
        for (row in changed) visit(readings.getValue(row.id).note!!.at(row))
        left.forEach(gone)
        val skipped = if (last.skipped.isEmpty()) last.skipped else last.skipped - left - changed.mapTo(HashSet()) { it.id }
        if (changed.isNotEmpty() || left.isNotEmpty()) shown = Shown(index, skipped)
        VaultResult(Status.OK, skipped = skipped.values.toList())
    }

    internal fun holds(version: Version): Boolean = runCatching {
        ensure(version.address.vault == identity)
        content(current().find(version))
    }.isSuccess

    internal fun replaceCommitted(version: Version, transform: (String) -> String?): VaultResult = attempt {
        ensure(version.address.vault == identity)
        val index = current()
        val row = index.find(version)
        ensure(files.get(row.draft) == null)
        val before = content(row)
        val after = transform(before) ?: return@attempt VaultResult(Status.FAILED)
        publish(index, row, before, after, false)
    }

    private fun publish(index: Index, row: Entry, before: String, text: String, source: Boolean): VaultResult {
        require(text.encodeToByteArray(throwOnInvalidSequence = true).size <= 4194304)
        val slot = if (row.backup == "0") "1" else "0"
        val backup = "${row.id}.$slot"
        put(backup, files.get(backup), before)
        val next = row.copy(revision = uuid(), hash = files.digest(text), backup = slot)
        commit(Index(index.entries, next))
        put(name(row), before, text)
        commit(index.replace(next))
        return confirmed(next, text, source)
    }

    private fun confirmed(row: Entry, text: String, source: Boolean): VaultResult {
        ensure(content(row) == text)
        known[row.id] = Known(row.hash, null, describe(row.version(identity), text))
        val result = open(row.path, source)
        ensure(result.status == Status.OK, result.status)
        ensure(result.document?.let { it.version == row.version(identity) && it.notice == null } == true)
        return result
    }
}
