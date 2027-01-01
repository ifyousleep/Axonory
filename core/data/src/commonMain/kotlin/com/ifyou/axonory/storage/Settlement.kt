package com.ifyou.axonory.storage

import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.vault.nfc

/** Meets the intent that an interrupted step has left in the registry. */
internal class Settlement(private val files: RowFiles, private val validate: (List<Entry>) -> Unit) {
    /** What an interrupted step has come to. The caller writes it down. */
    fun settle(index: Index, next: Entry): Index {
        // Create and update span two publications. Never replay a write over unknown bytes.
        require(next.kind != "bin")
        validate(index.replace(next).entries)
        if (next.kind == "dir") return if (made(index, next)) index.replace(next) else Index(index.entries)
        if (next.kind == GONE) return settlePurge(index, next)
        if (next.backup == "-") return settleNew(index, next)
        val old = index.entries.single { it.id == next.id }
        if (files.visible && (next.path != old.path || next.kind != old.kind)) return settleMove(index, next)
        require(next.path == old.path && next.kind == old.kind && (next.backup == "0" || next.backup == "1"))
        val hash = files.get(files.name(old))?.let(files::digest)
        return when {
            // The text is there. Without its previous version it is still the text, and one note must not block the others.
            hash == next.hash -> index.replace(if (holds(old, next.backup)) next else next.copy(backup = "-"))

            // Publication in a visible folder is atomic. Other bytes came later from outside and are met as such.
            hash == old.hash || files.visible -> index

            else -> throw Rejected(Status.CONFLICT)
        }
    }

    private fun settleNew(index: Index, next: Entry): Index {
        if (files.visible && index.entries.any { it.id == next.id }) return settleMove(index, next)
        ensure(index.entries.none { it.id == next.id })
        val data = files.get(files.name(next))
        ensure(files.visible || data == null || files.digest(data) == next.hash)
        // The path was free before the intent, so in a visible folder other bytes are a later edit of this note.
        return if (data == null) index else index.replace(files.renewed(next, data))
    }

    /** Whether an interrupted step has given the folder its name. Its stage was there before the intent, so while that is still there,
     * a directory at the path belongs to somebody else. The parents are looked for from the top: one that is gone is an answer,
     * one that cannot be looked at is not, and then the intent waits like that of a note. */
    private fun made(index: Index, next: Entry): Boolean {
        ensure(files.visible && index.entries.none { it.id == next.id })
        val survey = files.survey ?: return false
        val stage = VaultFolder.stage(next).substringAfterLast('/')
        var folder = ""
        for (name in next.path.split('/')) {
            val all = survey.children(folder)
            if (all.any { it.name == stage }) return false
            val found = all.filter { nameKey(it.name) == nameKey(name) }
            if (found.singleOrNull()?.takeIf { it.directory && !it.unsupported && nfc(it.name) == nfc(name) } == null) return false
            folder = Paths.child(folder, name)
        }
        return true
    }

    private fun holds(row: Entry, slot: String) =
        runCatching { files.get("${row.id}.$slot")?.let(files::digest) == row.hash }.getOrDefault(false)

    /** A visible file moves as a verified copy followed by removal of the old one, so its text always exists.
     * The way to the trash and back is the same move. */
    private fun settleMove(index: Index, next: Entry): Index {
        val old = index.entries.single { it.id == next.id }
        require(next.hash == old.hash && next.backup == old.backup)
        fun remove(row: Entry, text: String) = runCatching { files.put(files.name(row), text, null) }.getOrNull() == Status.OK
        val before = files.get(files.name(old))
        val after = files.get(files.name(next))
        val same = after != null && files.digest(after) == next.hash
        return when {
            after == null -> index

            before == null -> index.replace(files.renewed(next, after))

            // Whoever changed either copy keeps it. An untouched copy at the new path is only a leftover.
            files.digest(before) == old.hash && same && remove(old, before) -> index.replace(next)

            else -> index.also { if (same) remove(next, after) }
        }
    }

    /** Removes what is left of a deleted note. The text goes last: until then the note can still be restored. */
    fun settlePurge(index: Index, next: Entry): Index {
        val old = index.entries.single { it.id == next.id && it.kind == DELETED }
        val done = runCatching {
            for (file in files.remains(old)) files.get(file)?.let { files.write(file, it, null) }
        }.isSuccess
        return if (done) index.replace(next) else index
    }
}
