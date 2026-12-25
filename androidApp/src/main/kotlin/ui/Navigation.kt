package com.ifyou.axonory.ui

import com.ifyou.axonory.window.Area

internal val Area.title get() = when (this) {
    Area.INBOX -> "Inbox"
    Area.PROJECTS -> "Проекты"
    Area.FILES -> "Файлы"
}

/** The files are opened from the menu of the vault. */
internal val tabs = listOf(Area.INBOX, Area.PROJECTS)
