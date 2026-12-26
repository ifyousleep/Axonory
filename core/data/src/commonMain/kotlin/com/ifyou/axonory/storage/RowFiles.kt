package com.ifyou.axonory.storage

import com.ifyou.axonory.vault.Problem
import com.ifyou.axonory.vault.Reason
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.vault.Version

/** Files of a vault by the rows of its registry. No filesystem paths supplied by the editor reach private I/O. */
internal class RowFiles(private val files: WorkingFiles) : WorkingFiles by files {
    // Asked for every row, and the platform answers across a bridge.
    override val identity = files.identity
    override val visible = files.visible
    val stamped = files as? StampedFiles
    val batch = files as? BatchFiles
    val uncheckedSlots = files as? UncheckedSlots

    fun ensureOwn(version: Version) = ensure(version.address.vault == identity)

    fun name(row: Entry) = when {
        visible -> if (row.kind == DELETED) "${row.id}.trash" else "/" + row.path
        row.kind == "md" || row.kind == DELETED -> "${row.id}.md"
        else -> "${row.id}.bin"
    }

    fun write(name: String, expected: String?, value: String?) {
        val status = files.put(name, expected, value)
        ensure(status == Status.OK, status)
    }

    fun writeSlot(name: String, value: String) {
        val status = uncheckedSlots?.putSlot(name, value) ?: files.put(name, files.get(name), value)
        ensure(status == Status.OK, status)
    }

    fun remains(row: Entry) = listOf("${row.id}.0", "${row.id}.1", name(row))

    fun problem(row: Entry, missing: Boolean) = Problem(row.path, if (missing) Reason.FILE_MISSING else Reason.FILE_CHANGED)

    fun content(row: Entry): String {
        val text = files.get(name(row))
        if (text == null || files.digest(text) != row.hash) throw Rejected(Status.CONFLICT, problem(row, text == null))
        return text
    }

    /** An attachment has no editor that would accept an edit from outside, and a folder of the user is what it holds. */
    fun outgoing(row: Entry) = if (!visible) {
        content(row)
    } else {
        files.get(name(row)) ?: throw Rejected(Status.CONFLICT, problem(row, true))
    }

    /** The row of a file that was edited outside. */
    fun renewed(row: Entry, data: String) = digest(data).let { if (it == row.hash) row else row.copy(hash = it, revision = uuid()) }
}
