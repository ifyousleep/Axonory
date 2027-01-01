package com.ifyou.axonory.storage

import com.ifyou.axonory.forms.CardRules
import com.ifyou.axonory.notes.VaultResult
import com.ifyou.axonory.vault.FolderNames
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Problem
import com.ifyou.axonory.vault.Reason
import com.ifyou.axonory.vault.Status

/** Makes empty folders. They are only added here: nothing that lies in the vault is taken over, moved or removed. */
internal class Folders(private val files: RowFiles, private val ledger: Ledger) {
    /** Everything is checked before the first folder appears. The names are the same in both kinds of vaults, because a private
     * one can be exported to a folder. */
    fun create(path: String, parents: Boolean): VaultResult = attempt {
        val index = ledger.current()
        val names = Names(files, index.entries)
        val missing = missing(path, names)
        if (missing.size > 1 && !parents) throw Rejected(Status.CONFLICT, Problem(Paths.parent(path), Reason.FOLDER_MISSING))
        // The rest lies in the first one, which does not exist yet.
        names.ensureFree(missing.first())
        var known = index
        for (folder in missing) known = add(known, folder)
        VaultResult(Status.OK)
    }

    private fun missing(path: String, names: Names): List<String> {
        fun refuse(reason: Reason, at: String = path, status: Status = Status.FAILED): Nothing = throw Rejected(status, Problem(at, reason))
        if (path.isEmpty() || !path.split('/').all(Paths::validName)) refuse(Reason.NOT_PORTABLE)
        if (!Paths.validFolder(path)) refuse(Reason.LONG_NAME)
        if (CardRules.tooDeep(path)) refuse(Reason.TOO_DEEP)
        names.taken(path)?.let { refuse(Reason.PATH_TAKEN, it, Status.CONFLICT) }
        val missing = generateSequence(path) { Paths.parent(it) }.takeWhile { !names.folder(it) }.toList().asReversed()
        // A note, or the same name in other letters, stands where a parent should be.
        missing.firstNotNullOfOrNull(names::taken)?.let { refuse(Reason.PATH_TAKEN, it, Status.CONFLICT) }
        // A private vault may have older folders with other names, and they still take new ones.
        if (!missing.all { FolderNames.valid(it.substringAfterLast('/')) }) refuse(Reason.NOT_PORTABLE)
        return missing
    }

    /** The directory is made under a name of its own before the intent. So whenever the intent is met later, that name tells whether
     * the folder has got its place: while the stage is there, a directory at the path is somebody else's. */
    private fun add(index: Index, path: String): Index {
        val row = Entry(uuid(), uuid(), "dir", files.digest(""), "-", path)
        val next = index.replace(row)
        ledger.validate(next.entries)
        if (!files.visible) return next.also(ledger::commit)
        val staged = files.staged ?: throw Rejected(Status.ACCESS)
        val stage = VaultFolder.stage(row)
        files.mkdir(stage).let { ensure(it == Status.OK, if (it == Status.CONFLICT) Status.ACCESS else it) }
        val status = try {
            ledger.commit(Index(index.entries, row))
            staged.publish(stage, path).also { if (it == Status.OK) ledger.commit(next) }
        } catch (e: Exception) {
            // The folder may have its name although a step has failed. Then the registry already knows it, or finds it now.
            val now = runCatching { ledger.current() }.getOrNull() ?: throw e
            if (now.entries.any { it.id == row.id }) return now
            ledger.unstage(row)
            throw e
        }
        if (status == Status.OK) return next
        // If the intent cannot be taken back now, the next reading still sees the stage and does it.
        val _ = runCatching { ledger.commit(index) }
        ledger.unstage(row)
        throw Rejected(status, Problem(path, Reason.FILE_EXISTS).takeIf { status == Status.CONFLICT })
    }
}
