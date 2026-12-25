package com.ifyou.axonory.ui

import android.os.Bundle

/** The window restores the current screen after the process ends. Text comes back from the draft, never from here. */
internal data class Place(
    val vault: String?, val section: Section, val folder: String,
    val project: String? = null, val task: String? = null, val taskFromNote: Boolean = false, val review: String? = null,
    val note: String? = null, val source: Boolean = false,
    val start: Int = 0, val end: Int = 0, val anchor: Int = 0,
    val loose: Boolean = false, val atNotes: Set<String> = emptySet()
) {
    fun bundle() = Bundle().apply {
        putString("vault", vault)
        putString("section", section.name)
        putString("folder", folder)
        putString("project", project)
        putString("task", task)
        putBoolean("taskFromNote", taskFromNote)
        putString("review", review)
        putString("note", note)
        putBoolean("source", source)
        putBoolean("loose", loose)
        putStringArray("atNotes", atNotes.toTypedArray())
        putIntArray("position", intArrayOf(start, end, anchor))
    }

    companion object {
        fun from(data: Bundle?): Place? {
            val section = Section.entries.find { it.name == data?.getString("section") } ?: return null
            val position = data?.getIntArray("position")?.takeIf { it.size == 3 } ?: return null
            return Place(data.getString("vault"), section, data.getString("folder").orEmpty(), data.getString("project"),
                data.getString("task"), data.getBoolean("taskFromNote"), data.getString("review"),
                data.getString("note"), data.getBoolean("source"), position[0], position[1], position[2],
                data.getBoolean("loose"), data.getStringArray("atNotes").orEmpty().toSet())
        }
    }
}
