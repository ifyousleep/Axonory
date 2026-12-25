package com.ifyou.axonory.ui.vault

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import com.ifyou.axonory.files.FolderLink
import com.ifyou.axonory.files.Source
import com.ifyou.axonory.files.VaultLoss
import com.ifyou.axonory.files.Vaults
import com.ifyou.axonory.files.WorkingBrowser
import com.ifyou.axonory.files.checked
import com.ifyou.axonory.texts.summary
import com.ifyou.axonory.trash.TrashIntent
import com.ifyou.axonory.ui.Request
import com.ifyou.axonory.ui.Saved
import com.ifyou.axonory.ui.Session
import com.ifyou.axonory.ui.forms.FormController
import com.ifyou.axonory.ui.inbox.InboxController
import com.ifyou.axonory.ui.joined
import com.ifyou.axonory.ui.notes.Mark
import com.ifyou.axonory.ui.notes.NoteController
import com.ifyou.axonory.ui.projects.ProjectController
import com.ifyou.axonory.ui.trash.TrashHeld
import com.ifyou.axonory.views.BoardController
import com.ifyou.axonory.views.BoardResult
import com.ifyou.axonory.window.*

/** The choice of a vault and the place that a new process returns to. */
internal class VaultController(
    private val session: Session, private val notes: NoteController, private val inbox: InboxController,
    private val projects: ProjectController, private val forms: FormController, private val trash: TrashHeld,
    private val device: Vaults, start: Saved?
) {
    private val writer = session.writer
    val busy get() = writer.busy

    /** Private vaults by UUID. */
    var ids by mutableStateOf(emptyList<String>())
        private set
    /** Vaults in folders of the user by UUID. Only the way to a folder is kept here, everything else lies in it. */
    var links by mutableStateOf(emptyMap<String, FolderLink>())
        private set
    var loss by mutableStateOf<VaultLoss?>(null)

    // Stays the answer until a vault is open. The process may end again before that.
    private var start: Saved? = start

    /** An example of notes in a new private vault. */
    fun openExample() = enter(OPENING) { device.fill(Source.Example) }

    /** Null opens the demo. */
    fun open(id: String?) = enter(OPENING) { Vaults.Entered(device.open(id)) }

    fun importFrom(tree: Uri) {
        if (writer.busy) return writer.later(Request.IMPORT) { importFrom(tree) }
        enter("Импорт отменён. Нужна папка основного тома с Markdown в UTF-8.") { device.fill(Source.Folder(tree)) }
    }

    fun createIn(tree: Uri, name: String, copy: Boolean) {
        if (writer.busy) return writer.later(Request.FOLDER) { createIn(tree, name, copy) }
        // The process may have ended behind the picker, and the vault to copy did not open again.
        val source = session.own
        if (copy && source == null) {
            writer.message = "Копия не создана. Откройте рабочее хранилище и повторите."
            return
        }
        enter(ENTERING) { device.createIn(tree, name, source.takeIf { copy }) }
    }

    fun openIn(tree: Uri) {
        if (writer.busy) return writer.later(Request.FOLDER) { openIn(tree) }
        enter(ENTERING, found = true) { device.openIn(tree) }
    }

    private fun enter(error: String, found: Boolean = false, before: Saved? = null, find: () -> Vaults.Entered?) {
        session.desk.entering = error
        session.send(WindowIntent.Enter(Way(found, before, find)))
    }

    /** The way into the chosen vault. Before is the place that the last process was in. */
    private inner class Way(private val found: Boolean, private val before: Saved?, private val find: () -> Vaults.Entered?) : Door {
        // The list of vaults is worth showing even when the chosen one does not open.
        private var known: Vaults.Known? = null
        private var report = ""
        private var back: Saved? = null

        override fun open(): Found {
            known = device.known()
            val entered = find() ?: return Found(null)
            val next = entered.browser
            next.notes.list("").checked()
            known = device.known()
            device.remember(next)
            report = entered.report
            val working = next as? WorkingBrowser
            back = before?.takeIf { it.vault == next.key }
            val place = back?.place ?: Place(if (working == null) Route.Folder("") else Route.Inbox)
            return Found(Arrival(next, working?.let { BoardController(it.store) }, place,
                listOfNotNull(back?.let { Place(Route.Folder(it.folder)) }), back?.atNotes.orEmpty(), back?.whole == true,
                working?.location?.path?.takeIf { found }?.let { "Хранилище открыто: $it." }))
        }

        override fun leaving() {
            forget()
            notes.restore(back?.let { Mark(null, null, TextRange(it.start, it.end), it.anchor) })
        }

        override fun entered(arrival: Arrival?, lists: BoardResult?) {
            start = null
            list()
            val opened = arrival?.greeting?.let { text -> lists?.board?.let { "$text ${it.summary}" } ?: text }
            if (arrival != null) writer.message = joined(report, writer.message, opened.orEmpty())
        }

        override fun failed() = list()

        private fun list() {
            known?.let {
                ids = it.ids
                links = it.links
            }
        }
    }

    val place get() = start ?: Saved(session.storage?.key, session.state.chosen, session.folder, session.atNotes,
        notes.document?.source == true, notes.mark?.selection?.start ?: 0, notes.mark?.selection?.end ?: 0, notes.mark?.anchor ?: 0)

    fun export(tree: Uri) {
        if (writer.busy) return writer.later(Request.EXPORT) { export(tree) }
        val store = session.own
        if (store == null) {
            writer.message = "Экспорт не начат. Откройте рабочее хранилище и повторите."
            return
        }
        writer.perform("Ошибка экспорта. Проверьте доступ и выберите пустую локальную папку.", { device.export(store, tree) }) {
            writer.message = if (it.isEmpty()) "Экспорт завершён" else "Экспорт завершён не полностью или с заменами. $it"
        }
    }

    fun askRemoval(id: String) {
        val link = links[id]
        val open = id == session.own?.identity
        // The draft of the open note is written before anything is counted.
        writer.perform("Не удалось проверить хранилище.", { device.loss(id, link, open) }) { loss = it }
    }

    fun remove() {
        val form = loss ?: return
        writer.perform("Не удалось убрать хранилище. Повторите.", { device.remove(form.id, form.link) },
            failed = { loss = null }) {
            loss = null
            ids = it.ids
            links = it.links
            if (form.open) leave()
            writer.message = if (form.link == null) "Хранилище удалено"
                else "Хранилище отключено. Файлы остались в папке «${form.link.path}»."
        }
    }

    /** Nothing that was begun in one vault may go on in the next. */
    private fun forget() {
        forms.forget()
        inbox.forget()
        projects.keep()
        trash.send(TrashIntent.Keep)
    }

    private fun leave() {
        forget()
        session.send(WindowIntent.Leave)
    }

    init {
        enter("Последнее хранилище не открылось. Выберите другое.", before = start) { device.last()?.let { Vaults.Entered(it) } }
    }

    private companion object {
        const val OPENING = "Не удалось открыть хранилище."
        const val ENTERING = "Хранилище не открыто. Проверьте доступ к папке и свободное место."
    }
}
