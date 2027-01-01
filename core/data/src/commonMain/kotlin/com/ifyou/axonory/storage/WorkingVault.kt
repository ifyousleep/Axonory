package com.ifyou.axonory.storage

import com.ifyou.axonory.notes.Contents
import com.ifyou.axonory.notes.Discoverable
import com.ifyou.axonory.notes.FolderBatch
import com.ifyou.axonory.notes.Notes
import com.ifyou.axonory.notes.VaultResult
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.workflow.NoteStore
import kotlin.time.Clock
import kotlin.time.Instant

/** One writer per managed vault. The work is done by the parts below, which share one registry and one memory of notes. */
class WorkingVault internal constructor(files: WorkingFiles, now: () -> Instant) :
    Notes,
    Discoverable,
    FolderBatch {
    constructor(files: WorkingFiles) : this(files, Clock.System::now)

    private val own = RowFiles(files)
    internal fun retire() {
        own.retired = true
    }
    private val ledger = Ledger(own)
    internal fun snapshot(drafts: Boolean, spool: BackupBuffer) = VaultSnapshot(own, ledger, drafts, spool)
    private val readings = Readings(own)
    internal val revisions = Revisions(own, ledger, readings, now)
    private val trash = Trash(own, ledger, readings, revisions)
    private val catalog = Catalog(own, ledger, readings)
    private val folders = Folders(own, ledger)
    private val transfer = Transfer(own, ledger)
    private val discovery = (files as? FolderSurvey)?.takeIf { files.visible }?.let { Discovery(own, ledger, it) }

    override fun discover(proceed: () -> Boolean) = runCatching { discovery?.discover(proceed) }.getOrNull()

    override val identity = own.identity

    /** The same notes for the scenarios, which know nothing of files. */
    val store: NoteStore = MarkdownStore(identity, revisions, Scanner(own, ledger, readings), trash, catalog)

    init {
        require(validId(identity))
    }

    /** Fill a new vault with committed notes of another one. Notes keep their UUIDs, the other vault stays as it is. */
    fun initializeFrom(other: WorkingVault): VaultResult = transfer.initializeFrom(other.transfer)
    fun initialize(source: ImportSource?): VaultResult = transfer.initialize(source)

    /** A damaged source entry is skipped and reported. A failing target stops the export. The trash stays here. */
    fun exportTo(target: ExportTarget): VaultResult = transfer.exportTo(target)

    override fun list(folder: String): VaultResult = catalog.list(folder)
    override fun listAll(folders: List<String>): Map<String, VaultResult> = catalog.listAll(folders)
    override fun folders(): List<String>? = catalog.folders()
    override fun createFolder(path: String, parents: Boolean): VaultResult = folders.create(path, parents)

    /** Null when the registry cannot be read. */
    fun contents(): Contents? = catalog.contents()

    override fun read(path: String): VaultResult = revisions.read(path)
    override fun readSource(path: String): VaultResult = revisions.open(path, true)
    override fun create(path: String, text: String): VaultResult = revisions.create(uuid(), path, datedMarkdown(null, text, revisions.now))
    override fun rename(version: Version, path: String): VaultResult = revisions.rename(version, path)
    fun previous(version: Version): FileValue = revisions.previous(version)

    /** Move a note to the trash of this vault. A draft must be settled before. A repeated command succeeds. */
    fun delete(version: Version): VaultResult = trash.delete(version)

    /** Bring a note back with its UUID and history. A taken name gets an addition, no other file is replaced. */
    fun restore(version: Version): VaultResult = trash.restore(version)

    /** Remove a note from the trash for good, together with its previous versions. */
    fun purge(version: Version): VaultResult = trash.purge(version)
}
