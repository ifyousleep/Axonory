package com.ifyou.axonory.storage

import com.ifyou.axonory.notes.BackupOmission
import kotlin.io.encoding.Base64

/** A new, private scratch file. No vault paths are passed to it. */
interface BackupBuffer : BackupSource {
    @Throws(Exception::class)
    fun append(bytes: ByteArray)

    @Throws(Exception::class)
    fun reset()
}

/** Optional strict read for adapters whose normal editor reads can replace damaged UTF-8. */
interface BackupReads {
    @Throws(Exception::class)
    fun strict(name: String): FileValue
}

internal class Part(val name: String, val offset: Long, val size: Int, val digest: String)

class SnapshotStep internal constructor(
    val snapshot: FrozenBackup? = null,
    val problem: BackupProblem? = null,
    private val pending: FrozenBackup? = null,
    val omissions: List<BackupOmission> = emptyList(),
) {
    val missing get() = pending?.missing.orEmpty()
    fun confirmIncomplete(): FrozenBackup = checkNotNull(pending)
}

/** Advance on the owning Writer, yielding between files. Two matching passes bracket the snapshot point.
 * Only FrozenBackup may leave that worker. A retry discards the entire attempt. */
class VaultSnapshot internal constructor(
    private val files: RowFiles,
    private val ledger: Ledger,
    private val drafts: Boolean,
    private val spool: BackupBuffer,
) {
    private class Input(val name: String, val key: String, val row: Entry? = null)

    private var rows = emptyList<Entry>()
    private var waiting = emptySet<String>()
    private val inputs = mutableListOf<Input>()
    private val parts = mutableListOf<Part>()
    private val missing = linkedSetOf<String>()
    private var compared = 0
    private val changed = mutableMapOf<String, Entry>()
    private var attempts = 0
    private var at = 0
    private var path = BackupNames.REGISTRY
    private var ended = false

    private fun draftNames(): Set<String> = if (drafts) {
        files.drafts() ?: throw Unfit(BackupIssue.UNREADABLE, "drafts")
    } else {
        emptySet()
    }

    private fun start() {
        attempts++
        spool.reset()
        inputs.clear()
        parts.clear()
        changed.clear()
        missing.clear()
        compared = 0
        at = 0
        path = BackupNames.REGISTRY
        rows = ledger.current().entries.toList()
        val now = draftNames()
        waiting.find { it !in now }?.let { throw Unfit(BackupIssue.MISSING, "drafts/$it") }
        waiting = now
        val left = waiting.toMutableSet()
        for (row in rows) {
            if (row.kind == GONE || row.kind == "dir") continue
            inputs += Input(BackupNames.content(row), files.name(row), row)
            if (row.backup != "-") inputs += Input(BackupNames.previous(row), "${row.id}.${row.backup}")
            if (row.kind == "md" && left.remove(row.draft)) inputs += Input(BackupNames.draft(row), row.draft)
        }
        if (left.remove(VaultFolder.THOUGHT_DRAFT)) inputs += Input(BackupNames.THOUGHT, VaultFolder.THOUGHT_DRAFT)
        left.firstOrNull()?.let { throw Unfit(BackupIssue.UNEXPECTED, it) }
        fit(inputs.size + 2 <= MOST_FILES, BackupIssue.LIMIT)
    }

    private fun read(input: Input): ByteArray? {
        path = input.name
        val text = files.strict(input.key)
        if (text == null) {
            // A listed draft must be readable. Never retry by silently dropping it.
            fit(!path.startsWith("drafts/"), BackupIssue.MISSING, path)
            return null
        }
        val row = input.row
        val binary = row?.kind == "bin"
        val bytes = if (binary) Base64.decode(text) else text.encodeToByteArray(throwOnInvalidSequence = true)
        fit(bytes.size <= BackupNames.limit(path), BackupIssue.LIMIT, path)
        val external = row?.takeIf { files.visible && it.kind == "md" && it.draft !in waiting }
        if (external != null && files.digest(text) != external.hash) {
            fit(files.get(external.draft) == null, BackupIssue.INCONSISTENT, path)
            changed[external.id] = files.renewed(external, text)
        }
        return bytes
    }

    private fun add(bytes: ByteArray) {
        fit(spool.size + bytes.size <= MOST_BYTES, BackupIssue.LIMIT, path)
        parts += Part(path, spool.size, bytes.size, sha256(bytes))
        try {
            spool.append(bytes)
        } catch (_: Exception) {
            throw Unfit(BackupIssue.NOT_WRITTEN, path)
        }
    }

    private fun finish(): SnapshotStep {
        path = BackupNames.REGISTRY
        // Bypass the ledger's index cache on the final comparison.
        val current = Ledger(files).current()
        fit(current.entries == rows && waiting == draftNames(), BackupIssue.INCONSISTENT, path)
        val finalRows = rows.map { changed[it.id] ?: it }
        val title = registryTitle(if (files.visible) VISIBLE else PRIVATE, files.identity)
        val index = encodeIndex(title, 1, finalRows, files::digest).encodeToByteArray()
        fit(index.size <= VaultFolder.REGISTRY_LIMIT, BackupIssue.LIMIT, path)
        add(index)
        // External revisions belong to the archive only. A checkpoint may have arrived after pass two.
        for (row in changed.values) {
            path = BackupNames.content(row)
            fit(files.get(row.draft) == null, BackupIssue.INCONSISTENT, path)
        }
        val frozen = FrozenBackup(parts.toList(), spool, drafts, missing.toList())
        return if (missing.isEmpty()) {
            SnapshotStep(snapshot = frozen)
        } else {
            SnapshotStep(
                problem = BackupProblem(BackupIssue.MISSING, missing.first()),
                pending = frozen,
                omissions = BackupNames.describe(rows, missing),
            )
        }
    }

    /** Both fields null means enqueue another step. Stop calling to cancel. */
    fun advance(): SnapshotStep {
        check(!ended)
        val result = try {
            fit(!files.retired, BackupIssue.WRONG_IDENTITY)
            if (attempts == 0) start()
            if (at == inputs.size * 2) {
                finish()
            } else {
                val i = at % inputs.size
                val bytes = read(inputs[i])
                if (at < inputs.size) {
                    if (bytes == null) missing.add(path) else add(bytes)
                } else {
                    fit((bytes == null) == (path in missing), BackupIssue.INCONSISTENT, path)
                    if (bytes != null) fit(sha256(bytes) == parts[compared++].digest, BackupIssue.INCONSISTENT, path)
                }
                at++
                SnapshotStep()
            }
        } catch (e: Unfit) {
            if (e.issue == BackupIssue.INCONSISTENT && attempts < 3) {
                attemptsPending()
            } else {
                SnapshotStep(problem = BackupProblem(e.issue, e.path))
            }
        } catch (_: Exception) {
            SnapshotStep(problem = BackupProblem(BackupIssue.UNREADABLE, path))
        }
        ended = result.problem != null || result.snapshot != null
        return result
    }

    private fun attemptsPending(): SnapshotStep = try {
        start()
        SnapshotStep()
    } catch (e: Unfit) {
        SnapshotStep(problem = BackupProblem(e.issue, e.path))
    } catch (_: Exception) {
        SnapshotStep(problem = BackupProblem(BackupIssue.UNREADABLE, path))
    }
}
