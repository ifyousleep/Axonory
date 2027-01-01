package com.ifyou.axonory.ui.vault

import android.net.Uri
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import com.ifyou.axonory.R
import com.ifyou.axonory.files.ArchiveResult
import com.ifyou.axonory.files.BackupJob
import com.ifyou.axonory.files.FolderLink
import com.ifyou.axonory.files.Source
import com.ifyou.axonory.files.VaultLoss
import com.ifyou.axonory.files.Vaults
import com.ifyou.axonory.files.WorkingBrowser
import com.ifyou.axonory.files.checked
import com.ifyou.axonory.presentation.BackupIntent
import com.ifyou.axonory.presentation.BackupPhase
import com.ifyou.axonory.presentation.BackupStore
import com.ifyou.axonory.texts.summary
import com.ifyou.axonory.ui.Request
import com.ifyou.axonory.ui.Session
import com.ifyou.axonory.ui.StoreHolder
import com.ifyou.axonory.ui.WindowSnapshot
import com.ifyou.axonory.ui.joined
import com.ifyou.axonory.ui.notes.Mark
import com.ifyou.axonory.ui.notes.NoteController
import com.ifyou.axonory.views.BoardResult
import com.ifyou.axonory.window.Arrival
import com.ifyou.axonory.window.Door
import com.ifyou.axonory.window.Found
import com.ifyou.axonory.window.Place
import com.ifyou.axonory.window.Route
import com.ifyou.axonory.window.WindowIntent
import kotlinx.coroutines.ExperimentalCoroutinesApi

