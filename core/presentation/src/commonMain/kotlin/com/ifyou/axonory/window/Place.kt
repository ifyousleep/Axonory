package com.ifyou.axonory.window

import com.ifyou.axonory.vault.Paths

/** The parts of the window that the user switches between. */
enum class Area { INBOX, PROJECTS, FILES }

/** A list. Names and folders are compared exactly, as the vault keeps them. */
sealed interface Route {
    data object Inbox : Route
    data object Problems : Route
    data object Trash : Route

    /** All projects. A window with columns has them in sight anyway. */
    data object Projects : Route
    data class Project(val name: String) : Route

    /** The notes of a project next to its tasks, all of them or those of one folder. */
    data class Notes(val name: String, val folder: ProjectFolder? = null) : Route

    /** The notes that name no project. */
    data object Loose : Route
    data class Folder(val path: String) : Route
}

/** A folder that is open among the notes of a project. Top is the row of the project that has led here, the folder itself or one above. */
data class ProjectFolder(val path: String, val top: String = path) {
    /** One folder up, null for the list of the project. */
    val up get() = Paths.parent(path).takeIf { it == top || it.startsWith("$top/") }?.let { copy(path = it) }
}

/** A folder among the notes of the project. From a folder that holds it the way back leads through that one. */
fun Place.entering(project: String, folder: String): Place {
    val open = (route as? Route.Notes)?.takeIf { it.name == project }?.folder
    val top = open?.top?.takeIf { folder == it || folder.startsWith("$it/") } ?: folder
    return Place(Route.Notes(project, ProjectFolder(folder, top)))
}

/** The folders that are open among the notes of a project, the outer one first. */
val Place.projectFolders: List<String>
    get() = generateSequence((route as? Route.Notes)?.folder) { it.up }.map { it.path }.toList().reversed()

val Route.area get() = when (this) {
    Route.Inbox, Route.Problems, Route.Trash -> Area.INBOX
    Route.Projects, is Route.Project, is Route.Notes, Route.Loose -> Area.PROJECTS
    is Route.Folder -> Area.FILES
}

/** A row of the list. Files are addressed by path, cards and thoughts by UUID. */
sealed interface Pick {
    data class Note(val path: String) : Pick
    data class Card(val id: String) : Pick
    data class Folder(val path: String) : Pick
}

/** Where the window is. Text comes back from the draft, never from here. */
data class Place(
    val route: Route,
    val pick: Pick? = null,
    /** The text of the file behind a card instead of the card. */
    val source: Boolean = false,
    /** The file behind a card, the place under Trash, the card with the link that has led here,
     * or the list to return to after leaving the Files root. */
    val from: Place? = null,
    /** Only behind a link: its text was read as a page, so the way back leads there, too. */
    val page: Boolean = false,
) {
    val project get() = when (route) {
        is Route.Project -> route.name
        is Route.Notes -> route.name
        else -> null
    }
    val card get() = (pick as? Pick.Card)?.id

    /** The folder whose notes are listed, in a project or among the files. */
    val inside get() = when (route) {
        is Route.Notes -> route.folder?.path
        is Route.Folder -> route.path
        else -> null
    }

    /** Rows of notes open their text at once, they have no card. A folder among them may be chosen, and has none to open. */
    val opensText get() = route is Route.Notes || route == Route.Loose
    val whole get() = if (opensText) copy(source = pick != null && pick !is Pick.Folder) else this

    /** The place while the text of its row cannot be shown. */
    internal val textless get() = if (opensText && pick !is Pick.Folder) list else this

    /** The row is the text of a file and not a card. */
    internal val showsNote get() = if (route is Route.Folder) pick is Pick.Note else opensText && pick != null && pick !is Pick.Folder

    /** The card or page whose link has led here. Every one of them may have been opened from another one. */
    val linked: Place?
        get() = from?.takeIf { route != Route.Trash && (it.page || (it.route is Route.Project && it.card != null)) }?.copy(page = false)

    /** The same list without a row. */
    val list get() = Place(route, from = from.takeIf { route == Route.Trash || route is Route.Folder })

    /** One step back. Null leaves the app. The demo has no Inbox. */
    fun back(working: Boolean): Place? = when {
        source && !opensText -> copy(source = false)
        route is Route.Notes && route.folder != null && pick == null -> copy(route = route.copy(folder = route.folder.up))
        linked != null -> linked
        route is Route.Folder && pick != null -> list
        route is Route.Folder && route.path.isNotEmpty() -> copy(route = Route.Folder(Paths.parent(route.path)))
        route is Route.Folder && !working -> null
        from != null -> from
        pick != null -> list
        route == Route.Inbox -> null
        project != null || route == Route.Loose -> Place(Route.Projects)
        else -> Place(Route.Inbox)
    }
}

/** The cards and pages that links have led through, the last one first. */
val Place.trail get() = generateSequence(linked) { it.linked }

/** The folder that lies under everything open and those above it, the root first. The way back leads through all of them.
 * Empty when the place was not opened from a folder. */
val Place.folders: List<String>
    get() {
        val base = generateSequence(trail.lastOrNull() ?: this) { it.from }.firstNotNullOfOrNull { it.route as? Route.Folder }
        return base?.path?.let { (listOf("") + above(it) + it).distinct() }.orEmpty()
    }

/** Tells the note of a row apart: a card by its UUID, a file by its path. */
internal val Place.note: String? get() = card ?: (pick as? Pick.Note)?.path

/** The places whose text the way back shows again: the [trail], and the file that its first card was opened from. */
internal val Place.texts: Sequence<Place> get() = generateSequence(text) { it.text }
private val Place.text get() = linked ?: from?.takeIf { route != Route.Trash && it.showsNote }

/** The place is the one that this has been opened from. */
internal fun Place.returnsTo(place: Place) = (linked ?: from) == place

/** The way back may not grow for ever when notes link to each other. */
internal fun Place.shortened(steps: Int = MAX_TRAIL - 1): Place = when {
    linked == null -> this
    steps == 0 -> copy(from = null)
    else -> copy(from = from?.shortened(steps - 1))
}

private const val MAX_TRAIL = 32

/** From the root down to the folder that holds the path, the root itself left out. */
internal fun above(path: String) = generateSequence(Paths.parent(path)) { Paths.parent(it) }
    .takeWhile { it.isNotEmpty() }.toList().reversed()
