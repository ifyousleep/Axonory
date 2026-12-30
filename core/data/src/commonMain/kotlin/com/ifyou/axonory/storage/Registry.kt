package com.ifyou.axonory.storage

import com.ifyou.axonory.notes.VaultResult
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Problem
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.vault.nfc
import kotlin.uuid.Uuid

internal class Rejected(val status: Status, val problem: Problem? = null) : Exception()
internal fun ensure(ok: Boolean, status: Status = Status.CONFLICT) {
    if (!ok) throw Rejected(status)
}

/** Whatever goes wrong inside becomes a refusal, so nothing is thrown at the caller. */
internal fun attempt(action: () -> VaultResult): VaultResult = try {
    action()
} catch (e: Rejected) {
    VaultResult(e.status, problem = e.problem)
} catch (_: Exception) {
    VaultResult(Status.FAILED)
}

internal const val FORMAT = "SBV3"
internal const val PRIVATE = "private"
internal const val VISIBLE = "folder"

/** In the trash. The text waits in the service folder, or under its old private name. */
internal const val DELETED = "del"

/** Removed for good. The mark keeps the UUID taken and will tell other devices about the deletion. */
internal const val GONE = "gone"

internal fun uuid() = Uuid.random().toString()
internal fun validId(value: String) = Uuid.parse(value).toString() == value

internal fun nameKey(path: String) = nfc(path).lowercase()