/** The choice of a vault and the place that a new process returns to. */
@Stable
internal class VaultController(
    private val session: Session,
    private val notes: NoteController,
    private val device: Vaults,
    start: WindowSnapshot?,
) {
    private val writer = session.writer
    val busy get() = writer.busy
    private var result by mutableIntStateOf(0)
    var detail by mutableStateOf("")
        private set
    var openError by mutableStateOf("")
        private set
    private var job: BackupJob? = null
    private var closed by mutableStateOf(false)
    private var backup by mutableStateOf(newBackupStore())
    private fun newBackupStore() = StoreHolder(BackupStore()) { job?.destination(null) }
    val progressing get() = !closed && backup.state.running
    val omissions get() = backup.state.omissions

    fun confirmIncomplete() {
        if (backup.state.phase == BackupPhase.REVIEW) job?.confirm()
    }

    /** The page is about a new copy and not about a vault out of one. */
    var creating by mutableStateOf(false)
        private set

    /** The vault that has just come out of a copy. */
    var restored by mutableStateOf<String?>(null)
        private set
    val dialog get() = if (closed) {
        0
    } else {
        when (backup.state.phase) {
            BackupPhase.CLOSED -> 0
            BackupPhase.CREATE -> R.string.backup_create
            BackupPhase.RESTORE -> R.string.backup_restore
            BackupPhase.READING -> R.string.backup_reading
            BackupPhase.PACKING -> R.string.backup_packing
            BackupPhase.PUBLISHING -> R.string.backup_publishing
            BackupPhase.REVIEW -> if (creating) R.string.backup_review else R.string.backup_review_restore
            BackupPhase.CHECKING -> R.string.backup_checking
            BackupPhase.PARENT -> R.string.backup_parent
            BackupPhase.RESTORING -> R.string.backup_restoring
            BackupPhase.FINISHED -> result
        }
    }
    var option: Boolean
        get() = if (backup.state.source == null) backup.state.fork else backup.state.drafts
        set(value) = backup.send(BackupIntent.Select(value))

    fun configure(create: Boolean) {
        if (busy || job != null) return
        detail = ""
        openError = ""
        restored = null
        creating = create
        backup.send(if (create) BackupIntent.Create(session.own?.identity ?: return) else BackupIntent.Restore)
    }

    private fun finish(message: Int) {
        result = message
        job = null
        if (!closed) backup.send(BackupIntent.Finish)
    }

    fun dismiss() {
        openError = ""
        backup.send(BackupIntent.Dismiss)
    }

    fun openRestored() {
        val id = restored ?: return
        if (busy) return
        openError = ""
        enter(session.strings.vaultOpenFailed, dismissBackup = true) { Vaults.Entered(device.open(id)) }
    }

    fun parent(tree: Uri?) {
        job?.destination(tree)
    }

    fun picked(uri: Uri?) {
        if (uri == null) return
        if (dialog != R.string.backup_create && dialog != R.string.backup_restore) return
        if (writer.busy) return writer.later(Request.BACKUP) { picked(uri) }
        val id = backup.state.source
        val choice = option
        backup.send(BackupIntent.Start)
        if (id != null && id != session.own?.identity) return finish(R.string.backup_identity)
        val store = backup
        val task = BackupJob(device, writer.dispatcher) { status ->
            writer.show { if (!closed && backup === store && job != null) store.send(status) }
        }
        job = task
        writer.perform(session.strings.writeFailed, { Unit }, failed = { finish(R.string.backup_write_failed) }) {
            if (closed) return@perform
            val archive = writer.archive(device.archives.dispatcher) { task.run(uri, id, choice) }
            archive.invokeOnCompletion { cause ->
                @OptIn(ExperimentalCoroutinesApi::class)
                val result = if (cause == null) archive.getCompleted() else null
                writer.show { if (!closed && job === task) completeBackup(result) }
            }
        }
    }

    private fun completeBackup(result: ArchiveResult?) {
        if (result == null) {
            // Coroutine cancellation has no dialog. Explicit refusal returns selection_canceled.
            job = null
            backup.close()
            backup = newBackupStore()
            return
        }
        result.known?.let {
            names = it.names
            links = it.links
        }
        detail = result.detail
        restored = result.id
        finish(result.message)
    }

    /** Private vaults by UUID. */
    var names by mutableStateOf(emptyMap<String, String>())
        private set

    val ids get() = names.keys.toList()

    /** Vaults in folders of the user by UUID. Only the way to a folder is kept here, everything else lies in it. */
    var links by mutableStateOf(emptyMap<String, FolderLink>())
        private set
    var loss by mutableStateOf<VaultLoss?>(null)
    var ready by mutableStateOf(false)
        private set

    // Stays the answer until a vault is open. The process may end again before that.
    private var start: WindowSnapshot? = start

    /** An example of notes in a new private vault. */
    fun openExample() = enter(session.strings.vaultOpenFailed) { device.fill(Source.Example) }

    /** Null opens the demo. */
    fun open(id: String?) = enter(session.strings.vaultOpenFailed) { Vaults.Entered(device.open(id)) }

    fun importFrom(tree: Uri) {
        if (writer.busy) return writer.later(Request.IMPORT) { importFrom(tree) }
        enter(session.strings.vaultImportCanceled) { device.fill(Source.Folder(tree)) }
    }

    fun createIn(tree: Uri, name: String, copy: Boolean) {
        if (writer.busy) return writer.later(Request.FOLDER) { createIn(tree, name, copy) }
        // The process may have ended behind the picker, and the vault to copy did not open again.
        val source = session.own
        if (copy && source == null) {
            writer.message = session.strings.vaultCopyNotCreated
            return
        }
        enter(session.strings.vaultEnterFailed) { device.createIn(tree, name, source.takeIf { copy }) }
    }

    fun openIn(tree: Uri) {
        if (writer.busy) return writer.later(Request.FOLDER) { openIn(tree) }
        enter(session.strings.vaultEnterFailed, found = true) { device.openIn(tree) }
    }

    private fun enter(
        error: String,
        found: Boolean = false,
        before: WindowSnapshot? = null,
        dismissBackup: Boolean = false,
        find: () -> Vaults.Entered?,
    ) {
        session.desk.entering = error
        session.send(WindowIntent.Enter(VaultOpener(found, before, dismissBackup, find)))
    }

    /** The way into the chosen vault. Before is the place that the last process was in. */
    private inner class VaultOpener(
        private val found: Boolean,
        private val before: WindowSnapshot?,
        private val dismissBackup: Boolean,
        private val find: () -> Vaults.Entered?,
    ) : Door {
        // The list of vaults is worth showing even when the chosen one does not open.
        private var known: Vaults.Known? = null
        private var report = ""
        private var back: WindowSnapshot? = null

        override fun open(): Found {
            known = device.known()
            val entered = find() ?: return Found(null)
            val next = entered.browser
            if (!entered.remembered) {
                next.notes.list("").checked()
                device.remember(next)
            }
            known = device.known()
            report = entered.report
            val working = next as? WorkingBrowser
            back = before?.takeIf { it.vault == next.key }
            val place = back?.place ?: Place(if (working == null) Route.Folder("") else Route.Inbox)
            return Found(
                Arrival(
                    next,
                    working?.store,
                    place,
                    listOfNotNull(back?.let { Place(Route.Folder(it.folder)) }),
                    back?.atNotes.orEmpty(),
                    back?.whole == true,
                    working?.location?.displayPath(session.strings.internalStoragePrefix)?.takeIf {
                        found
                    }?.let { session.strings.vaultOpened(it) },
                ),
            )
        }

        override fun leaving() {
            notes.restore(back?.let { Mark(null, null, TextRange(it.start, it.end), it.anchor) })
        }

        override fun entered(arrival: Arrival?, lists: BoardResult?) {
            // A note that was edited when the process ended goes on in the editor.
            if (arrival != null && back?.edited == true) notes.read(false)
            start = null
            list()
            if (dismissBackup) {
                if (arrival != null) dismiss() else openError = session.strings.vaultOpenFailed
            }
            val opened = arrival?.greeting?.let { text -> lists?.board?.let { "$text ${it.summary}" } ?: text }
            if (arrival == null) return
            writer.afterWrites(device.owner::accept)
            // Whatever was left out or went wrong is told first, and then the whole message asks for attention.
            val warned = joined(report, writer.message)
            if (warned.isEmpty()) writer.report(opened.orEmpty()) else writer.message = joined(warned, opened.orEmpty())
        }

        override fun failed() {
            if (dismissBackup) openError = session.strings.vaultOpenFailed
            writer.afterWrites(device.owner::cancel)
            list()
        }

        private fun list() {
            known?.let {
                names = it.names
                links = it.links
            }
            ready = true
        }
    }

    val place get() = start ?: WindowSnapshot(
        session.storage?.key,
        session.state.chosen,
        session.folder,
        session.atNotes,
        notes.document?.source == true,
        notes.mark?.selection?.start ?: 0,
        notes.mark?.selection?.end ?: 0,
        notes.mark?.anchor ?: 0,
        edited = notes.document != null && notes.page == null,
    )

    fun export(tree: Uri) {
        if (writer.busy) return writer.later(Request.EXPORT) { export(tree) }
        val store = session.own
        if (store == null) {
            writer.message = session.strings.vaultExportNotStarted
            return
        }
        writer.perform(session.strings.vaultExportFailed, { device.export(store, tree) }) {
            if (it.isEmpty()) {
                writer.report(session.strings.vaultExportComplete)
            } else {
                writer.message = session.strings.vaultExportWarnings(it)
            }
        }
    }

    fun askRemoval(id: String) {
        val link = links[id]
        val open = id == session.own?.identity
        // The draft of the open note is written before anything is counted.
        writer.perform(session.strings.vaultInspectFailed, { device.loss(id, link, open) }) { loss = it }
    }

    fun remove() {
        val form = loss ?: return
        writer.perform(
            session.strings.vaultRemoveFailed,
            { device.remove(form.id, form.link) },
            failed = { loss = null },
        ) {
            loss = null
            names = it.names
            links = it.links
            if (form.open) leave()
            writer.report(
                if (form.link == null) {
                    session.strings.vaultDeleted
                } else {
                    session.strings.vaultDisconnected(form.link.displayPath(session.strings.internalStoragePrefix))
                },
            )
        }
    }

    fun close() {
        closed = true
        backup.close()
        job?.cancel()
        job = null
        writer.afterWrites(device.owner::close)
    }

    private fun leave() {
        session.send(WindowIntent.Leave)
        writer.afterWrites(device.owner::accept)
    }

    init {
        enter(session.strings.vaultLastOpenFailed, before = start) { device.last()?.let { Vaults.Entered(it) } }
    }
}
