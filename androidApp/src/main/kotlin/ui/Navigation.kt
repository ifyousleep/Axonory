package com.ifyou.axonory.ui

import com.ifyou.axonory.vault.Paths

enum class Section(val title: String) {
    INBOX("Inbox"), PROJECTS("Проекты"), FILES("Файлы");

    companion object {
        /** The files are opened from the menu of the vault. */
        val tabs = listOf(INBOX, PROJECTS)
    }
}

internal sealed interface BackTarget {
    data object Exit : BackTarget
    data object Inbox : BackTarget
    data class Folder(val path: String) : BackTarget
}

internal fun backTarget(section: Section, managed: Boolean, folder: String, editing: Boolean): BackTarget = when {
    editing -> BackTarget.Folder(folder)
    section == Section.FILES && folder.isNotEmpty() -> BackTarget.Folder(Paths.parent(folder))
    managed && section != Section.INBOX -> BackTarget.Inbox
    else -> BackTarget.Exit
}
