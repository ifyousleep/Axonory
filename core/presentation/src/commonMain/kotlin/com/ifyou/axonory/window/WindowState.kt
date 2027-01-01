package com.ifyou.axonory.window

import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.NoteKind
import com.ifyou.axonory.vault.Item
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Problem
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.views.Backlog
import com.ifyou.axonory.views.BoardResult
import com.ifyou.axonory.views.LinkWay
import com.ifyou.axonory.views.LinkWays
import com.ifyou.axonory.views.MarkdownLink
import com.ifyou.axonory.workflow.TrashList

/** A column that should receive the keyboard once the window shows the new state. */
enum class Column { SIDEBAR, LIST, DETAIL }

/** How many notes are read before the lists can be shown. */
data class Reading(val done: Int = 0, val total: Int = 0, val stopped: Boolean = false)

/** The files of the open folder. Null items mean that it could not be read, so it is not shown as empty. */
data class Listing(val items: List<Item>?)

/** Child folders of every folder that has them. */
class Tree(val children: Map<String, List<String>>)

/** The text behind a task card, or the open note as a page. Properties wait while the file has something unresolved. */
class Details(
    val id: String,
    val text: String,
    val obstacle: Hindrance?,
    private val ways: LinkWays = LinkWays(),
    /** The text of the card is longer than a page can be, so only the editor shows it. */
    val tooLong: Boolean = false,
) {
    /** Where a link of the text leads. */
    fun way(link: MarkdownLink): LinkWay = ways.way(link)
}
enum class Hindrance { DRAFT, CONFLICT }

/** A link has asked for this part of the card or page. */
class Landing(
    val id: String,
    /** The place among the blocks of its text. */
    val block: Int,
)

/** The last command of a card was not confirmed. The refusal is known only sometimes. */
class Blame(val id: String, val refusal: Problem?)

/** A task or note that has just left the list, and its new project. Bare: the file had no properties before. */
class Relocated(val id: String, val project: String, val task: Boolean, val bare: Boolean)

/** A task that has just been changed from its list. Note is what the change has left, so nothing newer is ever taken back. */
class Altered(val note: KnowledgeNote, val before: KnowledgeNote)

/** The facts about an open vault. What reads and changes it stays with the steps of the window. */
class Opened(
    /** Tells the vaults apart, the demo included. */
    val key: String,
    val label: String,
    /** The notes lie in a folder of the user, which does not take every name. */
    val portable: Boolean,
    /** False for the demo, which has neither projects nor an Inbox. */
    val working: Boolean,
)

/** What the parts of the window share. Only data: the open vault, the place in it and what was read for it. */
data class WindowState(
    val vault: Opened? = null,
    val place: Place? = null,
    /** Where the next start returns to. An edit from outside may take the place away for a while. */
    val chosen: Place? = null,
    /** The last place in every part of the window. */
    val last: Map<Area, Place> = emptyMap(),
    /** Null until the lists are read, and when they cannot be. */
    val board: Backlog? = null,
    /** The project that the lists were read for. */
    val scope: String? = null,
    /** The last project opened in this vault, regardless of layout. The default scope is not a visit. */
    val recent: String? = null,
    /** Why there are no lists. */
    val failure: BoardResult? = null,
    /** Why the vault refused the last command, when it is known. */
    val refusal: Problem? = null,
    val files: Listing = Listing(emptyList()),
    /** The [folders][Place.folders] of the place by their paths, the open one included, so that the way back is known before
     * it is taken. Empty in a window with columns, which has a tree, and for the demo. */
    val folders: Map<String, Listing> = emptyMap(),
    val branches: Tree = Tree(emptyMap()),
    val expanded: Set<String> = emptySet(),
    /** The folders are in the sidebar only while the user works with files. */
    val browsing: Boolean = false,
    val details: Details? = null,
    /** The texts of the cards and pages that links have led away from. They are still on the screen while the window returns to them. */
    val behind: Map<String, Details> = emptyMap(),
    /** The open note as a page to read, unsaved text included. Null while it is edited, and without a note. */
    val page: Details? = null,
    /** Null once the card or page shows the part that a link has asked for. */
    val landing: Landing? = null,
    /** Null until the trash is opened. */
    val trash: TrashList? = null,
    /** Set while the notes are read for the first time. There are no lists until all of them are. */
    val reading: Reading? = null,
    val offer: FileOffer? = null,
    val moved: Relocated? = null,
    /** The thought that has just been written down. */
    val captured: String? = null,
    /** Gone as soon as the lists know a newer revision of the note. */
    val altered: Altered? = null,
    /** Projects that were left at their notes and open there again. */
    val atNotes: Set<String> = emptySet(),
    /** Only the notes with this tag are listed. */
    val tag: String? = null,
    val trouble: Blame? = null,
    /** Notes with unsaved text, by their ids, as of the last step. The editor knows more about the open one. */
    val drafts: Set<String> = emptySet(),
    val wanted: Column? = null,
    /** The row that the window has come back from: a note by its UUID, a file by its name. */
    val origin: String? = null,
    /** The file that the user asked to see in its folder. */
    val revealed: String? = null,
    /** The lists stay in sight next to the open row. Otherwise a row takes the whole window. */
    val columns: Boolean = true,
    /** Notes open as pages to read. Otherwise their text opens in the editor at once. */
    val pages: Boolean = false,
) {
    val portable get() = vault?.portable == true

    /** Projects with a single valid description. Only they take notes and tasks. */
    val receivers: List<String> get() = board?.destinations.orEmpty().mapNotNull { it.project }
    fun receiving(project: String): Version? = board?.destinations?.find { it.project == project }?.version
    val working get() = vault?.working == true
    val folder get() = ((place?.route ?: Route.Inbox) as? Route.Folder ?: last[Area.FILES]?.route as? Route.Folder)?.path.orEmpty()

    /** The board, if it is about the project in the window. A name that is gone would show the lists of another project. */
    val listed get() = place?.project.let { name -> board?.takeIf { name == null || it.project == name } }

    /** The selected task. */
    val task: KnowledgeNote? get() = if (place?.route is Route.Project) place.card?.let { board?.note(it) } else null

    /** The text of the open card, or of one on the way back to it. */
    fun details(id: String): Details? = details?.takeIf { it.id == id } ?: behind[id]

    /** The page that the way back leads to, as it was when a link or a card has covered it. */
    fun below(place: Place): Details? = place.note?.let { behind[it] }

    /** Where a link to the note leads: to its card or its text in the list that has it, and to its folder when no list does. */
    internal fun target(note: KnowledgeNote): Place {
        val route = home(note)?.takeIf { it !is Route.Project || note.isCard }
            ?: return Place(Route.Folder(Paths.parent(note.path)), Pick.Note(note.path))
        return Place(route, Pick.Card(note.version.noteId)).whole
    }

    /** The notes with unsaved text that the lists know, in the order of their paths. */
    val unsaved: List<KnowledgeNote> get() = drafts.mapNotNull { board?.note(it) }.sortedBy { it.path }

    /** The text of the note with a way back to its own list, or to its folder when no list has it. */
    fun text(note: KnowledgeNote): Place = home(note)?.let { Place(it, Pick.Card(note.version.noteId), source = true) }
        ?: Place(Route.Folder(Paths.parent(note.path)), Pick.Note(note.path))

    /** The core offers the project and takes the note. */
    fun assignable(id: String, project: String) = board?.note(id)
        ?.let { (it.kind == NoteKind.TASK || it.assignable) && it.project != project && receiving(project) != null } == true

    /** The row has both a card and the text of its file. */
    val flips get() = working && place?.let {
        it.card != null && it.route != Route.Trash && !it.opensText && (!it.source || settled(it).pick != null)
    } == true

    /** Where a project opens. */
    fun home(project: String): Route = if (project in atNotes) Route.Notes(project) else Route.Project(project)

    /** Where a part of the window opens: at its last place, if the lists are in sight. */
    fun start(area: Area): Place? = when {
        !working && area != Area.FILES -> null

        !columns -> Place(
            when (area) {
                Area.INBOX -> Route.Inbox
                Area.PROJECTS -> Route.Projects
                Area.FILES -> Route.Folder(folder)
            },
        )

        else -> last[area] ?: when (area) {
            Area.INBOX -> Route.Inbox

            Area.PROJECTS -> board?.projects?.firstOrNull()?.let { Route.Project(it) }
                ?: Route.Loose.takeIf { board?.loose?.isEmpty() == false }

            Area.FILES -> Route.Folder("")
        }?.let { Place(it) }
    }
}

