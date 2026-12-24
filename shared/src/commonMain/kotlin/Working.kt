package com.ifyou.axonory.vault

import kotlin.uuid.Uuid

enum class Status { OK, CONFLICT, FAILED, ACCESS }

class VaultResult(
    val status: Status,
    val document: Document? = null,
    val items: List<Item> = emptyList(),
)

data class Version(val address: DocumentId, val noteId: String, val revision: String)

class FileValue(val text: String?)

/** Flat private directory, confined to a serial worker. Missing differs from unreadable.
 * put stages, compares immediately before publication and verifies after publication.
 * Null expected means exclusive creation. Binary payloads use Base64 across the bridge. */
interface WorkingFiles {
    val identity: String
    fun digest(text: String): String
    @Throws(Exception::class) fun fetch(name: String): FileValue
    @Throws(Exception::class) fun put(name: String, expected: String?, value: String?): Status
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

private class Rejected(val status: Status) : Exception()
private fun ensure(ok: Boolean, status: Status = Status.CONFLICT) {
    if (!ok) throw Rejected(status)
}
private fun attempt(action: () -> VaultResult): VaultResult = try {
    action()
} catch (e: Rejected) {
    VaultResult(e.status)
} catch (_: Exception) {
    VaultResult(Status.FAILED)
}

private fun uuid() = Uuid.random().toString()
private fun validId(value: String) = Uuid.parse(value).toString() == value

private data class Entry(
    val id: String, val revision: String, val kind: String, val hash: String,
    val backup: String, val path: String
) {
    val filename get() = if (kind == "md") "$id.md" else "$id.bin"
    val draft get() = "$id.draft"
    fun encode() = listOf(id, revision, kind, hash, backup, path).joinToString("\t")
    fun version(vault: String) = Version(requireNotNull(Paths.document(vault, path)), id, revision)
}

private class Index(val entries: List<Entry>, val pending: Entry? = null) {
    fun replace(next: Entry) = Index(entries.filterNot { it.id == next.id } + next)
    fun find(version: Version): Entry {
        val row = entries.singleOrNull { it.id == version.noteId && it.kind == "md" }
        ensure(row != null && row.revision == version.revision && row.path == version.address.path)
        return row!!
    }
}

/** One writer per managed vault. No filesystem paths supplied by the editor reach private I/O. */
class WorkingVault(private val files: WorkingFiles) {
    val identity = files.identity
    private var snapshot: String? = null

