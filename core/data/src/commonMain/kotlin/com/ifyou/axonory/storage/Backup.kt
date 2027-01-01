package com.ifyou.axonory.storage

import com.ifyou.axonory.notes.BackupOmission
import com.ifyou.axonory.notes.Contents
import com.ifyou.axonory.vault.FolderNames
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Status
import kotlin.io.encoding.Base64

/** Why a backup cannot be used or was not restored. The words for the user belong to the outer layer. */
enum class BackupIssue {
    CANCELLED,
    NO_SPACE,
    NOT_A_BACKUP,

    /** Made by a later version of the app. Nothing in it has been looked at. */
    UNKNOWN_VERSION,

    /** The storage did not give the bytes. Another attempt may succeed. */
    UNREADABLE,

    /** Cut, changed, or put together by another program. */
    DAMAGED,
    CHECKSUM,
    LIMIT,

    /** Leads out of the vault, or is no name for a file. */
    BAD_NAME,

    /** Two names that some system takes for one. */
    COLLISION,
    LINK,

    /** The registry or the list names a file that is not there. */
    MISSING,

    /** A file that neither the registry nor the list explains. */
    UNEXPECTED,

    /** Everything is whole, but the parts do not belong together. */
    INCONSISTENT,

    /** A private vault goes to private files, a folder to a folder. */
    WRONG_KIND,

    /** The identity of the target is not what was asked for. */
    WRONG_IDENTITY,

    /** The target holds anything at all, or cannot show that it does not. */
    NOT_EMPTY,

    /** The target has refused a write or was full, and has to be thrown away. See Backup.restore. */
    NOT_WRITTEN,
}

/** The path is a name inside the backup or the vault, when there is one to blame. */
class BackupProblem(val issue: BackupIssue, val path: String? = null) {
    /** For logs and tests only. */
    override fun toString() = "$issue · $path"
}

/** Whose identity the restored vault gets. The notes keep their identifiers and revisions in both cases. */
enum class RestoreAs {
    /** The same vault again. Two of them must never be connected at the same time: they would share drafts and revisions. */
    ORIGINAL,

    /** A vault of its own, which begins with everything the other one had. */
    FORK,
}

class BackupCheck(val backup: Backup?, val problem: BackupProblem?)

/** A backup that has been read to the end and accounts for every registered file. The format is described in docs/adr/0006-vault-backup.md. */
class Backup private constructor(private val archive: BackupArchive) {
    /** A file of the vault. The names come from the registry, never from the archive. */
    private class Piece(val source: String, val row: Entry?, val target: (RowFiles) -> String)

    private val manifestDigest: String
    private val manifest: BackupManifest
    private val rows: List<Entry>
    private val pieces: List<Piece>

    val identity: String

    /** The notes lie in a folder of the user. */
    val visible: Boolean

    /** False: drafts were left out on purpose, so their number says nothing about the vault. */
    val draftsIncluded: Boolean get() = manifest.drafts
    val omissions: List<BackupOmission>
    val missing get() = manifest.missing.toList()
    private var accepted = false

    /** Consent belongs to this checked archive only. */
    fun confirmIncomplete() {
        accepted = true
    }

    val contents: Contents

    /** What the files of the vault take. The registry comes on top. */
    val bytes: Long

    init {
        val raw = archive.bytes(BackupNames.MANIFEST)
        manifestDigest = sha256(raw)
        val list = decode(BackupNames.MANIFEST, raw)
        manifest = BackupManifest.decode(list) ?: throw Unfit(BackupIssue.DAMAGED, BackupNames.MANIFEST)
        checkList()
        val index = registry()
        val title = index.title.split('\t')
        visible = title.getOrNull(1) == VISIBLE
        identity = title.getOrNull(2).orEmpty()
        val known =
            runCatching { validId(identity) }.getOrDefault(false) &&
                index.title == registryTitle(if (visible) VISIBLE else PRIVATE, identity)
        fit(known, BackupIssue.INCONSISTENT, BackupNames.REGISTRY)
        rows = index.rows.values.toList()
        checkRows()
        pieces = expected()
        omissions = BackupNames.describe(rows, manifest.missing)
        for (piece in pieces) value(piece)
        bytes = pieces.sumOf { archive.size(it.source).toLong() }
        contents = Contents(
            notes = rows.count { it.kind == "md" },
            drafts = pieces.count { it.source.startsWith("drafts/") && it.row != null },
            trashed = rows.count { it.kind == DELETED },
            attachments = rows.count { it.kind == "bin" },
        )
    }

