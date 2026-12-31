package com.ifyou.axonory.ui

import android.os.Bundle
import com.ifyou.axonory.window.Pick
import com.ifyou.axonory.window.Place
import com.ifyou.axonory.window.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WindowSnapshotTest {
    @Test fun everyPlaceComesBack() {
        val file = Place(Route.Folder("Лес"), Pick.Note("Лес/План.md"))
        for (place in listOf(
            Place(
                Route.Inbox,
            ),
            Place(Route.Inbox, Pick.Card("a"), source = true), Place(Route.Problems), Place(Route.Projects), Place(Route.Loose),
            Place(Route.Project("Сад"), Pick.Card("a"), from = file), Place(Route.Notes("Сад"), Pick.Card("a"), source = true),
            Place(
                Route.Folder(""),
            ),
            file, Place(Route.Folder(""), Pick.Note("Б.md"), from = file.copy(page = true)), Place(Route.Trash, from = file),
            Place(Route.Folder("Лес"), from = Place(Route.Vault, from = Place(Route.Projects))),
        )) {
            val saved = WindowSnapshot("vault", place, "Лес", setOf("Сад"), true, 1, 2, 3)
            assertEquals(saved, WindowSnapshot.from(saved.bundle()))
            val edited = saved.copy(edited = true)
            assertEquals(edited, WindowSnapshot.from(edited.bundle()))
        }
        assertNull(WindowSnapshot.from(WindowSnapshot(null, null).bundle()))
    }

    /** What the version before the shared stores has left. */
    @Test fun olderPlaceIsLeftOut() {
        assertNull(WindowSnapshot.from(null))
        assertNull(
            WindowSnapshot.from(
                Bundle().apply {
                    putString("vault", "a")
                    putString("section", "FILES")
                    putString("folder", "Лес")
                    putString("note", "Лес/План.md")
                    putIntArray("position", intArrayOf(1, 2, 3))
                },
            ),
        )
    }
}
