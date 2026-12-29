package com.ifyou.axonory.ui

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

@Serializable
internal sealed interface ScreenKey : NavKey {
    @Serializable data object Home : ScreenKey

    @Serializable data class Project(val projectName: String?) : ScreenKey

    /** Links may lead to a card again that is already below, so the depth of the way tells the two apart. */
    @Serializable data class TaskCard(val projectName: String, val noteId: String, val depth: Int = 0) : ScreenKey

    @Serializable data class Review(val entryId: String) : ScreenKey

    @Serializable data class NoteEditor(val path: String, val sessionId: Int) : ScreenKey

    @Serializable data object Trash : ScreenKey

    @Serializable data object Search : ScreenKey

    @Serializable data class Form(val kind: String) : ScreenKey

    @Serializable data object Capture : ScreenKey

    @Serializable data object NewVault : ScreenKey
}
