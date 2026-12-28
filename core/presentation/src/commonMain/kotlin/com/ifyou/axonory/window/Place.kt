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

    /** The notes of a project next to its tasks. */
    data class Notes(val name: String) : Route

    /** The notes that name no project. */
    data object Loose : Route
    data class Folder(val path: String) : Route
}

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
    /** The file behind a card, the place under Trash, or the list to return to after leaving the Files root. */
    val from: Place? = null,
) {
    val project get() = when (route) {
        is Route.Project -> route.name
        is Route.Notes -> route.name
        else -> null
    }
    val card get() = (pick as? Pick.Card)?.id

    /** Rows of notes open their text at once, they have no card. */
    val opensText get() = route is Route.Notes || route == Route.Loose
    val whole get() = if (opensText) copy(source = pick != null) else this

    /** The same list without a row. */
    val list get() = Place(route, from = from.takeIf { route == Route.Trash || route is Route.Folder })

    /** One step back. Null leaves the app. The demo has no Inbox. */
    fun back(working: Boolean): Place? = when {
        source && !opensText -> copy(source = false)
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

/** From the root down to the folder that holds the path, the root itself left out. */
internal fun above(path: String) = generateSequence(Paths.parent(path)) { Paths.parent(it) }
    .takeWhile { it.isNotEmpty() }.toList().reversed()
