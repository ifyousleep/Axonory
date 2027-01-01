package com.ifyou.axonory.storage

import com.ifyou.axonory.vault.Problem
import com.ifyou.axonory.vault.Reason
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.vault.Version

private const val DRAFT = ".draft"

/** The copy of a draft that is being discarded. It ends like any draft, so it stays on the device, too. */
private const val SPARE = ".spare$DRAFT"

/** Files of a vault by the rows of its registry. No filesystem paths supplied by the editor reach private I/O. */
internal class RowFiles(private val files: WorkingFiles) : WorkingFiles by files {
    internal var retired = false
    fun strict(name: String): String? = if (files is BackupReads && (name.startsWith("/") || !name.endsWith(DRAFT))) {
        files.strict(name).text
    } else {
        get(name)
    }
    override fun mkdir(path: String) = if (retired) Status.ACCESS else files.mkdir(path)

    // Asked for every row, and the platform answers across a bridge.
    override val identity = files.identity
    override val visible = files.visible
    val stamped get() = if (retired) null else files as? StampedFiles
    val search get() = if (retired) null else files as? SearchFiles
    val batch = files as? BatchFiles
    val survey = files as? FolderSurvey
    val staged get() = if (retired) null else files as? StagedFolders
    private val uncheckedSlots = files as? UncheckedSlots
    private val listed = files as? ListedFiles

    /** All notes with a draft, those with an unfinished discard included. Null when the storage cannot list them. */
    fun drafts(): Set<String>? = stamped?.drafts()?.mapTo(HashSet()) { if (it.endsWith(SPARE)) it.removeSuffix(SPARE) + DRAFT else it }

    /** Null for everything that is not the draft of a note. */
    private fun spare(name: String): String? {
        val other = !name.endsWith(DRAFT) || name.endsWith(SPARE) || name.startsWith('/') || name == VaultFolder.THOUGHT_DRAFT
        return if (other) null else name.removeSuffix(DRAFT) + SPARE
    }

    /** While a discard is not finished, the spare copy is the draft. */
    override fun fetch(name: String): FileValue {
        ensure(!retired, Status.ACCESS)
        val own = files.fetch(name)
        return if (own.text != null) own else spare(name)?.let(files::fetch) ?: own
    }

    override fun put(name: String, expected: String?, value: String?): Status {
        if (retired) return Status.ACCESS
        val spare = spare(name)
        val left = spare?.let(files::get) ?: return files.put(name, expected, value)
        val own = files.get(name)
        if ((own ?: left) != expected) return Status.CONFLICT
        if (value != null) {
            val status = files.put(name, own, value)
            if (status == Status.OK) {
                val _ = runCatching { files.put(spare, left, null) }
            }
            return status
        }
        // The spare copy goes first. Alone it would bring back a text that was settled long ago.
        val status = files.put(spare, left, null)
        return if (own == null || status != Status.OK) status else files.put(name, own, null)
    }

    /** Removes a draft only if the file is still the same without it. Until that is known a spare copy stays on the disk,
     * so neither a refused write nor the end of the process loses the text. False: the draft is there as before. */
    fun giveUp(name: String, draft: String, same: () -> Boolean): Boolean {
        if (retired) return false
        val spare = requireNotNull(spare(name))
        val gone = runCatching {
            if (files.get(name) != null) {
                val left = files.get(spare)
                if (left != draft) write(spare, left, draft)
                files.put(name, draft, null).let { ensure(it == Status.OK, it) }
            }
            same() && files.put(spare, draft, null) == Status.OK
        }.getOrDefault(false)
        if (!gone) {
            val _ = runCatching {
                if (files.get(name) == null) write(name, files.get(spare), draft) else files.get(spare)?.let { files.put(spare, it, null) }
            }
        }
        return gone
    }

    fun ensureOwn(version: Version) = ensure(version.address.vault == identity)

    fun name(row: Entry) = when {
        visible -> if (row.kind == DELETED) "${row.id}.trash" else "/" + row.path
        row.kind == "md" || row.kind == DELETED -> "${row.id}.md"
        else -> "${row.id}.bin"
    }

    fun write(name: String, expected: String?, value: String?) {
        val status = put(name, expected, value)
        ensure(status == Status.OK, status)
    }

    fun writeSlot(name: String, value: String) {
        ensure(!retired, Status.ACCESS)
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

    /** Those of the rows that certainly have no file. Only a storage that cannot tell has to read one. */
    fun missing(rows: List<Entry>): Set<Entry> {
        val names = rows.map(::name)
        val gone = listed?.missing(names) ?: stamped?.stamps(names).orEmpty().let { there ->
            names.filterTo(HashSet()) { name -> name !in there && runCatching { files.get(name) == null }.getOrDefault(false) }
        }
        return rows.filterTo(HashSet()) { name(it) in gone }
    }

    /** The row of a file that was edited outside. */
    fun renewed(row: Entry, data: String) = digest(data).let { if (it == row.hash) row else row.copy(hash = it, revision = uuid()) }
}
