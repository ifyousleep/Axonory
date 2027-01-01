package com.ifyou.axonory.storage

import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.notes.VaultResult
import com.ifyou.axonory.search.BodyMatches
import com.ifyou.axonory.vault.Problem
import com.ifyou.axonory.vault.Reason
import com.ifyou.axonory.vault.Status
import kotlin.concurrent.Volatile

/** Committed notes for the scenarios: all of them, or only what has changed since the last time. */
internal class Scanner(private val files: RowFiles, private val ledger: Ledger, private val readings: Readings) {
    /** The notes as the scenarios know them, and those that could not be read. */
    private class Shown(index: Index, val skipped: Map<String, Problem> = emptyMap()) {
        val rows = index.entries.filter { it.kind == "md" }.associateBy { it.id }
    }
    private var shown: Shown? = null

    /** Paths of the folders, remembered so that the lists need no other look at the registry. */
    @Volatile var folders: List<String>? = null
        private set
    private fun registry() = ledger.current().also { index -> folders = index.entries.filter { it.kind == "dir" }.map { it.path } }

    /** Committed Markdown only. Never open or consume editor checkpoints during a scan. */
    fun scan(watch: ((Int, Int) -> Boolean)? = null, visit: (KnowledgeNote) -> Unit): VaultResult = attempt {
        val index = registry()
        val read = readings.survey(index.entries.filter { it.kind == "md" }, watch = watch)
        shown = null
        if (files.visible) return@attempt scanFolder(index, read, visit)
        val missing = mutableMapOf<String, Problem>()
        for (row in index.entries) {
            if (row.kind == "md") {
                val reading = read[row.id] ?: throw Rejected(Status.FAILED, Problem(row.path, Reason.FILE_UNREADABLE))
                if (reading.hash == null) {
                    missing[row.id] = files.problem(row, true)
                    continue
                }
                if (reading.hash != row.hash) throw Rejected(Status.CONFLICT, files.problem(row, false))
                visit(checkNotNull(reading.note).at(row, files.identity))
            }
        }
        shown = Shown(index, missing)
        readings.trim(index)
        VaultResult(Status.OK, skipped = missing.values.toList())
    }

    /** One file that is gone or unreadable must not hide the others. Edits from outside become new revisions,
     * unless a draft still waits for the choice of the user. */
    private fun scanFolder(index: Index, read: Map<String, Reading>, visit: (KnowledgeNote) -> Unit): VaultResult {
        val skipped = mutableMapOf<String, Problem>()
        val found = mutableListOf<Pair<Entry, KnowledgeNote>>()
        val rows = index.entries.map { row ->
            if (row.kind != "md") return@map row
            val reading = read[row.id]
            if (reading == null) {
                skipped[row.id] = Problem(row.path, Reason.FILE_UNREADABLE)
                return@map row
            }
            if (reading.hash == null) {
                skipped[row.id] = files.problem(row, true)
                return@map row
            }
            val next = if (reading.hash == row.hash || files.get(row.draft) != null) {
                row
            } else {
                row.copy(hash = reading.hash, revision = uuid())
            }
            next.also { found.add(it to checkNotNull(reading.note)) }
        }
        // A folder that cannot be written stays readable. The old revisions then refuse every change.
        val changed = rows.indices.any { rows[it] !== index.entries[it] }
        val kept = !changed || runCatching { ledger.commit(Index(rows)) }.isSuccess
        val before = if (kept) emptyMap() else index.entries.associateBy { it.id }
        for ((row, note) in found) visit(note.at(if (kept) row else before.getValue(row.id), files.identity))
        shown = Shown(if (kept) Index(rows) else index, skipped)
        readings.trim(index)
        return VaultResult(Status.OK, skipped = skipped.values.toList())
    }

    /** The notes that the registry vouches for, from the copy on the device. Only the few that it lacks are read. */
    fun recall(visit: (KnowledgeNote) -> Unit): Boolean = runCatching {
        val index = registry()
        val rows = index.entries.filter { it.kind == "md" }
        if (!readings.familiar(rows)) return false
        val read = readings.survey(rows, own = true)
        val skipped = mutableMapOf<String, Problem>()
        val found = rows.mapNotNull { row ->
            val reading = read[row.id]
            when {
                reading != null && reading.hash == row.hash -> checkNotNull(reading.note).at(row, files.identity)

                !files.visible -> return false

                // As in scanFolder: one file must not hide the others, and a draft waits for the user.
                reading == null -> null.also { skipped[row.id] = Problem(row.path, Reason.FILE_UNREADABLE) }

                reading.hash == null -> null.also { skipped[row.id] = files.problem(row, true) }

                files.get(row.draft) != null -> checkNotNull(reading.note).at(row, files.identity)

                else -> return false
            }
        }
        found.forEach(visit)
        shown = Shown(index, skipped)
    }.isSuccess

    /** Notes that wait with a draft. Their texts are not read. */
    fun drafts(): Set<String>? = runCatching {
        val drafted = readings.drafts()
        ledger.current().entries.filter { it.kind == "md" && drafted(it) }.mapTo(HashSet()) { it.id }
    }.getOrNull()

    fun matchBodies(terms: List<String>, partial: Map<String, List<String>>): BodyMatches {
        val rows = shown?.rows?.values?.toList()
            ?: runCatching { ledger.current().entries.filter { it.kind == "md" } }.getOrElse {
                return BodyMatches(emptySet(), 0, 0)
            }
        return readings.search.match(rows, terms, partial)
    }

    fun bodySnippets(noteIds: List<String>, terms: List<String>, phrase: String, isCurrent: () -> Boolean): Map<String, String> {
        val rows = shown?.rows?.values?.toList()
            ?: runCatching { ledger.current().entries.filter { it.kind == "md" } }.getOrNull() ?: return emptyMap()
        return readings.search.snippets(rows, noteIds, terms, phrase, isCurrent)
    }

    fun indexBodies(watch: ((Int, Int) -> Boolean)?): Boolean {
        val rows = runCatching { ledger.current().entries.filter { it.kind == "md" } }.getOrNull() ?: return false
        return readings.search.indexMissing(rows, watch)
    }

    /** The registry tells what has changed since then, so nothing else is looked at. */
    fun update(visit: (KnowledgeNote) -> Unit, gone: (String) -> Unit): VaultResult = attempt {
        val last = shown ?: throw Rejected(Status.CONFLICT)
        val index = registry()
        val rows = index.entries.filter { it.kind == "md" }
        val changed = rows.filter { last.rows[it.id] != it }
        val left = last.rows.keys - rows.mapTo(HashSet()) { it.id }
        val read = readings.survey(changed, own = true)
        // Somebody else has been here, too. Only a scan can tell the rest.
        for (row in changed) ensure(read[row.id]?.hash == row.hash)
        for (row in changed) visit(checkNotNull(read.getValue(row.id).note).at(row, files.identity))
        left.forEach(gone)
        val skipped = if (last.skipped.isEmpty()) last.skipped else last.skipped - left - changed.mapTo(HashSet()) { it.id }
        if (changed.isNotEmpty() || left.isNotEmpty()) {
            shown = Shown(index, skipped)
            readings.trim(index)
        }
        VaultResult(Status.OK, skipped = skipped.values.toList())
    }
}
