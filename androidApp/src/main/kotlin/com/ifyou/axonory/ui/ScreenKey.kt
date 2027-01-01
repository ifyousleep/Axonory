package com.ifyou.axonory.ui

import androidx.navigation3.runtime.NavKey
import com.ifyou.axonory.ui.vault.VaultPage
import kotlinx.serialization.Serializable

@Serializable
internal sealed interface ScreenKey : NavKey {
    @Serializable data object Home : ScreenKey

    /** Folder is one that is open among the notes of the project. Each has a page of its own, so that the way back uncovers the one below. */
    @Serializable
    data class Project(val projectName: String?, val searchSession: Int = 0, val folder: String? = null) : ScreenKey

    /** Links may lead to a card again that is already below, so the depth of the way tells the two apart. */
    @Serializable
    data class TaskCard(val projectName: String, val noteId: String, val depth: Int = 0, val searchSession: Int = 0) : ScreenKey

    @Serializable data class Review(val entryId: String, val searchSession: Int = 0) : ScreenKey

    @Serializable data class NoteEditor(val path: String, val sessionId: Int) : ScreenKey

    /** A folder of the vault. The root has an empty path. */
    @Serializable data class Files(val path: String) : ScreenKey

    @Serializable data object Trash : ScreenKey

    @Serializable data class Search(val sessionId: Int = 0) : ScreenKey

    @Serializable data class Form(val kind: String) : ScreenKey

    @Serializable data object Capture : ScreenKey

    @Serializable data object NewVault : ScreenKey

    /** A page about the vault or the app, over any place of the window. */
    @Serializable data class Tool(val page: VaultPage) : ScreenKey

    @Serializable data object Backup : ScreenKey
}
