package com.ifyou.axonory.ui

import com.ifyou.axonory.R
import com.ifyou.axonory.window.Area

internal val Area.titleRes get() = when (this) {
    Area.INBOX -> R.string.area_inbox
    Area.PROJECTS -> R.string.area_projects
    Area.FILES -> R.string.area_files
}

/** The files are opened from the menu of the vault. */
internal val tabs = listOf(Area.INBOX, Area.PROJECTS)