    init { require(validId(identity)) }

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
            require(row.kind in listOf("md", "dir", "bin"))
            require(row.path.isNotEmpty() && Paths.validFolder(row.path) && row.path.count { it == '/' } < 64)
            require(row.kind == "dir" || (row.kind == "md") == row.path.endsWith(".md", true))
            if (row.kind == "md") require(Paths.document(identity, row.path) != null)
            ensure(names.put(row.path.lowercase(), row.path) == null)
        }
        val dirs = rows.filter { it.kind == "dir" }.map { it.path }.toSet()
        ensure(rows.all { Paths.parent(it.path).let { parent -> parent.isEmpty() || parent in dirs } })
    }

    private fun commit(index: Index) {
        validate(index.entries)
        val body = buildString {
            append("SBV1\t$identity\n")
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
        require(lines.first() == "SBV1\t$identity")
        fun parse(line: String): Entry {
            val p = line.split('\t')
            require(p.size == 6)
            return Entry(p[0], p[1], p[2], p[3], p[4], p[5])
        }
        val index = Index(lines.drop(2).map(::parse))
        validate(index.entries)
        snapshot = raw
        if (lines[1].isEmpty()) return index

        // Create and update span two publications. Never replay a write over unknown bytes.
        val next = parse(lines[1])
        require(next.kind == "md")
        validate(index.replace(next).entries)
        if (next.backup == "-") {
            ensure(index.entries.none { it.id == next.id })
            val data = files.get(next.filename)
            ensure(data == null || files.digest(data) == next.hash)
            val recovered = if (data == null) index else index.replace(next)
            commit(recovered)
            return recovered
        }
        val old = index.entries.single { it.id == next.id && it.kind == "md" }
        require(next.path == old.path && next.kind == old.kind && next.backup in listOf("0", "1"))
        ensure(files.get("${old.id}.${next.backup}")?.let(files::digest) == old.hash)
        val hash = files.get(old.filename)?.let(files::digest)
        val recovered = when (hash) {
            next.hash -> index.replace(next)
            old.hash -> index
            else -> throw Rejected(Status.CONFLICT)
        }
        commit(recovered)
        return recovered
    }

    private fun content(row: Entry): String {
        val text = files.get(row.filename)
        ensure(text != null && files.digest(text) == row.hash)
        return text!!
    }

    fun initialize(source: ImportSource?): VaultResult = attempt {
        ensure(files.get("index") == null)
        snapshot = null
        val rows = mutableListOf<Entry>()
        fun visit(folder: String) {
            require(folder.count { it == '/' } < 64)
            val children = source!!.childrenAt(folder)
            require(children.distinctBy { it.name.lowercase() }.size == children.size)
            for (item in children) {
                require(Paths.validName(item.name))
                val path = Paths.child(folder, item.name)
                val kind = if (item.directory) "dir" else if (path.endsWith(".md", true)) "md" else "bin"
                val data = if (item.directory) "" else source.load(path, kind == "bin")
                val row = Entry(uuid(), uuid(), kind, files.digest(data), "-", path)
                if (!item.directory) put(row.filename, null, data)
                if (kind == "md") source.legacy(path).text?.let { checkpoint ->
                    val session = requireNotNull(Recovery.open(data, checkpoint))
                    ensure(!session.damagedDraft && !session.conflict)
                    if (session.recovered) put(row.draft, null, checkpoint)
                }
                rows += row
                if (item.directory) visit(path)
            }
        }
        if (source != null) visit("")
        commit(Index(rows))
        VaultResult(Status.OK)
    }

    fun exportTo(target: ExportTarget): VaultResult = attempt {
        for (row in current().entries.sortedBy { it.path.count { c -> c == '/' } }) {
            val status = target.add(row.path, row.kind == "bin", if (row.kind == "dir") null else content(row))
            ensure(status == Status.OK, status)
        }
        VaultResult(Status.OK)
    }

    fun list(folder: String): VaultResult = attempt {
        require(Paths.validFolder(folder))
        val rows = current().entries
        ensure(folder.isEmpty() || rows.any { it.path == folder && it.kind == "dir" })
        val items = rows.filter { it.kind != "bin" && Paths.parent(it.path) == folder }.map {
            Item(it.path.substringAfterLast('/'), it.kind == "dir", it.kind == "md" && files.get(it.draft) != null)
        }
        VaultResult(Status.OK, items = requireNotNull(Paths.listing(items, emptyList())))
    }

    fun read(path: String): VaultResult = attempt {
        val row = current().entries.single { it.path == path && it.kind == "md" }
        val data = files.get(row.draft)
        val disk = files.get(row.filename)
        val changed = disk == null || files.digest(disk) != row.hash
        ensure(!changed || data != null)
        val session = requireNotNull(Recovery.open(if (changed) null else disk, data))
        require(!session.damagedDraft)
        val binding = Binding(this, row.version(identity), data)
        val notice = when {
            changed || session.conflict -> "Конфликт. Скопируйте черновик, проверьте рабочий файл."
            session.recovered -> "Черновик восстановлен"
            else -> ""
        }
        if (!changed && !session.conflict && !session.recovered && data != null) {
            ensure(binding.checkpoint(null), Status.FAILED)
        }
        VaultResult(Status.OK, Document(binding, session.note, session.draft, notice))
    }

    fun create(path: String, text: String): VaultResult = attempt {
        val index = current()
        require(Paths.document(identity, path) != null)
        val row = Entry(uuid(), uuid(), "md", files.digest(text), "-", path)
        val next = index.replace(row)
        validate(next.entries)
        ensure(files.get(row.filename) == null)
        commit(Index(index.entries, row))
        put(row.filename, null, text)
        commit(next)
        read(path)
    }

    fun rename(version: Version, path: String): VaultResult = attempt {
        ensure(version.address.vault == identity)
        val index = current()
        val row = index.find(version)
        require(Paths.document(identity, path) != null)
        ensure(files.get(row.draft) == null && path != row.path)
        content(row)
        commit(index.replace(row.copy(path = path, revision = uuid())))
        read(path)
    }

    fun previous(version: Version): FileValue = try {
        ensure(version.address.vault == identity)
        val row = current().find(version)
        FileValue(if (row.backup == "-") null else files.get("${row.id}.${row.backup}"))
    } catch (_: Exception) {
        FileValue(null)
    }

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
        val existing = index.entries.singleOrNull { it.id == version.noteId && it.path == version.address.path }
        if (existing != null && existing.revision != version.revision && files.get(existing.draft) == draft &&
            content(existing) == text) return@attempt confirmed(existing, text)
        val row = index.find(version)
        ensure(files.get(row.draft) == draft)
        val before = content(row)
        ensure(base.matches(before))
        publish(index, row, before, text)
    }

    /** Committed Markdown only. Never open or consume editor checkpoints during a scan. */
    internal fun scan(visit: (Version, String) -> Unit): Status = attempt {
        for (row in current().entries) {
            if (row.kind == "md") visit(row.version(identity), content(row))
        }
        VaultResult(Status.OK)
    }.status

    internal fun replaceCommitted(version: Version, transform: (String) -> String?): VaultResult = attempt {
        ensure(version.address.vault == identity)
        val index = current()
        val row = index.find(version)
        ensure(files.get(row.draft) == null)
        val before = content(row)
        val after = transform(before) ?: return@attempt VaultResult(Status.FAILED)
        publish(index, row, before, after)
    }

    private fun publish(index: Index, row: Entry, before: String, text: String): VaultResult {
        require(text.encodeToByteArray(throwOnInvalidSequence = true).size <= 4194304)
        val slot = if (row.backup == "0") "1" else "0"
        val backup = "${row.id}.$slot"
        put(backup, files.get(backup), before)
        val next = row.copy(revision = uuid(), hash = files.digest(text), backup = slot)
        commit(Index(index.entries, next))
        put(row.filename, before, text)
        commit(index.replace(next))
        return confirmed(next, text)
    }

    private fun confirmed(row: Entry, text: String): VaultResult {
        ensure(content(row) == text)
        val result = read(row.path)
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
