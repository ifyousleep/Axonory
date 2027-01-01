package com.ifyou.axonory.storage

import com.ifyou.axonory.notes.OpenNotice
import com.ifyou.axonory.notes.VaultResult
import com.ifyou.axonory.vault.DocumentId
import com.ifyou.axonory.vault.FolderNames
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Problem
import com.ifyou.axonory.vault.Reason
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.workflow.ThoughtDraft
import kotlin.time.Instant

/** A text of a note in bytes. */
internal const val NOTE_LIMIT = 4 * 1024 * 1024
private const val THOUGHT_DRAFT_HEADER = "SBT1"

private fun encodeThoughtDraft(draft: ThoughtDraft): String =
    "$THOUGHT_DRAFT_HEADER ${draft.noteId ?: "-"} ${draft.text.length}\n${draft.text}"

internal fun decodeThoughtDraft(raw: String): ThoughtDraft? {
    val newline = raw.indexOf('\n')
    if (newline < 0) return null
    val fields = raw.substring(0, newline).split(' ')
    if (fields.size != 3 || fields[0] != THOUGHT_DRAFT_HEADER) return null
    val noteId = fields[1].takeUnless { it == "-" }
    if (noteId != null && !runCatching { validId(noteId) }.getOrDefault(false)) return null
    val length = fields[2].toIntOrNull() ?: return null
    val text = raw.substring(newline + 1)
    if (length != text.length || text.isBlank()) return null
    return ThoughtDraft(text, noteId)
}