    private fun checkList() {
        val there = archive.names - BackupNames.MANIFEST
        manifest.files.keys.find { it !in there }?.let { throw Unfit(BackupIssue.MISSING, it) }
        there.find { it !in manifest.files }?.let { throw Unfit(BackupIssue.UNEXPECTED, it) }
        for ((name, file) in manifest.files) fit(archive.size(name) == file.size, BackupIssue.DAMAGED, name)
        fit(BackupNames.REGISTRY in there, BackupIssue.MISSING, BackupNames.REGISTRY)
    }

    private fun registry(): SealedIndex {
        val text = decode(BackupNames.REGISTRY, bytes(BackupNames.REGISTRY))
        val format = text.substringAfter('\n').substringBefore('\t')
        fit(format == FORMAT, BackupIssue.UNKNOWN_VERSION, BackupNames.REGISTRY)
        return runCatching { decodeIndex(text) { sha256(it.encodeToByteArray()) } }.getOrNull()
            ?: throw Unfit(BackupIssue.INCONSISTENT, BackupNames.REGISTRY)
    }

    /** The rules of the registry and those for new names: the target is new, so nothing old has to stay readable. */
    private fun checkRows() {
        val names = HashSet<String>()
        for (row in rows) {
            if (row.kind == GONE) continue
            val valid = row.path.isNotEmpty() && Paths.validFolder(row.path) &&
                (!visible || row.path.split('/').all(FolderNames::valid))
            fit(valid, BackupIssue.BAD_NAME, row.path)
            if (row.live) fit(names.add(row.name), BackupIssue.COLLISION, row.path)
        }
        try {
            RowRules(identity).validate(rows)
        } catch (e: Exception) {
            throw Unfit(BackupIssue.INCONSISTENT, (e as? Rejected)?.problem?.path ?: BackupNames.REGISTRY)
        }
    }

    /** What the registry asks for has to be there, and nothing besides it but drafts of its notes. */
    private fun expected(): List<Piece> {
        val found = mutableListOf<Piece>()
        for (row in rows) {
            if (row.kind == GONE || row.kind == "dir") continue
            found += Piece(BackupNames.content(row), row) { it.name(row) }
            if (row.backup != "-") found += Piece(BackupNames.previous(row), row) { "${row.id}.${row.backup}" }
        }
        val absent = found.filter { it.source !in manifest.files }.mapTo(mutableSetOf()) { it.source }
        absent.find { it !in manifest.missing }?.let { throw Unfit(BackupIssue.MISSING, it) }
        manifest.missing.find { it !in absent }?.let { throw Unfit(BackupIssue.UNEXPECTED, it) }
        found.removeAll { it.source in absent }
        if (manifest.drafts) {
            for (row in rows) {
                val draft = BackupNames.draft(row)
                if (row.kind == "md" && draft in manifest.files) found += Piece(draft, row) { row.draft }
            }
            if (BackupNames.THOUGHT in manifest.files) found += Piece(BackupNames.THOUGHT, null) { VaultFolder.THOUGHT_DRAFT }
        }
        val known = found.mapTo(HashSet()) { it.source } + BackupNames.REGISTRY
        manifest.files.keys.find { it !in known }?.let { throw Unfit(BackupIssue.UNEXPECTED, it) }
        return found
    }

    /** Whole files only, one at a time: the storage ports take a file in one piece, and none may be larger than their limit. */
    private fun bytes(name: String) = archive.bytes(name).also {
        fit(sha256(it) == manifest.files.getValue(name).digest, BackupIssue.CHECKSUM, name)
    }

    private fun decode(name: String, bytes: ByteArray) =
        runCatching { bytes.decodeToString(throwOnInvalidSequence = true) }.getOrNull() ?: throw Unfit(BackupIssue.INCONSISTENT, name)

    /** The file as a storage port takes it, checked against the list and its row. */
    private fun value(piece: Piece): String {
        val bytes = bytes(piece.source)
        val row = piece.row
        if (row != null && row.kind == "bin" && piece.source == BackupNames.content(row)) {
            return Base64.encode(bytes).also {
                // As in Transfer: an attachment that was edited in a folder keeps the hash it came with.
                val same = if (visible) BackupManifest.digest.matches(row.hash) else sha256(it.encodeToByteArray()) == row.hash
                fit(same, BackupIssue.INCONSISTENT, piece.source)
            }
        }
        val text = decode(piece.source, bytes)
        val fits = when {
            row == null -> decodeThoughtDraft(text) != null

            piece.source == BackupNames.draft(row) -> belongs(text, row)

            // A file that was edited outside waits for the user as long as its note has a draft.
            piece.source == BackupNames.content(row) -> manifest.files.getValue(piece.source).digest == row.hash ||
                (visible && row.live && BackupNames.draft(row) in manifest.files)

            else -> true
        }
        fit(fits, BackupIssue.INCONSISTENT, piece.source)
        return text
    }