internal data class Entry(
    val id: String,
    val revision: String,
    val kind: String,
    val hash: String,
    val backup: String,
    val path: String,
    /** When the note was deleted, in milliseconds. */
    val removed: Long? = null,
) {
    val draft get() = "$id.draft"
    private var lower: String? = null

    /** Unique among the live rows. */
    val key get() = lower ?: path.lowercase().also { lower = it }
    private var composed: String? = null

    /** What a new name is compared with. Remembered, because every new name looks at all the rows. */
    val name get() = composed ?: nameKey(path).also { composed = it }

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

internal class Index(val entries: List<Entry>, val pending: Entry? = null) {
    internal var validated: Boolean = false
    internal val stamp: Any = Any()
    internal var parentStamp: Any? = null
    internal var replacedEntry: Entry? = null

    fun replace(next: Entry): Index {
        val rows = entries.toMutableList()
        val at = rows.indexOfFirst { it.id == next.id }
        if (at < 0) rows += next else rows[at] = next
        return Index(rows).also {
            if (at >= 0) {
                it.parentStamp = stamp
                it.replacedEntry = next
            }
        }
    }
    fun find(version: Version): Entry {
        val row = entries.singleOrNull { it.id == version.noteId && it.kind == "md" }
        ensure(row != null && row.revision == version.revision && row.path == version.address.path)
        return checkNotNull(row)
    }
    fun trashed(version: Version): Entry {
        val row = entries.singleOrNull { it.id == version.noteId && it.kind == DELETED }
        ensure(row != null && row.revision == version.revision)
        return checkNotNull(row)
    }
}

/** What the first file of a registry says. A backup holds the same text. */
internal class SealedIndex(val title: String, val number: Int, val digest: String, val rows: Map<String, Entry>)

internal fun registryTitle(kind: String, identity: String) = "$FORMAT\t$kind\t$identity"

internal fun sealed(body: String, digest: (String) -> String) = digest(body) + "\n" + body
internal fun opened(text: String, digest: (String) -> String) =
    text.substringAfter('\n').also { require(text.substringBefore('\n') == digest(it)) }

internal fun encodeIndex(title: String, number: Int, rows: List<Entry>, digest: (String) -> String) = sealed(
    buildString {
        append(title).append('\t').append(number)
        for (row in rows) append('\n').append(row.encode())
    },
    digest,
)

/** Throws unless the text is whole. The rows are not compared with each other yet. */
internal fun decodeIndex(text: String, digest: (String) -> String): SealedIndex {
    val lines = opened(text, digest).split('\n')
    val rows = LinkedHashMap<String, Entry>(lines.size * 2)
    for (i in 1 until lines.size) Entry.decode(lines[i]).let { require(rows.put(it.id, it) == null) }
    return SealedIndex(
        lines.first().substringBeforeLast('\t'),
        lines.first().substringAfterLast('\t').toInt(),
        text.substringBefore('\n'),
        rows,
    )
}

/** Rows of all notes, folders and attachments in two files.
 *
 * The index holds every row and is written rarely. The log holds the rows that differ from it, those that have left it
 * and the pending intent, so a step writes a few kilobytes in a vault of any size. Both start with their digest.
 * Every index has a number. The log names the number and the digest of its index:
 * - the same number: the log is applied, and any other index is a damage;
 * - the one before: a new index was written, which holds all of that log, and then the work has stopped. The log is over;
 * - a missing log or any other number: a part of the folder has been lost or not copied yet, nothing is guessed.
 * The log is created before the index, which makes a folder a vault. */
internal class Registry(private val files: WorkingFiles, kind: String) {
    private val title = registryTitle(kind, files.identity)

    private class Base(val number: Int, val digest: String, val rows: Map<String, Entry>)
    private var base: Base? = null

    /** The log as it was read or written last, and what both files say together. */
    private var snapshot: String? = null
    private var state: Index? = null
    private var lastChanged: List<Entry>? = null
    private var lastLeft: Collection<String>? = null

    private fun put(name: String, expected: String?, value: String) {
        require(value.encodeToByteArray().size <= VaultFolder.REGISTRY_LIMIT)
        val status = files.put(name, expected, value)
        ensure(status == Status.OK, status)
    }

    private fun readBase(survey: FolderSurvey?): Base {
        val index = decodeIndex(requireNotNull(readFile(VaultFolder.INDEX, survey)), files::digest)
        require(index.title == title)
        return Base(index.number, index.digest, index.rows)
    }

    private fun readFile(name: String, survey: FolderSurvey?) = if (survey == null) files.get(name) else survey.inspect(name).text

    /** The log is read every time, so a change by somebody else is noticed. The index only when the log asks for it. */
    fun read(survey: FolderSurvey? = null, check: (Index) -> Unit): Index {
        val text = requireNotNull(readFile(VaultFolder.LOG, survey))
        if (text == snapshot) state?.let { return it }
        val lines = opened(text, files::digest).split('\n')
        val head = lines[0].split('\t')
        require(head.size == 5 && lines[0].startsWith("$title\t"))
        val number = head[3].toInt()
        val from = base?.takeIf { it.number == number && it.digest == head[4] } ?: readBase(survey)
        // The index is renewed only between two steps, so such a log has no intent.
        val index = if (number == from.number - 1 && lines[1].isEmpty()) {
            Index(from.rows.values.toList())
        } else {
            require(number == from.number && head[4] == from.digest)
            val rows = LinkedHashMap(from.rows)
            for (i in 2 until lines.size) {
                val line = lines[i]
                if (line.startsWith(LEFT)) {
                    requireNotNull(rows.remove(line.removePrefix(LEFT)))
                } else {
                    Entry.decode(line).let { rows[it.id] = it }
                }
            }
            Index(rows.values.toList(), lines[1].takeIf { it.isNotEmpty() }?.let(Entry::decode))
        }
        check(index)
        base = from
        snapshot = text
        state = index
        lastChanged = null
        lastLeft = null
        return index
    }

    private fun log(on: Base, changed: List<Entry>, left: Collection<String>, pending: Entry?) = sealed(
        buildString {
            append(title).append('\t').append(on.number).append('\t').append(on.digest).append('\n')
            if (pending != null) append(pending.encode())
            for (row in changed) append('\n').append(row.encode())
            for (id in left) append('\n').append(LEFT).append(id)
        },
        files::digest,
    )

    private fun encode(number: Int, rows: List<Entry>) = encodeIndex(title, number, rows, files::digest)

    fun create(index: Index) {
        forget()
        ensure(files.get(VaultFolder.INDEX) == null)
        val text = encode(1, index.entries)
        val first = Base(1, text.substringBefore('\n'), index.entries.associateBy { it.id })
        val log = log(first, emptyList(), emptyList(), null)
        put(VaultFolder.LOG, null, log)
        put(VaultFolder.INDEX, null, text)
        accept(first, log, index, emptyList(), emptyList())
    }

    fun write(index: Index) {
        val on = checkNotNull(base)
        val (changed, left) = diff(on, index)
        val text = log(on, changed, left, index.pending)
        // After a failure nobody knows which bytes are there, so they are read again.
        val before = snapshot
        put(VaultFolder.LOG, before, text)
        accept(on, text, index, changed, left)
        // The path of an erased note must not stay in the index either.
        val erased = changed.any { it.kind == GONE && on.rows[it.id]?.kind.let { kind -> kind != null && kind != GONE } }
        // The step itself is confirmed by the log. When this fails, the next step tries again.
        if (index.pending == null && (erased || changed.size + left.size > LOG_ROWS)) runCatching { fold(on, index) }.onFailure { forget() }
    }

    private fun diff(on: Base, index: Index): Pair<List<Entry>, Collection<String>> {
        val cur = state
        val prevChanged = lastChanged
        val prevLeft = lastLeft
        if (cur != null && prevChanged != null && prevLeft != null) {
            if (index.entries === cur.entries) return prevChanged to prevLeft
            val replaced = index.replacedEntry
            if (index.parentStamp === cur.stamp && replaced != null) {
                val updated = prevChanged.filter { it.id != replaced.id }.let { rest ->
                    if (on.rows[replaced.id] == replaced) rest else rest + replaced
                }
                return updated to prevLeft
            }
        }
        val changed = index.entries.filter { on.rows[it.id] != it }
        val left = if (index.entries.size - changed.count { it.id !in on.rows } == on.rows.size) {
            emptyList()
        } else {
            on.rows.keys - index.entries.mapTo(HashSet()) { it.id }
        }
        return changed to left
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
        accept(next, log, index, emptyList(), emptyList())
    }

    private fun accept(on: Base, text: String, index: Index, changed: List<Entry>, left: Collection<String>) {
        index.parentStamp = null
        index.replacedEntry = null
        base = on
        snapshot = text
        state = index
        lastChanged = changed
        lastLeft = left
    }

    private fun forget() {
        base = null
        snapshot = null
        state = null
        lastChanged = null
        lastLeft = null
    }

    private companion object {
        const val LEFT = "-\t"

        /** A log of this size is written as fast as a note. */
        const val LOG_ROWS = 200
    }
}