/** Texts of notes. A new one is published only over the revision that it was made from. */
internal class Revisions(
    private val files: RowFiles,
    private val ledger: Ledger,
    private val readings: Readings,
    /** Asked once for every save of the user. */
    val now: () -> Instant,
) {
    fun read(path: String) = open(path, false)

    private fun resolveNotice(disk: String?, conflict: Boolean, recovered: Boolean): OpenNotice? = when {
        disk == null -> OpenNotice.FILE_MISSING
        conflict -> OpenNotice.FILE_CHANGED
        recovered -> OpenNotice.DRAFT_RESTORED
        else -> null
    }

    fun open(path: String, source: Boolean): VaultResult = attempt {
        val index = ledger.current()
        var row = index.entries.single { it.path == path && it.kind == "md" }
        // A damaged draft, or one of another note, stays where it is and keeps its note closed.
        val draft = files.get(row.draft)?.let(Draft::read)?.also { require(it.record.binds(row)) }
        val disk = files.get(files.name(row))
        // In a folder of the user an edit from outside is normal. Without a draft there is nothing to choose from.
        val externalWithoutDraft = files.visible && disk != null && draft == null
        if (externalWithoutDraft && files.digest(disk) != row.hash) {
            // A folder that cannot be written stays readable, the difference is then shown as a conflict.
            val next = files.renewed(row, disk)
            if (runCatching { ledger.commit(index.replace(next)) }.isSuccess) row = next
        }
        val changed = disk == null || files.digest(disk) != row.hash
        VaultResult(Status.OK, session(row, disk, draft, changed, source))
    }

    private fun session(row: Entry, disk: String?, draft: Draft?, changed: Boolean, source: Boolean): WorkingDocument {
        val version = row.version(files.identity)
        val record = draft?.record
        val done = !changed && record?.committed(row) == true && record.prepared?.markdown == disk
        if (draft != null && done) return settled(row, draft)
        // The same text under another revision proves nothing, somebody may have changed it and changed it back.
        val conflict = changed || (record != null && !(record.revision == row.revision && record.base == disk))
        val notice = resolveNotice(disk, conflict, record != null)
        if (record == null) return WorkingDocument(this, version, Note(disk.orEmpty(), source), notice, conflict, disk == null)
        if (conflict || record.editor.buffer != record.note.body) {
            return WorkingDocument(this, version, draft, notice, conflict, disk == null)
        }
        release(version, draft)
        return WorkingDocument(this, version, Note(disk.orEmpty(), source))
    }

    /** The text of the draft is in the file, so only the draft is left to remove. */
    private fun settled(row: Entry, draft: Draft): WorkingDocument {
        val version = row.version(files.identity)
        release(version, draft)
        return WorkingDocument(this, version, draft.record.saved())
    }

    private fun release(version: Version, draft: Draft) {
        if (!checkpoint(version, draft, null)) throw Rejected(Status.FAILED)
    }

    fun create(id: String, path: String, text: String): VaultResult = attempt {
        require(validId(id) && text.encodeToByteArray(throwOnInvalidSequence = true).size <= NOTE_LIMIT)
        val index = ledger.current()
        requireNotNull(Paths.document(files.identity, path))
        ensure(index.entries.none { it.id == id })
        val row = Entry(id, uuid(), "md", files.digest(text), "-", path)
        val next = index.replace(row)
        Names(files, index.entries).ensureFree(path)
        ledger.validate(next.entries)
        ensure(
            (listOf(row.draft, "$id.0", "$id.1") + if (files.visible) emptyList() else listOf("$id.md", "$id.bin"))
                .all { files.get(it) == null },
        )
        ledger.commit(Index(index.entries, row))
        val status = files.put(files.name(row), null, text)
        if (files.visible && status == Status.CONFLICT) {
            // Somebody has just taken the name. Without the intent that file does not become this note.
            ledger.commit(index)
            throw Rejected(status, Problem(path, Reason.FILE_EXISTS))
        }
        ensure(status == Status.OK, status)
        ledger.commit(next)
        confirmed(row, text)
    }

    /** The note that can get the path now. */
    private fun movable(index: Index, version: Version, path: String): Entry {
        files.ensureOwn(version)
        val row = index.find(version)
        requireNotNull(Paths.document(files.identity, path))
        ensure(files.get(row.draft) == null && path != row.path)
        Names(files, index.entries - row).ensureFree(path)
        return row
    }

    fun vacant(version: Version, path: String): VaultResult = attempt {
        movable(ledger.current(), version, path)
        VaultResult(Status.OK)
    }

    fun rename(version: Version, path: String): VaultResult = attempt {
        val index = ledger.current()
        val row = movable(index, version, path)
        val text = files.content(row)
        val next = row.copy(path = path, revision = uuid())
        ledger.validate(index.replace(next).entries)
        ledger.shift(index, row, next, text)
        read(path)
    }

    fun previous(version: Version): FileValue = try {
        files.ensureOwn(version)
        val row = ledger.current().find(version)
        FileValue(if (row.backup == "-") null else files.get("${row.id}.${row.backup}"))
    } catch (_: Exception) {
        FileValue(null)
    }

    /** Current bytes behind a registered revision. Null when the registry cannot vouch for it. */
    fun disk(version: Version): FileValue? = runCatching {
        files.ensureOwn(version)
        files.fetch(files.name(ledger.current().find(version)))
    }.getOrNull()

    fun checkpoint(version: Version, expected: Draft?, value: Draft?): Boolean = runCatching {
        files.ensureOwn(version)
        if (expected === value) {
            // Leaving an already checkpointed editor requires no write, even after recovery advanced its revision.
            ensure(files.get("${version.noteId}.draft") == expected?.data)
        } else {
            val row = ledger.current().find(version)
            files.write(row.draft, expected?.data, value?.data)
        }
    }.isSuccess

    /** The draft goes once same has found the file as it was. False when the draft stays. */
    fun giveUp(version: Version, draft: Draft, same: () -> Boolean): Boolean = runCatching {
        files.ensureOwn(version)
        val row = ledger.current().find(version)
        ensure(files.get(row.draft) == draft.data)
        files.giveUp(row.draft, draft.data, same)
    }.getOrDefault(false)

    private fun hasNote(id: String): Boolean = runCatching { ledger.current().entries.any { it.id == id } }.getOrDefault(false)

    fun thoughtDraft(): ThoughtDraft? {
        val raw = runCatching { files.get(VaultFolder.THOUGHT_DRAFT) }.getOrNull() ?: return null
        val draft = decodeThoughtDraft(raw) ?: return null
        val noteId = draft.noteId
        if (noteId != null && hasNote(noteId)) {
            val _ = runCatching { files.write(VaultFolder.THOUGHT_DRAFT, raw, null) }
            return null
        }
        return draft
    }

    fun keepThoughtDraft(draft: ThoughtDraft?): Boolean = runCatching {
        val clean = draft?.takeIf { it.text.isNotBlank() }
        if (clean != null) {
            val noteId = clean.noteId
            require(noteId == null || validId(noteId))
            require(clean.text.encodeToByteArray(throwOnInvalidSequence = true).size <= NOTE_LIMIT)
        }
        val payload = clean?.let(::encodeThoughtDraft)
        val current = files.get(VaultFolder.THOUGHT_DRAFT)
        if (current == payload) return@runCatching true
        files.write(VaultFolder.THOUGHT_DRAFT, current, payload)
        true
    }.getOrDefault(false)

    /** Publishes the prepared save of the draft. Repeated after an interruption, it goes on from where the vault is. */
    fun update(version: Version, draft: Draft): VaultResult = attempt {
        files.ensureOwn(version)
        val index = ledger.current()
        val save = checkNotNull(draft.record.prepared)
        val done = finished(index, version, draft)
        if (done != null) return@attempt confirmed(done, draft)
        val row = index.find(version)
        ensure(files.get(row.draft) == draft.data)
        val before = files.content(row)
        // The same text under another revision proves nothing here either, so the user decides.
        ensure(draft.record.base == before && draft.record.waits(row, row.hash))
        confirmed(publish(index, row, before, save.markdown, save.operation), draft)
    }

    /** The row after recovery has completed this very save. */
    private fun finished(index: Index, version: Version, draft: Draft): Entry? =
        index.entries.singleOrNull { it.id == version.noteId && it.kind == "md" && it.path == version.address.path }?.takeIf {
            draft.record.committed(it) && files.get(it.draft) == draft.data && files.content(it) == draft.record.prepared?.markdown
        }

    fun published(version: Version, draft: Draft): VaultResult = attempt {
        files.ensureOwn(version)
        confirmed(finished(ledger.current(), version, draft) ?: throw Rejected(Status.CONFLICT), draft)
    }

    /** Resolve a conflict in favour of the disk. The entry of a deleted file is dropped, its backup slots stay.
     * When only the draft could not be removed, a repeated choice finds the rest done and goes on with the draft. */
    fun adopt(version: Version, draft: Draft?): VaultResult = attempt {
        files.ensureOwn(version)
        val index = ledger.current()
        val file = "${version.noteId}.draft"
        ensure(files.get(file) == draft?.data)
        val row = index.entries.singleOrNull { it.id == version.noteId }
        val disk = row?.let { files.get(files.name(it)) }
        val done = draft != null && (
            row == null || (
                row.kind == "md" && row.path == version.address.path &&
                    row.revision != version.revision && disk != null && files.digest(disk) == row.hash
                )
            )
        if (!done) {
            index.find(version).let {
                ledger.commit(
                    if (disk == null) {
                        Index(index.entries - it)
                    } else {
                        index.replace(it.copy(revision = uuid(), hash = files.digest(disk)))
                    },
                )
            }
        }
        if (draft != null) files.write(file, draft.data, null)
        if (disk == null) VaultResult(Status.OK) else read(version.address.path)
    }

    fun createCopy(id: DocumentId, text: String): VaultResult {
        val tag = uuid().take(8)
        val path = listOf("${id.name.dropLast(3)} (conflict $tag).md", "conflict-$tag.md")
            .map { Paths.child(id.folder, it) }
            .first { Paths.document(files.identity, it) != null && (!files.visible || FolderNames.valid(it.substringAfterLast('/'))) }
        return create(uuid(), path, text)
    }

    /** The registered text has moved on under an open session that has no draft yet. */
    fun superseded(version: Version): Version? = runCatching {
        ensure(files.visible && version.address.vault == files.identity)
        val row = ledger.current().entries.single { it.id == version.noteId && it.kind == "md" }
        ensure(row.path == version.address.path && row.revision != version.revision && files.get(row.draft) == null)
        row.version(files.identity)
    }.getOrNull()

    fun holds(version: Version): Boolean = runCatching {
        files.ensureOwn(version)
        files.content(ledger.current().find(version))
    }.isSuccess

    fun replace(version: Version, transform: (String) -> String?): VaultResult = attempt {
        files.ensureOwn(version)
        val index = ledger.current()
        val row = index.find(version)
        ensure(files.get(row.draft) == null)
        val before = files.content(row)
        val after = transform(before) ?: return@attempt VaultResult(Status.FAILED)
        // Nothing to write, so the previous version stays what it is.
        confirmed(if (after == before) row else publish(index, row, before, after), after)
    }

    /** Publishes the text that the last change has replaced, if fits accepts it. The revision vouches that nothing came later. */
    fun takeBack(version: Version, path: String, fits: (now: String, previous: String) -> Boolean): VaultResult = attempt {
        files.ensureOwn(version)
        val index = ledger.current()
        val row = index.find(version)
        if (files.get(row.draft) != null) throw Rejected(Status.CONFLICT, Problem(row.path, Reason.HAS_DRAFT))
        if (path != row.path) Names(files, index.entries - row).ensureFree(path)
        val now = files.content(row)
        val previous = if (row.backup == "-") null else files.get("${row.id}.${row.backup}")
        if (previous == null || !fits(now, previous)) return@attempt VaultResult(Status.FAILED)
        confirmed(publish(index, row, now, previous), previous)
    }

    private fun publish(index: Index, row: Entry, before: String, text: String, revision: String = uuid()): Entry {
        require(text.encodeToByteArray(throwOnInvalidSequence = true).size <= NOTE_LIMIT)
        val slot = if (row.backup == "0") "1" else "0"
        val backup = "${row.id}.$slot"
        files.writeSlot(backup, before)
        val next = row.copy(revision = revision, hash = files.digest(text), backup = slot)
        ledger.commit(Index(index.entries, next).also { it.validated = index.validated })
        files.write(files.name(row), before, text)
        val committed = index.replace(next).also { it.validated = index.validated }
        ledger.commit(committed)
        return next
    }

    private fun confirmed(row: Entry, text: String): VaultResult {
        readings.remember(row, text)
        return VaultResult(Status.OK, WorkingDocument(this, row.version(files.identity), Note(text)))
    }

    private fun confirmed(row: Entry, draft: Draft): VaultResult {
        readings.remember(row, checkNotNull(draft.record.prepared).markdown)
        return VaultResult(Status.OK, settled(row, draft))
    }
}
