package com.ifyou.axonory.storage

import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.notes.VaultResult
import com.ifyou.axonory.vault.Problem
import com.ifyou.axonory.vault.Reason
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.vault.Version
import kotlin.time.Clock

/** Notes that are out of the lists, until they come back or are erased. */
internal class Trash(
    private val files: RowFiles,
    private val ledger: Ledger,
    private val readings: Readings,
    private val revisions: Revisions,
) {
    private fun now() = Clock.System.now().toEpochMilliseconds()

    /** Move a note to the trash of this vault. Unsaved text is never thrown away, so a draft must be settled before.
     * A repeated command finds the note in the trash and succeeds. */
    fun delete(version: Version): VaultResult = attempt {
        files.ensureOwn(version)
        val index = ledger.current()
        if (index.entries.any { it.id == version.noteId && !it.live }) return@attempt VaultResult(Status.OK)
        val row = index.find(version)
        if (files.get(row.draft) != null) {
            throw Rejected(Status.CONFLICT, Problem(row.path, Reason.HAS_DRAFT))
        }
        val text = files.content(row)
        ledger.shift(index, row, row.copy(revision = uuid(), kind = DELETED, removed = now()), text)
        VaultResult(Status.OK)
    }

    /** Bring a note back with its UUID and history. A taken name gets an addition, no other file is replaced. */
    fun restore(version: Version): VaultResult = attempt {
        files.ensureOwn(version)
        val index = ledger.current()
        index.entries.find { it.id == version.noteId && it.kind == "md" }?.let { return@attempt revisions.read(it.path) }
        val row = index.trashed(version)
        val text = files.content(row)
        val next = row.copy(path = Names(files, index.entries).vacant(row.path), revision = uuid(), kind = "md", removed = null)
        ledger.validate(index.replace(next).entries)
        ledger.shift(index, row, next, text)
        revisions.read(next.path)
    }

    /** Remove a note from the trash for good, together with its previous versions. */
    fun purge(version: Version): VaultResult = attempt {
        files.ensureOwn(version)
        val index = ledger.current()
        if (index.entries.any { it.id == version.noteId && it.kind == GONE }) return@attempt VaultResult(Status.OK)
        val row = index.trashed(version)
        // Files are compared as text before they are removed. Other bytes are left for the user to look at.
        for (file in files.remains(row)) {
            if (runCatching { files.get(file) }.isFailure) {
                throw Rejected(
                    Status.FAILED,
                    Problem(
                        if (files.visible) "${VaultFolder.SERVICE}/$file" else file,
                        Reason.NOT_ERASED,
                    ),
                )
            }
        }
        val next = Entry(row.id, uuid(), GONE, "-", "-", "-", now())
        ledger.commit(Index(index.entries, next))
        val settled = ledger.settlePurge(index, next)
        ledger.commit(settled)
        ensure(next in settled.entries, Status.ACCESS)
        readings.evict(row.id)
        VaultResult(Status.OK)
    }

    /** The newest deletion comes first. A null note means that it cannot be read or was changed by somebody. */
    fun list(visit: (Version, Long, KnowledgeNote?) -> Unit): VaultResult = attempt {
        val rows = ledger.current().entries.filter { it.kind == DELETED }.sortedByDescending { it.removed }
        val read = readings.survey(rows)
        for (row in rows) {
            visit(
                row.version(files.identity),
                checkNotNull(row.removed),
                read[row.id]?.takeIf {
                    it.hash == row.hash
                }?.note?.at(row, files.identity),
            )
        }
        VaultResult(Status.OK)
    }
}