/** The descriptions of the project on the board. There should be one. */
internal val Backlog.about get() = projectNotes.filter { it.project == project }

/** The rows of a list in their order. With a tag only those that it leaves in sight. */
internal fun Backlog.rows(route: Route, tag: String?): List<String> = when (route) {
    Route.Inbox -> inbox.map { it.expected.noteId }

    Route.Loose -> loose.map { it.version.noteId }

    is Route.Notes -> when {
        route.folder != null -> filedIn(route.folder.path)
        tag != null && tag in tags -> filed(tag)
        else -> about + filed(null)
    }.map { it.version.noteId }

    else -> (openTasks + doneTasks).map { it.note.version.noteId }
}

internal fun WindowState.rows(route: Route): List<String> =
    if (route == Route.Trash) trash?.items.orEmpty().map { it.version.noteId } else board?.rows(route, tag).orEmpty()

/** The folder that the place names may have left the project, and the open note may have left the folder.
 * Both are looked for in the whole project. */
private fun Backlog.near(place: Place): Place {
    val route = place.route as? Route.Notes
    if (route == null || project != route.name) return place
    if (place.pick is Pick.Folder && !hasFolder(place.pick.path)) return place.list
    val folder = route.folder ?: return place
    val all = Route.Notes(route.name)
    val left = place.card?.let { it !in rows(route, null) && it in rows(all, null) } == true
    return if (left || !hasFolder(folder.path)) place.copy(route = all) else place
}

/** A project or card may be gone after a command or an edit from outside. */
internal fun WindowState.settled(place: Place): Place {
    val board = board ?: return place
    val route = place.route
    val gone = place.project?.let { it !in board.projects } ?: when (route) {
        Route.Loose -> board.loose.isEmpty() && columns
        Route.Problems -> board.unread.isEmpty() && board.invalid.isEmpty()
        else -> false
    }
    if (gone) return Place(if (columns || route == Route.Problems) Route.Inbox else Route.Projects)
    val near = board.near(place)
    if (near != place) return settled(near)
    val id = place.card ?: return place
    // The tag hides rows, it does not make them gone.
    val here = if (route == Route.Trash) rows(route) else board.rows(route, null)
    return if (id in here) place else place.list
}

/** The place without a row that is about to leave the list. With columns its neighbour is next.
 * A link returns to the card that it stands in. */
internal fun WindowState.without(place: Place, neighbour: Boolean = columns): Place {
    place.linked?.let { return it }
    val id = place.card
    val rows = if (neighbour) rows(place.route) else emptyList()
    val index = rows.indexOf(id).takeIf { it >= 0 } ?: rows.size
    val next = rows.getOrNull(index + 1) ?: rows.getOrNull(index - 1)
    return Place(place.route, next?.let { Pick.Card(it) }, from = place.from.takeIf { place.route == Route.Trash })
}
