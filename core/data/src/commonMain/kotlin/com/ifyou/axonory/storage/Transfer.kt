package com.ifyou.axonory.storage

import com.ifyou.axonory.notes.VaultResult
import com.ifyou.axonory.vault.FolderNames
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Problem
import com.ifyou.axonory.vault.Reason
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.vault.nfc

/** Fills a new vault and copies a vault out. */
internal class Transfer(private val files: RowFiles, private val ledger: Ledger) {
    /** Fill a new vault with committed notes of another one. Notes keep their UUIDs, the other vault stays as it is. */
    fun initializeFrom(other: Transfer): VaultResult = attempt {
        require(other.files.identity != files.identity)
        ensure(files.get(VaultFolder.INDEX) == null)
        val skipped = mutableListOf<Problem>()
        val renamed = mutableListOf<Problem>()
        val rows = mutableListOf<Entry>()
        val names = Names(files)
        val folders = mutableMapOf("" to "")
        // Folders come before what is in them, and names that need no change before those that could take them.
        for (row in other.ledger.current().entries.sortedWith(
            compareBy({ it.path.count { c -> c == '/' } }, {
                it.portable !=
                    it.path.substringAfterLast('/')
            }),
        )) {
            if (row.kind == GONE) {
                rows += row
                continue
            }
            val path = if (files.visible) names.place(row, folders) else row.path
            val data = if (row.kind == "dir") {
                ""
            } else {
                try {
                    other.files.outgoing(row)
                } catch (e: Exception) {
                    skipped += (e as? Rejected)?.problem ?: Problem(row.path, Reason.FILE_UNREADABLE)
                    continue
                }
            }
            val next = row.copy(path = path, backup = "-")
            try {
                if (row.live) names.ensureFree(path)
                ledger.checkAlone(next)
                if (row.kind != "dir") {
                    files.write(files.name(next), null, data)
                } else if (files.visible) {
                    files.mkdir(path).let { ensure(it == Status.OK, it) }
                }
            } catch (e: Exception) {
                throw Rejected(
                    (e as? Rejected)?.status ?: Status.FAILED,
                    (e as? Rejected)?.problem ?: Problem(row.path, Reason.NOT_COPIED),
                )
            }
            if (row.kind == "dir") folders[row.path] = path
            if (path != row.path && row.live) renamed += Problem(row.path, Reason.RENAMED, path)
            rows += next
            names.add(next)
        }
        ledger.create(rows)
        VaultResult(Status.OK, skipped = skipped, renamed = renamed)
    }

    private fun readEntryData(source: ImportSource, path: String, kind: String, skipped: MutableList<Problem>): String? = when (kind) {
        "dir" -> ""

        "md" -> guardedTransfer(path, Reason.BAD_TEXT) {
            source.load(path, false).also { require(it.encodeToByteArray(throwOnInvalidSequence = true).size <= NOTE_LIMIT) }
        }

        else -> try {
            source.load(path, true)
        } catch (_: Exception) {
            skipped += Problem(path, Reason.BAD_ATTACHMENT)
            null
        }
    }

    /** Unsaved text of a plain file goes with the file and then belongs to the new note. */
    private fun restorePrivateDraft(source: ImportSource, row: Entry, data: String) {
        val checkpoint = source.privateDraft(row.path).text ?: return
        val session = Paths.document(source.identity, row.path)?.let { Recovery.open(it, data, checkpoint) }
        if (session == null || session.damagedDraft || session.conflict) {
            throw Rejected(Status.CONFLICT, Problem(row.path, Reason.DRAFT_DIFFERS))
        }
        if (!session.recovered) return
        val binding = CheckpointBinding.Managed(row.id, row.path, row.revision)
        val draft = Draft(DocumentCheckpoint(binding, data, session.note.input(session.draft)))
        files.write(row.draft, null, draft.data)
    }

    private fun <T> guardedTransfer(path: String, reason: Reason, action: () -> T): T = try {
        action()
    } catch (_: Exception) {
        throw Rejected(Status.FAILED, Problem(path, reason))
    }

    private fun visitImportFolder(source: ImportSource, folder: String, rows: MutableList<Entry>, skipped: MutableList<Problem>) {
        val shown = folder.ifEmpty { "/" }
        guardedTransfer(shown, Reason.TOO_DEEP) { require(folder.count { it == '/' } < 63) }
        val children = guardedTransfer(shown, Reason.FOLDER_UNREADABLE) { source.childrenAt(folder) }
        guardedTransfer(shown, Reason.CASE_COLLISION) {
            require(children.distinctBy { nfc(it.name).lowercase() }.size == children.size)
        }
        for (item in children) {
            val path = Paths.child(folder, item.name)
            if (item.unsupported) {
                skipped += Problem(path, Reason.NOT_A_FILE)
                continue
            }
            guardedTransfer(path, Reason.BAD_NAME) { require(Paths.validName(item.name)) }
            if (files.visible) {
                guardedTransfer(path, Reason.NOT_PORTABLE) {
                    require(!(folder.isEmpty() && item.name.equals(VaultFolder.SERVICE, ignoreCase = true)))
                    require(FolderNames.valid(item.name))
                }
            }
            val kind = if (item.directory) {
                "dir"
            } else if (path.endsWith(".md", true)) {
                "md"
            } else {
                "bin"
            }
            if (kind == "md") guardedTransfer(path, Reason.LONG_NAME) { requireNotNull(Paths.document(files.identity, path)) }
            val data = readEntryData(source, path, kind, skipped) ?: continue
            val row = Entry(uuid(), uuid(), kind, files.digest(data), "-", path)
            if (!item.directory) {
                files.write(files.name(row), null, data)
            } else if (files.visible) {
                files.mkdir(path).let { ensure(it == Status.OK, it) }
            }
            if (kind == "md") restorePrivateDraft(source, row, data)
            rows += row
            if (item.directory) visitImportFolder(source, path, rows, skipped)
        }
    }

    fun initialize(source: ImportSource?): VaultResult = attempt {
        ensure(files.get(VaultFolder.INDEX) == null)
        val rows = mutableListOf<Entry>()
        val skipped = mutableListOf<Problem>()
        if (source != null) visitImportFolder(source, "", rows, skipped)
        ledger.create(rows)
        VaultResult(Status.OK, skipped = skipped)
    }

    /** A damaged source entry is skipped and reported. A failing target stops the export. The trash stays here. */
    fun exportTo(target: ExportTarget): VaultResult = attempt {
        val skipped = mutableListOf<Problem>()
        for (row in ledger.current().entries.filter { it.live }.sortedBy { it.path.count { c -> c == '/' } }) {
            val data = if (row.kind == "dir") {
                null
            } else {
                try {
                    files.outgoing(row)
                } catch (e: Exception) {
                    skipped += (e as? Rejected)?.problem ?: Problem(row.path, Reason.FILE_UNREADABLE)
                    continue
                }
            }
            val status = try {
                target.add(row.path, row.kind == "bin", data)
            } catch (_: Exception) {
                Status.FAILED
            }
            if (status != Status.OK) throw Rejected(status, Problem(row.path, Reason.NOT_EXPORTED))
        }
        VaultResult(Status.OK, skipped = skipped)
    }
}
