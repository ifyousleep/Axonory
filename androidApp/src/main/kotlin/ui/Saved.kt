package com.ifyou.axonory.ui

import android.os.Bundle
import com.ifyou.axonory.window.Pick
import com.ifyou.axonory.window.Place
import com.ifyou.axonory.window.Route

/** The window restores the current screen after the process ends. Text comes back from the draft, never from here. */
internal data class Saved(
    val vault: String?, val place: Place?,
    /** The last folder of the section with files. */
    val folder: String = "",
    val atNotes: Set<String> = emptySet(),
    /** The open note is shown with its header. */
    val whole: Boolean = false,
    val start: Int = 0, val end: Int = 0, val anchor: Int = 0
) {
    fun bundle() = Bundle().apply {
        putString("vault", vault)
        putBundle("place", place?.bundle())
        putString("folder", folder)
        putStringArray("atNotes", atNotes.toTypedArray())
        putBoolean("whole", whole)
        putIntArray("position", intArrayOf(start, end, anchor))
    }

    companion object {
        /** Null for what another version of the app has left. The window then opens where a first start does. */
        fun from(data: Bundle?): Saved? {
            val place = placeFrom(data?.getBundle("place") ?: return null) ?: return null
            val position = data.getIntArray("position")?.takeIf { it.size == 3 } ?: return null
            return Saved(data.getString("vault"), place, data.getString("folder").orEmpty(),
                data.getStringArray("atNotes").orEmpty().toSet(), data.getBoolean("whole"), position[0], position[1], position[2])
        }
    }
}

private fun Place.bundle(): Bundle = Bundle().also { data ->
    val route = route
    data.putString("route", when (route) {
        Route.Inbox -> "inbox"
        Route.Problems -> "problems"
        Route.Trash -> "trash"
        Route.Projects -> "projects"
        is Route.Project -> "project"
        is Route.Notes -> "notes"
        Route.Loose -> "loose"
        is Route.Folder -> "folder"
    })
    data.putString("name", if (route is Route.Folder) route.path else project)
    data.putString("card", card)
    data.putString("note", (pick as? Pick.Note)?.path)
    data.putBoolean("source", source)
    data.putBundle("from", from?.bundle())
}

private fun placeFrom(data: Bundle): Place? {
    val name = data.getString("name")
    val route = when (data.getString("route")) {
        "inbox" -> Route.Inbox
        "problems" -> Route.Problems
        "trash" -> Route.Trash
        "projects" -> Route.Projects
        "project" -> Route.Project(name ?: return null)
        "notes" -> Route.Notes(name ?: return null)
        "loose" -> Route.Loose
        "folder" -> Route.Folder(name ?: return null)
        else -> return null
    }
    return Place(route, data.getString("card")?.let { Pick.Card(it) } ?: data.getString("note")?.let { Pick.Note(it) },
        data.getBoolean("source"), data.getBundle("from")?.let { placeFrom(it) })
}
