package com.ifyou.axonory.vault

import kotlin.time.Clock
import kotlin.uuid.Uuid

enum class Status { OK, CONFLICT, FAILED, ACCESS }

class Problem(val path: String, val reason: String) {
    override fun toString() = "$path · $reason"
}

class VaultResult(
    val status: Status,
    val document: Document? = null,
    val items: List<Item> = emptyList(),
    /** Entries left out of an otherwise successful import or export. */
    val skipped: List<Problem> = emptyList(),
    /** The entry that stopped a failed operation, when it is known. */
    val problem: Problem? = null,
    /** Notes that were copied under another name, because a folder does not accept theirs. */
    val renamed: List<Problem> = emptyList(),
) {
    val report get() = listOf(part("Пропущено", skipped), part("Имя изменено", renamed)).filter { it.isNotEmpty() }.joinToString(" ")

    private fun part(title: String, list: List<Problem>) = if (list.isEmpty()) "" else "$title: ${list.size}. " +
        list.take(5).joinToString("; ") + if (list.size > 5) "; …" else ""
}

data class Version(val address: DocumentId, val noteId: String, val revision: String)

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
    /** Names that cannot be read are left out. A file whose date and size are the same may come from memory. */
    fun fetchAll(names: List<String>): Map<String, FileValue>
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

    /** The UUID recorded in a registry, or null when it is not one. The vault checks the rest when it reads it. */
    fun identity(index: String?): String? = index?.split('\n', limit = 3)?.getOrNull(1)?.split('\t')
        ?.takeIf { it.size == 2 && it[0] == VISIBLE }?.get(1)?.takeIf { runCatching { validId(it) }.getOrDefault(false) }

    /** Names that every supported system keeps as they are. Hidden names are left to the system and the service folder. */
    fun validName(name: String) = Paths.validName(name) && portable(name) == name

    /** The closest name that a visible vault accepts. */
    fun portable(name: String): String {
        val clean = name.map { if (it in "\"*/:<>?\\|" || it.isISOControl()) '-' else it }.joinToString("").trim()
        val end = clean.trimEnd('.', ' ')
        return (if (end.length < clean.length) end + "-".repeat(clean.length - end.length) else clean)
            .let { if (it.startsWith('.')) "-" + it.drop(1) else it }
    }
}

private const val PRIVATE = "SBV1"
private const val VISIBLE = "SBV2"

/** In the trash. The text waits in the service folder, or under its old private name. */
private const val DELETED = "del"
/** Removed for good. The mark keeps the UUID taken and will tell other devices about the deletion. */
private const val GONE = "gone"

/** What disappears together with a vault. */
class Contents(val notes: Int, val drafts: Int, val trashed: Int, val attachments: Int)

private fun uuid() = Uuid.random().toString()
private fun validId(value: String) = Uuid.parse(value).toString() == value

private data class Entry(
    val id: String, val revision: String, val kind: String, val hash: String,
    val backup: String, val path: String,
    /** When the note was deleted, in milliseconds. */
    val removed: Long? = null
) {
    val draft get() = "$id.draft"
    val live get() = removed == null
    fun encode() = listOfNotNull(id, revision, kind, hash, backup, path, removed?.toString()).joinToString("\t")
    fun version(vault: String) = Version(requireNotNull(Paths.document(vault, path)), id, revision)
}

