package com.ifyou.axonory.storage

import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.vault.Problem
import com.ifyou.axonory.vault.Reason
import com.ifyou.axonory.vault.Status

/** Files that are read before the reader may be stopped, and those that are only looked at. */
private const val PORTION = 24
private const val GLANCES = 128
private const val FAMILIAR = 128
private const val CACHE_FLUSH = 64

/** What the file of a note says now. Null hash and note mean that there is no file. */
internal class Reading(val hash: String?, val note: KnowledgeNote?)

internal fun KnowledgeNote.at(row: Entry, vault: String) = row.version(vault).let { if (it == version) this else copy(version = it) }

/** Descriptions of notes, kept as long as their files stay the same. */
internal class Readings(private val files: RowFiles) {
    private val known = mutableMapOf<String, Known>()
    internal val search = SearchCache(files)
    private var recalled = false

    /** Notes whose descriptions the copy on the device does not have yet. */
    private val fresh = mutableSetOf<String>()

    /** What the files of these notes say now, by the id of the note. Those that cannot be read are left out.
     * A file is read when its stamp or the registered hash is not the one of the last reading.
     * For changes of our own the hash is enough, because every write ends with a comparison. */
    fun survey(rows: List<Entry>, own: Boolean = false, watch: ((Int, Int) -> Boolean)? = null): Map<String, Reading> {
        remind()
        fun pause(left: Int) {
            if (watch?.invoke(rows.size - left, rows.size) != false) return
            keep()
            throw Rejected(Status.FAILED, Problem("", Reason.STOPPED))
        }
        val missing = rows.count { known[it.id] == null }
        val stamps = if (own) emptyMap() else stamps(rows) { pause(missing) }
        val result = HashMap<String, Reading>(rows.size * 2)
        val stale = rows.filter { row ->
            val last = known[row.id]
            val same = last != null && last.hash == row.hash && (own || (last.stamp != null && last.stamp == stamps[files.name(row)]))
            if (same) result[row.id] = Reading(last.hash, last.note)
            !same
        }
        for ((part, some) in stale.chunked(PORTION).withIndex()) {
            pause(stale.size - part * PORTION)
            val batch = files.batch?.fetchAll(some.map(files::name))
            for (row in some) {
                val text = try {
                    (if (batch == null) files.fetch(files.name(row)) else batch.getValue(files.name(row))).text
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
                val next = Known(files.digest(text), stamps[files.name(row)], describe(row.version(files.identity), text))
                known[row.id] = next
                search.record(row.id, next.hash, text)
                fresh += row.id
                result[row.id] = Reading(next.hash, next.note)
            }
        }
        return result
    }

    /** Folder by folder, because some storage lists the whole folder for a single stamp. */
    private fun stamps(rows: List<Entry>, pause: () -> Unit): Map<String, String> {
        val device = files.stamped ?: return emptyMap()
        val result = HashMap<String, String>(rows.size * 2)
        val some = mutableListOf<String>()
        fun look() {
            if (some.isEmpty()) return
            pause()
            result += device.stamps(some.toList())
            some.clear()
        }
        for (names in rows.map(files::name).groupBy { it.substringBeforeLast('/') }.values) {
            some += names
            if (some.size >= GLANCES) look()
        }
        look()
        return result
    }

    /** Whether the copy on the device describes nearly all of these notes as they are registered. */
    fun familiar(rows: List<Entry>): Boolean {
        remind()
        return rows.count { known[it.id]?.hash != it.hash } <= FAMILIAR
    }

    /** A text that was just written and compared. */
    fun remember(row: Entry, text: String) {
        known[row.id] = Known(row.hash, null, describe(row.version(files.identity), text))
        search.record(row.id, row.hash, text)
        fresh += row.id
    }

    /** Whether a note has a draft. Asked for many notes, it looks into the folder only once. */
    fun drafts(): (Entry) -> Boolean {
        val names = files.drafts() ?: return { files.get(it.draft) != null }
        return { it.draft in names }
    }

    /** Remove a purged note from memory and rewrite the device cache immediately so no metadata remains on disk. */
    fun evict(id: String) {
        remind()
        val removed = known.remove(id) != null
        fresh.remove(id)
        search.evict(id)
        val device = files.stamped ?: return
        if (removed || runCatching { device.recall() }.getOrNull() != null) writeCache(device)
    }

    private fun remind() {
        val device = files.stamped ?: return
        if (recalled) return
        recalled = true
        val last = runCatching { device.recall() }.getOrNull() ?: return
        NoteCache.decode(files.identity, files::digest, last)?.let { loaded ->
            for ((id, value) in loaded) if (id !in known) known[id] = value
        }
    }

    private fun writeCache(device: StampedFiles) {
        // Without this copy the next start is slower, nothing else.
        if (runCatching { device.remember(NoteCache.encode(files.identity, files::digest, known)) }.isSuccess) fresh.clear()
    }

    private fun keep() {
        val device = files.stamped ?: return
        if (fresh.isEmpty()) return
        writeCache(device)
    }

    /** The whole copy is written at once, so a few changed notes wait: reading them again costs less. */
    fun trim(index: Index) {
        search.trim(index)
        val rows = index.entries.filter { it.kind == "md" || it.kind == DELETED }
        val evicted = known.keys.retainAll(rows.mapTo(HashSet()) { it.id })
        val device = files.stamped ?: return
        if (evicted) {
            writeCache(device)
        } else if (fresh.size > minOf(CACHE_FLUSH, rows.size / 50)) {
            keep()
        }
    }
}