    /** A draft holds the text it was made from, and that has to be the registered one. A name alone would let the draft of
     * another note or of another time in, and the user would meet it as a conflict. The other sound case is a save that stopped
     * before its draft was removed: then the draft makes the registered text. */
    private fun belongs(draft: String, row: Entry): Boolean {
        val record = CheckpointCodec.decode(draft) ?: return false
        fun hash(text: String) = sha256(text.encodeToByteArray())
        return record.waits(row, hash(record.base)) || (record.committed(row) && record.prepared?.let { hash(it.markdown) } == row.hash)
    }

    /** Fills new files that no vault has been opened on. Null when the vault is complete.
     *
     * The target has to show that nothing at all is in it, see StagingFiles. It belongs to this restoration until the end.
     * The registry is written last and makes the files a vault, so a step that stops anywhere leaves either none or, when only
     * the last confirmation was lost, the whole one. The caller removes the target with its drafts in both cases and starts
     * again with a new one. Everything is written as a new file, so whatever is there already stops the restoration and stays. */
    fun restore(target: WorkingFiles, how: RestoreAs): BackupProblem? = restoreChecked(target, how, Long.MAX_VALUE) { true }

    fun targetIdentity(how: RestoreAs): String = if (how == RestoreAs.ORIGINAL) identity else uuid()

    /** Fail closed before allocating a target. Check again under its physical and UUID reservations. */
    fun preflight(id: String, connected: Boolean, occupied: Boolean, available: Long): BackupProblem? = when {
        connected -> BackupProblem(BackupIssue.WRONG_IDENTITY, id)
        occupied -> BackupProblem(BackupIssue.NOT_EMPTY, id)
        available < requiredBytes -> BackupProblem(BackupIssue.NO_SPACE)
        else -> null
    }

    val requiredBytes get() = bytes + archive.size(BackupNames.REGISTRY) + 1024L + (pieces.size + rows.size + 2) * 4096L

    fun restoreChecked(target: WorkingFiles, how: RestoreAs, available: Long, proceed: () -> Boolean): BackupProblem? =
        refusal(BackupIssue.NOT_WRITTEN) {
            fit(accepted || manifest.missing.isEmpty(), BackupIssue.MISSING, manifest.missing.firstOrNull())
            fit(available >= requiredBytes, BackupIssue.NO_SPACE)
            fit(proceed(), BackupIssue.CANCELLED)
            fit(target.visible == visible, BackupIssue.WRONG_KIND)
            val other = runCatching { !validId(target.identity) }.getOrDefault(true)
            fit(!other && (target.identity == identity) == (how == RestoreAs.ORIGINAL), BackupIssue.WRONG_IDENTITY)
            val empty = runCatching { (target as? StagingFiles)?.leftovers()?.isEmpty() }.getOrNull() == true
            fit(empty, BackupIssue.NOT_EMPTY)
            // Bind the confirmed omissions to the same manifest and registry before the first write.
            fit(sha256(archive.bytes(BackupNames.MANIFEST)) == manifestDigest, BackupIssue.CHECKSUM, BackupNames.MANIFEST)
            bytes(BackupNames.REGISTRY)
            val files = RowFiles(target)
            if (visible) {
                for (row in rows.filter { it.kind == "dir" }.sortedBy { it.path.count { sign -> sign == '/' } }) {
                    fit(proceed(), BackupIssue.CANCELLED)
                    write(row.path) { files.mkdir(row.path) }
                }
            }
            for (piece in pieces) {
                fit(proceed(), BackupIssue.CANCELLED)
                // Read again, because the file may have changed since it was checked.
                val value = value(piece)
                val name = piece.target(files)
                write(name) { files.put(name, null, value) }
            }
            fit(proceed(), BackupIssue.CANCELLED)
            write(VaultFolder.INDEX) {
                Ledger(files).create(rows)
                Status.OK
            }
        }

    private fun write(path: String, step: () -> Status) =
        fit(runCatching(step).getOrDefault(Status.FAILED) == Status.OK, BackupIssue.NOT_WRITTEN, path)

    companion object {
        /** Reads the whole backup and writes nothing. */
        fun check(source: BackupSource): BackupCheck {
            var backup: Backup? = null
            val problem = refusal(BackupIssue.DAMAGED) { backup = Backup(BackupArchive(source)) }
            return BackupCheck(backup, problem)
        }

        /** Nothing is thrown at the caller, as in WorkingVault. */
        private inline fun refusal(other: BackupIssue, action: () -> Unit): BackupProblem? = try {
            action()
            null
        } catch (e: Unfit) {
            BackupProblem(e.issue, e.path)
        } catch (_: Exception) {
            BackupProblem(other)
        }
    }
}
