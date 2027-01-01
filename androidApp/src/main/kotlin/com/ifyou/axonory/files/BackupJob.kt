package com.ifyou.axonory.files

import android.net.Uri
import com.ifyou.axonory.R
import com.ifyou.axonory.notes.BackupOmission
import com.ifyou.axonory.presentation.BackupIntent
import com.ifyou.axonory.presentation.BackupPhase
import com.ifyou.axonory.storage.BackupIssue
import com.ifyou.axonory.storage.FrozenBackup
import com.ifyou.axonory.storage.RestoreAs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

internal class ArchiveResult(val message: Int, val detail: String = "", val known: Vaults.Known? = null, val id: String? = null)

/** The I/O coroutine sees only scratch files. All access to the owner goes through the window's dispatcher. */
internal class BackupJob(private val device: Vaults, private val worker: CoroutineDispatcher, private val send: (BackupIntent) -> Unit) {
    private val decision = CompletableDeferred<Boolean>()
    private fun phase(value: BackupPhase) = send(BackupIntent.Progress(value))

    fun confirm() {
        decision.complete(true)
    }

    private suspend fun review(omissions: List<BackupOmission>) {
        send(BackupIntent.Review(omissions))
        if (!decision.await() || stopped) refuse(BackupIssue.CANCELLED)
    }

    private val archives = device.archives
    private val folder = CompletableDeferred<Uri?>()

    @Volatile private var stopped = false

    private fun running() = !stopped

    fun cancel() {
        stopped = true
        decision.cancel()
        folder.cancel()
    }

    fun destination(tree: Uri?) {
        if (tree == null) {
            stopped = true
            decision.complete(false)
        }
        folder.complete(tree)
    }

    suspend fun run(uri: Uri, id: String?, option: Boolean): ArchiveResult = try {
        if (id == null) restore(uri, option) else save(uri, id, option)
    } catch (e: CancellationException) {
        throw e
    } catch (e: ArchiveFailure) {
        val message = when (e.problem.issue) {
            BackupIssue.CANCELLED -> R.string.selection_canceled
            BackupIssue.WRONG_IDENTITY -> R.string.backup_identity
            BackupIssue.NOT_EMPTY -> R.string.backup_occupied
            BackupIssue.NO_SPACE -> R.string.backup_space
            BackupIssue.INCONSISTENT -> R.string.backup_conflict
            BackupIssue.LIMIT -> R.string.backup_limit
            BackupIssue.UNREADABLE -> R.string.backup_unreadable
            BackupIssue.MISSING -> R.string.backup_missing
            BackupIssue.COLLISION -> R.string.backup_collision
            BackupIssue.NOT_WRITTEN -> R.string.backup_write_failed
            else -> R.string.backup_invalid
        }
        ArchiveResult(if (stopped) R.string.selection_canceled else message, e.problem.path.orEmpty())
    } catch (e: Exception) {
        ArchiveResult(if (stopped) R.string.selection_canceled else R.string.backup_write_failed, (e as? Refusal)?.message.orEmpty())
    }

    private suspend fun restore(uri: Uri, fork: Boolean) = archives.scratch(::running).use { input ->
        val backup = archives.load(uri, input)
        if (backup.omissions.isNotEmpty()) {
            review(backup.omissions)
            backup.confirmIncomplete()
        }
        val tree = if (backup.visible) {
            phase(BackupPhase.PARENT)
            folder.await() ?: refuse(BackupIssue.CANCELLED)
        } else {
            null
        }
        phase(BackupPhase.RESTORING)
        val how = if (fork) RestoreAs.FORK else RestoreAs.ORIGINAL
        val restored = withContext(worker) { device.restore(backup, how, tree, ::running) }
        ArchiveResult(R.string.backup_restored, restored.name, restored.known, restored.id)
    }

    private suspend fun freeze(id: String, drafts: Boolean, spool: Scratch): FrozenBackup {
        val cursor = withContext(worker) { device.owner.snapshot(id, drafts, spool) } ?: refuse(BackupIssue.WRONG_IDENTITY)
        while (running()) {
            val step = withContext(worker) { cursor.advance() }
            if (step.omissions.isNotEmpty()) {
                review(step.omissions)
                return step.confirmIncomplete()
            }
            step.problem?.let { throw ArchiveFailure(it) }
            step.snapshot?.let { return it }
        }
        refuse(BackupIssue.CANCELLED)
    }

    private suspend fun save(tree: Uri, id: String, drafts: Boolean) = archives.scratch(::running).use { spool ->
        val snapshot = freeze(id, drafts, spool)
        phase(BackupPhase.PACKING)
        archives.scratch(::running).use { output ->
            val checked = snapshot.pack(output, ::running)
            checked.problem?.let { throw ArchiveFailure(it) }
            phase(BackupPhase.PUBLISHING)
            val name = archives.publish(tree, output, snapshot.missing.isNotEmpty())
            ArchiveResult(R.string.backup_saved, name)
        }
    }
}
