package com.ifyou.axonory.window

import com.ifyou.axonory.views.BoardResult

internal fun WindowState.reduce(seen: Seen): WindowState = next(seen).leaving(this)

private fun WindowState.next(seen: Seen): WindowState = when (seen) {
    is Seen.Entered -> WindowState(
        seen.vault,
        columns = columns,
        pages = pages,
        atNotes = seen.atNotes,
        last = seen.others.associateBy { it.route.area },
    )

    Seen.Left -> WindowState(columns = columns, pages = pages)

    is Seen.Shown -> shown(seen.screen, seen.stays).copy(origin = seen.origin, revealed = seen.revealed, landing = null)

    is Seen.Took -> took(seen.screen)

    is Seen.Placed -> placed(seen.place)

    is Seen.Settled -> place?.let { copy(place = held(it, seen.open)) } ?: this

    is Seen.Accepted -> accepted(seen.result)

    is Seen.Drafted -> copy(drafts = seen.drafts ?: drafts)

    is Seen.Listed -> copy(
        files = (place?.route as? Route.Folder)?.let { seen.folders[it.path] } ?: seen.files ?: files,
        folders = seen.folders,
    )

    is Seen.Offered -> copy(offer = seen.offer)

    is Seen.Progress -> copy(reading = seen.reading)

    is Seen.Expanded -> copy(expanded = if (seen.open) expanded + seen.folder else expanded - seen.folder)

    Seen.Hidden -> copy(browsing = false)

    is Seen.Tagged -> copy(tag = seen.tag)

    is Seen.Wanted -> copy(wanted = seen.column)

    is Seen.Told -> copy(moved = seen.moved)

    is Seen.Captured -> copy(captured = seen.id)

    is Seen.Changed -> copy(altered = seen.altered)

    Seen.Quiet -> copy(moved = null, captured = null, altered = null)

    is Seen.Blamed -> copy(trouble = seen.blame)

    is Seen.Preferred -> copy(atNotes = if (seen.notes) atNotes + seen.project else atNotes - seen.project)

    Seen.Returned -> copy(origin = null)

    is Seen.Added -> copy(origin = seen.row, revealed = seen.row)

    is Seen.Landed -> copy(landing = seen.landing)

    is Seen.Paged -> copy(page = seen.page)
}

/** Keeps the texts of the cards and pages that the way back leads through, and of no others. */
private fun WindowState.leaving(last: WindowState): WindowState {
    if (place === last.place && details === last.details) return this
    val under = place?.texts?.mapNotNull { it.note }?.toSet().orEmpty()
    if (under.isEmpty() && behind.isEmpty()) return this
    val page = last.place?.note?.takeIf { last.page != null }
    return copy(
        behind = under.mapNotNull { id ->
            val text = details?.takeIf { it.id == id } ?: last.page.takeIf { id == page } ?: last.details(id)
            text?.let { id to it }
        }.toMap(),
    )
}

private fun WindowState.accepted(result: BoardResult) = copy(
    board = result.board,
    recent = recent?.takeIf { name -> result.board?.destinations?.any { it.project == name } != false },
    altered = altered?.takeIf { result.board?.note(it.note.version.noteId)?.version == it.note.version },
    refusal = result.refusal,
    failure = result.takeIf { it.board == null && !it.pending },
    reading = if (result.pending) reading ?: Reading() else null,
    scope = if (columns) null else result.board?.project ?: scope,
)

private fun WindowState.took(screen: Screen) = (screen.result?.let { accepted(it) } ?: this)
    .copy(
        details = screen.details,
        trash = screen.trash,
        branches = screen.branches ?: branches,
        files = screen.files,
        folders = screen.folders,
        drafts = screen.drafts ?: drafts,
    )

private fun WindowState.shown(screen: Screen, stays: Boolean): WindowState {
    val turned = screen.place.route != place?.route
    val next = copy(
        moved = moved.takeUnless { turned },
        altered = altered.takeUnless { turned },
        tag = tag.takeUnless { turned },
        trouble = trouble.takeIf { screen.place == place },
    ).took(screen)
    // Unsaved text stays in sight even when its file has left the list.
    val keepOpenSource = screen.page?.document?.unsettled == true || (stays && screen.page != null)
    val to = if (screen.place.source && keepOpenSource) screen.place else next.settled(screen.place)
    // A new note may lack the tag, and its row has to be in sight.
    val hidden = next.tag?.let { tag -> to.card?.let { next.board?.note(it) }?.let { tag !in it.tags } } == true
    return next.placed(to).visited(to.route).let { if (hidden) it.copy(tag = null) else it }
}

private fun Route.isTransientList(): Boolean = when (this) {
    Route.Problems, Route.Trash, Route.Loose -> true
    else -> false
}

/** Folder and editor steps can supply a fresh Place. Keep the entry list for this visit only. */
private fun WindowState.entry(destination: Place): Place? {
    val here = place ?: return null
    return when {
        destination.route is Route.Folder -> when {
            here.route is Route.Folder -> here.from
            here.route == Route.Projects -> here
            !working -> null
            here.route == Route.Inbox && here.pick == null -> here
            else -> null
        }

        destination.pick == null && destination.project != null && destination.project == here.project && here.pick == null ->
            here.from

        destination.pick != null && destination.project != null && destination.project == here.project &&
            here.pick == null && here.from != null -> here

        else -> null
    }
}

private fun WindowState.placed(destination: Place): WindowState {
    val to = if (columns || destination.from != null) destination else destination.copy(from = entry(destination))
    return copy(
        place = to,
        chosen = to,
        last = if (to.route.isTransientList()) last else last + (to.route.area to to),
    )
}

/** How a list was left decides how it opens again. */
private fun WindowState.visited(route: Route) = when (route) {
    is Route.Notes -> copy(atNotes = atNotes + route.name, recent = route.name)
    is Route.Project -> copy(atNotes = atNotes - route.name, recent = route.name)
    is Route.Folder -> copy(browsing = true, expanded = expanded + above(route.path))
    else -> this
}

/** An open source keeps its row while it is in the window. */
internal fun WindowState.held(place: Place, open: Boolean): Place {
    val next = settled(place)
    return if (place.source && open && next.pick == null) place else next
}