private class Index(val entries: List<Entry>, val pending: Entry? = null) {
    fun replace(next: Entry) = Index(entries.filterNot { it.id == next.id } + next)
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

/** One writer per managed vault. No filesystem paths supplied by the editor reach private I/O. */
class WorkingVault(private val files: WorkingFiles) {
    val identity = files.identity
    private val visible = files.visible
    private val header = "${if (visible) VISIBLE else PRIVATE}\t$identity"
    private var snapshot: String? = null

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
            require(validId(row.id) && validId(row.revision) && ids.add(row.id))
            require(row.backup in listOf("-", "0", "1"))
            require(row.kind in if (row.live) listOf("md", "dir", "bin") else listOf(DELETED, GONE))
            if (row.kind == GONE) continue
            require(row.path.isNotEmpty() && Paths.validFolder(row.path) && row.path.count { it == '/' } < 64)
            val note = row.kind == "md" || row.kind == DELETED
            require(row.kind == "dir" || note == row.path.endsWith(".md", true))
            if (note) require(Paths.document(identity, row.path) != null)
            // A deleted note only remembers its path, others may take it.
            if (row.live) ensure(names.put(row.path.lowercase(), row.path) == null)
        }
        val dirs = rows.filter { it.kind == "dir" }.map { it.path }.toSet()
        for (row in rows) if (row.live) Paths.parent(row.path).let {
            if (it.isNotEmpty() && it !in dirs) throw Rejected(Status.CONFLICT, Problem(it, "папки нет"))
        }
    }

    private fun commit(index: Index) {
        validate(index.entries)
        val body = buildString {
            append("$header\n")
            append(index.pending?.encode().orEmpty())
            for (row in index.entries) append("\n" + row.encode())
        }
        val text = files.digest(body) + "\n" + body
        require(text.encodeToByteArray().size <= 4194304)
        put("index", snapshot, text)
        snapshot = text
    }

    private fun current(): Index {
        val raw = requireNotNull(files.get("index"))
        val body = raw.substringAfter('\n')
        require(raw.substringBefore('\n') == files.digest(body))
        val lines = body.split('\n')
        require(lines.first() == header)
        fun parse(line: String): Entry {
            val p = line.split('\t')
            require(p.size == if (p[2] == DELETED || p[2] == GONE) 7 else 6)
            return Entry(p[0], p[1], p[2], p[3], p[4], p[5], p.getOrNull(6)?.toLong())
        }
        val index = Index(lines.drop(2).map(::parse))
        validate(index.entries)
        snapshot = raw
        if (lines[1].isEmpty()) return index

        // Create and update span two publications. Never replay a write over unknown bytes.
        val next = parse(lines[1])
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
        Problem(row.path, if (missing) "файл удалён" else "файл изменён вне приложения")

    private fun content(row: Entry): String {
        val text = files.get(name(row))
        if (text == null || files.digest(text) != row.hash) throw Rejected(Status.CONFLICT, problem(row, text == null))
        return text
    }

    /** An attachment has no editor that would accept an edit from outside, and a folder of the user is what it holds. */
    private fun outgoing(row: Entry) = if (!visible) content(row)
        else files.get(name(row)) ?: throw Rejected(Status.CONFLICT, problem(row, true))

    // Checked for new names only. Older vaults that already hold such twins must stay readable.
    private fun ensureFree(rows: List<Entry>, path: String) {
        val key = nfc(path).lowercase()
        rows.find { it.live && nfc(it.path).lowercase() == key }?.let { throw Rejected(Status.CONFLICT, Problem(it.path, "путь занят")) }
        if (!visible) return
        if (!path.split('/').all(VaultFolder::validName)) {
            throw Rejected(Status.FAILED, Problem(path, "имя не начинается с точки и не содержит \" * : < > ? |"))
        }
        val parent = Paths.parent(path)
        if (parent.isNotEmpty() && rows.none { it.kind == "dir" && it.path == parent }) {
            throw Rejected(Status.CONFLICT, Problem(parent, "папки нет"))
        }
        // Files that the vault does not know belong to the user.
        // A system that ignores case refuses to read a file under another spelling of its name.
        if (runCatching { files.get("/$path") }.getOrDefault("") != null) throw Rejected(Status.CONFLICT, Problem(path, "в папке уже есть такой файл"))
    }

    /** Fill a new vault with committed notes of another one. Notes keep their UUIDs, the other vault stays as it is. */
    fun initializeFrom(other: WorkingVault): VaultResult = attempt {
        require(other.identity != identity)
        ensure(files.get("index") == null)
        snapshot = null
        val skipped = mutableListOf<Problem>()
        val renamed = mutableListOf<Problem>()
        val rows = mutableListOf<Entry>()
        for (row in other.current().entries.sortedBy { it.path.count { c -> c == '/' } }) {
            if (row.kind == GONE) {
                rows += row
                continue
            }
            val path = if (visible) row.path.split('/').joinToString("/", transform = VaultFolder::portable) else row.path
            val data = if (row.kind == "dir") "" else try {
                other.outgoing(row)
            } catch (e: Exception) {
                skipped += (e as? Rejected)?.problem ?: Problem(row.path, "файл не читается")
                continue
            }
            val next = row.copy(path = path, backup = "-")
            try {
                if (row.live) ensureFree(rows, path)
                validate(rows + next)
                if (row.kind != "dir") put(name(next), null, data)
                else if (visible) files.mkdir(path).let { ensure(it == Status.OK, it) }
            } catch (e: Exception) {
                throw Rejected((e as? Rejected)?.status ?: Status.FAILED,
                    (e as? Rejected)?.problem ?: Problem(row.path, "не записан в новую папку"))
            }
            if (path != row.path && row.live) renamed += Problem(row.path, "сохранён как $path")
            rows += next
        }
        commit(Index(rows))
        VaultResult(Status.OK, skipped = skipped, renamed = renamed)
    }

    fun initialize(source: ImportSource?): VaultResult = attempt {
        ensure(files.get("index") == null)
        snapshot = null
        val rows = mutableListOf<Entry>()
        val skipped = mutableListOf<Problem>()
        fun <T> guarded(path: String, reason: String, action: () -> T): T = try {
            action()
        } catch (_: Exception) {
            throw Rejected(Status.FAILED, Problem(path, reason))
        }
        fun visit(folder: String) {
            val shown = folder.ifEmpty { "/" }
            guarded(shown, "слишком глубокая вложенность") { require(folder.count { it == '/' } < 63) }
            val children = guarded(shown, "папка не читается") { source!!.childrenAt(folder) }
            guarded(shown, "имена различаются только регистром") {
                require(children.distinctBy { it.name.lowercase() }.size == children.size)
            }
            for (item in children) {
                val path = Paths.child(folder, item.name)
                if (item.unsupported) {
                    skipped += Problem(path, "ссылка или особый файл")
                    continue
                }
                guarded(path, "недопустимое имя") { require(Paths.validName(item.name)) }
                val kind = if (item.directory) "dir" else if (path.endsWith(".md", true)) "md" else "bin"
                if (kind == "md") guarded(path, "имя длиннее 120 байт") { requireNotNull(Paths.document(identity, path)) }
                val data = when (kind) {
                    "dir" -> ""
                    "md" -> guarded(path, "не UTF-8, больше 4 МиБ или нет доступа") { source!!.load(path, false) }
                    else -> try {
                        source!!.load(path, true)
                    } catch (_: Exception) {
                        skipped += Problem(path, "вложение больше 4 МиБ или нет доступа")
                        continue
                    }
                }
                val row = Entry(uuid(), uuid(), kind, files.digest(data), "-", path)
                if (!item.directory) put(name(row), null, data)
                else if (visible) files.mkdir(path).let { ensure(it == Status.OK, it) }
                if (kind == "md") source!!.legacy(path).text?.let { checkpoint ->
                    val session = requireNotNull(Recovery.open(data, checkpoint))
                    if (session.damagedDraft || session.conflict) {
                        throw Rejected(Status.CONFLICT, Problem(path, "прежний черновик расходится с файлом"))
                    }
                    if (session.recovered) put(row.draft, null, checkpoint)
                }
                rows += row
                if (item.directory) visit(path)
            }
        }
        if (source != null) visit("")
        commit(Index(rows))
        VaultResult(Status.OK, skipped = skipped)
    }

    /** A damaged source entry is skipped and reported. A failing target stops the export. The trash stays here. */
    fun exportTo(target: ExportTarget): VaultResult = attempt {
        val skipped = mutableListOf<Problem>()
        for (row in current().entries.filter { it.live }.sortedBy { it.path.count { c -> c == '/' } }) {
            val data = if (row.kind == "dir") null else try {
                outgoing(row)
            } catch (e: Exception) {
                skipped += (e as? Rejected)?.problem ?: Problem(row.path, "файл не читается")
                continue
            }
            val status = try {
                target.add(row.path, row.kind == "bin", data)
            } catch (_: Exception) {
                Status.FAILED
            }
            if (status != Status.OK) throw Rejected(status, Problem(row.path, "не записан в папку экспорта"))
        }
        VaultResult(Status.OK, skipped = skipped)
    }

    fun list(folder: String): VaultResult = attempt {
        require(Paths.validFolder(folder))
        val rows = current().entries
        ensure(folder.isEmpty() || rows.any { it.path == folder && it.kind == "dir" })
        val items = rows.filter { it.live && it.kind != "bin" && Paths.parent(it.path) == folder }.map {
            Item(it.path.substringAfterLast('/'), it.kind == "dir", it.kind == "md" && files.get(it.draft) != null)
        }
        VaultResult(Status.OK, items = requireNotNull(Paths.listing(items, emptyList())))
    }

    fun read(path: String): VaultResult = open(path, false)

    /** Edit the header together with the text. */
    fun readSource(path: String): VaultResult = open(path, true)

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
            disk == null -> "Конфликт. Рабочий файл удалён. Выберите, что оставить."
            changed || session.conflict -> "Конфликт. Файл изменён вне приложения. Выберите, какую версию оставить."
            session.recovered -> "Черновик восстановлен"
            else -> ""
        }
        if (!changed && !session.conflict && !session.recovered && data != null) {
            ensure(binding.checkpoint(null), Status.FAILED)
        }
        VaultResult(Status.OK, Document(binding, session.note, session.draft, notice, changed || session.conflict, disk == null))
    }

    fun create(path: String, text: String): VaultResult = createCommitted(uuid(), path, text)

    internal fun createCommitted(id: String, path: String, text: String): VaultResult = attempt {
        require(validId(id) && text.encodeToByteArray(throwOnInvalidSequence = true).size <= 4194304)
        val index = current()
        require(Paths.document(identity, path) != null)
        ensure(index.entries.none { it.id == id })
        val row = Entry(id, uuid(), "md", files.digest(text), "-", path)
        val next = index.replace(row)
        ensureFree(index.entries, path)
        validate(next.entries)
        ensure((listOf(row.draft, "$id.0", "$id.1") + if (visible) emptyList() else listOf("$id.md", "$id.bin"))
            .all { files.get(it) == null })
        commit(Index(index.entries, row))
        put(name(row), null, text)
        commit(next)
        confirmed(row, text, false)
    }

    fun rename(version: Version, path: String): VaultResult = attempt {
        ensure(version.address.vault == identity)
        val index = current()
        val row = index.find(version)
        require(Paths.document(identity, path) != null)
        ensure(files.get(row.draft) == null && path != row.path)
        ensureFree(index.entries - row, path)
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
            throw Rejected(Status.CONFLICT, Problem(row.path, "есть несохранённый черновик"))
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
        val stem = path.substringAfterLast('/').dropLast(3)
        val names = listOf(path.substringAfterLast('/'), "$stem (восстановлено).md", "$stem (${uuid().take(8)}).md",
            "восстановлено-${uuid().take(8)}.md")
        var taken: Rejected? = null
        for (name in names) {
            val next = Paths.child(Paths.parent(path), name)
            if (Paths.document(identity, next) == null) continue
            try {
                ensureFree(rows, next)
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
                "файл не читается. Если доступ к папке есть, удалите его сами и повторите"))
        }
        val next = Entry(row.id, uuid(), GONE, "-", "-", "-", now())
        commit(Index(index.entries, next))
        ensure(next in settlePurge(index, next).entries, Status.ACCESS)
        VaultResult(Status.OK)
    }

    /** The newest deletion comes first. Null text means that it cannot be read or was changed by somebody. */
    internal fun trash(visit: (Version, Long, String?) -> Unit): VaultResult = attempt {
        val rows = current().entries.filter { it.kind == DELETED }.sortedByDescending { it.removed }
        val batch = (files as? BatchFiles)?.fetchAll(rows.map(::name))
        for (row in rows) {
            val text = runCatching { (if (batch == null) files.fetch(name(row)) else batch[name(row)])?.text }.getOrNull()
            visit(row.version(identity), row.removed!!, text?.takeIf { files.digest(it) == row.hash })
        }
        VaultResult(Status.OK)
    }

    /** Null when the registry cannot be read. */
    fun contents(): Contents? = runCatching {
        val rows = current().entries
        val notes = rows.filter { it.kind == "md" }
        Contents(notes.size, notes.count { files.get(it.draft) != null }, rows.count { it.kind == DELETED },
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
    internal fun scan(visit: (Version, String) -> Unit): VaultResult = attempt {
        if (visible) return@attempt scanFolder(visit)
        for (row in current().entries) {
            if (row.kind == "md") visit(row.version(identity), content(row))
        }
        VaultResult(Status.OK)
    }

    /** One file that is gone or unreadable must not hide the others. Edits from outside become new revisions,
     * unless a draft still waits for the choice of the user. */
    private fun scanFolder(visit: (Version, String) -> Unit): VaultResult {
        val index = current()
        val skipped = mutableListOf<Problem>()
        val texts = mutableListOf<Pair<Entry, String>>()
        val batch = (files as? BatchFiles)?.fetchAll(index.entries.filter { it.kind == "md" }.map(::name))
        val rows = index.entries.map { row ->
            if (row.kind != "md") return@map row
            val text = try {
                (if (batch == null) files.fetch(name(row)) else batch.getValue(name(row))).text
            } catch (_: Exception) {
                skipped += Problem(row.path, "файл не читается")
                return@map row
            }
            if (text == null) {
                skipped += problem(row, true)
                return@map row
            }
            val next = if (files.digest(text) == row.hash || files.get(row.draft) != null) row else row.with(text)
            next.also { texts += it to text }
        }
        // A folder that cannot be written stays readable. The old revisions then refuse every change.
        val kept = rows == index.entries || runCatching { commit(Index(rows)) }.isSuccess
        val known = index.entries.associateBy { it.id }
        for ((row, text) in texts) visit((if (kept) row else known.getValue(row.id)).version(identity), text)
        return VaultResult(Status.OK, skipped = skipped)
    }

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
        val result = open(row.path, source)
        ensure(result.status == Status.OK, result.status)
        ensure(result.document?.version == row.version(identity) && result.document.notice.isEmpty())
        return result
    }
}

internal class Binding(val vault: WorkingVault, val version: Version, var data: String?) {
    fun checkpoint(value: String?): Boolean {
        if (!vault.checkpoint(version, data, value)) return false
        data = value
        return true
    }
}
