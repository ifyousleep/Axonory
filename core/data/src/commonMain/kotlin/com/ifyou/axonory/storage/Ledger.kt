package com.ifyou.axonory.storage

import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Problem
import com.ifyou.axonory.vault.Reason
import com.ifyou.axonory.vault.Status

private val BACKUPS = setOf("-", "0", "1")
private val LIVE_KINDS = setOf("md", "dir", "bin")
private val INACTIVE_KINDS = setOf(DELETED, GONE)

/** The rules of a registry, whether its files are there or not. */
internal class RowRules(private val identity: String) {
    fun validate(rows: List<Entry>) {
        val names = mutableMapOf<String, String>()
        val ids = mutableSetOf<String>()
        for (row in rows) {
            checkAlone(row)
            require(ids.add(row.id))
            // A deleted note only remembers its path, others may take it.
            if (row.live) ensure(names.put(row.key, row.path) == null)
        }
        val dirs = rows.filter { it.kind == "dir" }.map { it.path }.toSet()
        for (row in rows) {
            if (row.live) {
                Paths.parent(row.path).let {
                    if (it.isNotEmpty() && it !in dirs) throw Rejected(Status.CONFLICT, Problem(it, Reason.FOLDER_MISSING))
                }
            }
        }
    }

    fun checkAlone(row: Entry) {
        if (row.sound) return
        require(validId(row.id) && validId(row.revision))
        require(row.backup in BACKUPS)
        require(row.kind in if (row.live) LIVE_KINDS else INACTIVE_KINDS)
        if (row.kind != GONE) {
            require(row.path.isNotEmpty() && Paths.validFolder(row.path) && row.path.count { it == '/' } < 64)
            val note = row.kind == "md" || row.kind == DELETED
            require(row.kind == "dir" || note == row.path.endsWith(".md", true))
            if (note) requireNotNull(Paths.document(identity, row.path))
        }
        row.sound = true
    }
}

/** The registry of a vault together with the files that it describes. Every step first writes its intent here. */
internal class Ledger(private val files: RowFiles) {
    private val rules = RowRules(files.identity)
    private val registry = Registry(files, if (files.visible) VISIBLE else PRIVATE)
    private val settlement = Settlement(files, ::validate)

    fun validate(rows: List<Entry>) = rules.validate(rows)
    fun checkAlone(row: Entry) = rules.checkAlone(row)

    /** The registry of a new vault, written after everything that it names. */
    fun create(rows: List<Entry>) {
        validate(rows)
        registry.create(Index(rows))
    }

    fun commit(index: Index) {
        if (index.validated) {
            index.pending?.let(::checkAlone)
            index.replacedEntry?.let(::checkAlone)
        } else {
            validate(index.entries)
            index.validated = true
        }
        registry.write(index)
    }

    fun stable(folder: FolderSurvey): Index = registry.read(folder) { validate(it.entries) }.also { ensure(it.pending == null) }

    /** Removes what the step of a new folder needed. The mark tells whose the folder is, so it stays as long as the intent does. */
    fun clean(row: Entry) {
        val staged = files.staged ?: return
        val index = runCatching { registry.read { validate(it.entries) } }.getOrNull() ?: return
        if (index.pending?.id == row.id) return
        val stage = VaultFolder.stage(row)
        val mark = VaultFolder.mark(row)
        val left = if (index.entries.any { it.id == row.id }) {
            listOf(Paths.child(row.path, mark))
        } else {
            listOf(Paths.child(stage, mark), stage)
        }
        for (directory in left) {
            val _ = runCatching { staged.rmdir(directory) }
        }
    }

    fun current(): Index {
        val index = registry.read { validate(it.entries) }
        val next = index.pending ?: return index.also { it.validated = true }
        val settled = settlement.settle(index, next)
        validate(settled.entries)
        settled.validated = true
        // A folder that cannot be written stays readable. The intent then waits there and is met again the next time.
        if (files.visible) {
            try {
                registry.write(settled)
                if (next.kind == "dir") clean(next)
            } catch (_: Exception) {}
        } else {
            registry.write(settled)
        }
        return settled
    }

    fun settlePurge(index: Index, next: Entry) = settlement.settlePurge(index, next)

    /** A private file keeps its name wherever its note goes, so there the registry alone decides. */
    fun shift(index: Index, row: Entry, next: Entry, text: String) {
        if (files.visible) {
            commit(Index(index.entries, next))
            // Only an earlier attempt could have left this note in the trash. A file at a path belongs to the user.
            files.write(files.name(next), if (next.live) null else files.get(files.name(next)), text)
            files.write(files.name(row), text, null)
        }
        commit(index.replace(next))
    }
}
