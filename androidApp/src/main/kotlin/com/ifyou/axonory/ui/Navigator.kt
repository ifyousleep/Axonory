package com.ifyou.axonory.ui

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Stable
import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.texts.obstacle
import com.ifyou.axonory.ui.notes.NoteController
import com.ifyou.axonory.vault.Item
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.views.LinkState
import com.ifyou.axonory.views.LinkWay
import com.ifyou.axonory.views.MarkdownLink
import com.ifyou.axonory.window.Altered
import com.ifyou.axonory.window.Area
import com.ifyou.axonory.window.FileOffer
import com.ifyou.axonory.window.Pick
import com.ifyou.axonory.window.Place
import com.ifyou.axonory.window.Relocated
import com.ifyou.axonory.window.Route
import com.ifyou.axonory.window.WindowIntent
import com.ifyou.axonory.window.area
import com.ifyou.axonory.window.entering

/** What the screens ask the window for. */
@Stable
internal class Navigator(private val session: Session, private val notes: NoteController) {
    fun go(place: Place) = session.send(WindowIntent.Go(place, null))
    fun back() = session.send(WindowIntent.Back)

    /** The same place, read again. */
    fun again() {
        session.place?.let(::go)
    }

    fun turn(area: Area) = session.send(WindowIntent.Turn(area))
    fun browse(folder: String) = go(Place(Route.Folder(folder)))

    /** Leaves the given folder for the one above, or for the place underneath the Files root. */
    fun leaveFolder(path: String) {
        if (path.isNotEmpty()) {
            browse(Paths.parent(path))
        } else {
            session.place?.list?.back(session.own != null)?.let(::go)
        }
    }
    fun open(item: Item) {
        val path = Paths.child(session.folder, item.name)
        if (item.directory) browse(path) else open(path)
    }

    /** From the open list when that has the file, otherwise in its folder. */
    fun open(path: String) = session.send(WindowIntent.Open(path))

    /** From any card or list to the row of its file. */
    fun reveal(path: String) = session.send(WindowIntent.Reveal(path))

    fun openProject(name: String) = go(Place(session.state.home(name)))

    /** Which of its two lists the project shows. */
    fun prefer(name: String, notes: Boolean) = go(Place(if (notes) Route.Notes(name) else Route.Project(name)))

    /** One folder among the notes of the project. */
    fun openFolder(project: String, path: String) = session.place?.let { go(it.entering(project, path)) } ?: Unit
    fun openTask(project: String, id: String) = go(Place(Route.Project(project), Pick.Card(id)))
    fun openLoose() = go(Place(Route.Loose))

    /** From a task file in the notes to its card. The way back leads to the same file. */
    fun openCard() {
        val note = notes.card ?: return
        go(Place(Route.Project(note.project ?: return), Pick.Card(note.version.noteId), from = session.place))
    }

    /** The text behind the open entry, or that of the open card in its place. */
    fun openFile() = session.send(WindowIntent.Flip)

    /** The text of the open card goes on in the editor, at the same place of it. */
    fun edit(at: Int) {
        val card = session.place?.card ?: return
        if (session.writer.busy || !session.state.flips) return
        notes.enter(card, at)
        openFile()
    }

    var launchBrowser: (Context, Intent) -> Unit = { context, intent -> context.startActivity(intent) }

    /** Internal links and blocked targets stay in the window. */
    fun follow(link: MarkdownLink) = session.send(WindowIntent.Follow(link))

    fun follow(context: Context, link: MarkdownLink) {
        if (link.webUrl == null) {
            follow(link)
        } else if (!openBrowser(context, link, launchBrowser)) {
            session.writer.message = LinkWay(LinkState.WEB).obstacle("")
        }
    }

    /** The card or page shows the part that a link has asked for. */
    fun landed() = session.send(WindowIntent.Landed)

    /** The unsaved text of a note. */
    fun openText(note: KnowledgeNote) = go(session.state.text(note))

    fun openEntry(id: String) = go(Place(Route.Inbox, Pick.Card(id)))
    fun openTrash() {
        val here = session.place
        if (here?.route != Route.Trash) go(Place(Route.Trash, from = here))
    }

    /** Leaves the note without its last changes. */
    fun discard() = session.send(WindowIntent.Discard)

    /** The list has given the focus back. From now on it stays where the user scrolls it. */
    fun returned() = session.send(WindowIntent.Returned)

    /** The notice about a thought leads to its entry. */
    fun finishCaptured(id: String, open: Boolean) {
        if (id != session.captured) return
        session.send(WindowIntent.Quiet)
        if (open && notes.document == null) openEntry(id)
    }

    /** The notice about a sorted entry leads to what it has become. */
    fun finishMoved(moved: Relocated, open: Boolean) {
        if (moved !== session.moved) return
        session.send(WindowIntent.Quiet)
        if (open && notes.document == null) {
            go(Place(if (moved.task) Route.Project(moved.project) else Route.Notes(moved.project), Pick.Card(moved.id)))
        }
    }

    /** The notice about a change in a list has been seen. */
    fun finishAltered(altered: Altered) {
        if (altered === session.altered) session.send(WindowIntent.Quiet)
    }

    /** Looks for edits from outside after the user may have been in another app. */
    fun decideFiles(offer: FileOffer, add: Boolean) = session.send(WindowIntent.DecideFiles(offer, add))
    fun look() = session.send(WindowIntent.Look(returned = true))
    fun stop() = session.send(WindowIntent.Stop)
    fun resume() = session.send(WindowIntent.Resume)
}
