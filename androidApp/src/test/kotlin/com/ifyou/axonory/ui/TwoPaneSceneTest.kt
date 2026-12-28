package com.ifyou.axonory.ui

import androidx.navigation3.runtime.NavEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class TwoPaneSceneTest {
    @Test fun equivalentScenesCompareEqualUntilAnEntryChanges() {
        val list = NavEntry("list") {}
        val detail = NavEntry("detail") {}
        fun scene(entry: NavEntry<String>) = TwoPaneScene("pair", listOf(list), list, entry)

        assertEquals(scene(detail), scene(detail))
        assertEquals(scene(detail).hashCode(), scene(detail).hashCode())
        assertNotEquals(scene(detail), scene(NavEntry("other") {}))
    }

    @Test fun taskOpenedFromFilesReturnsDirectlyToTheFileEvenUnderAForm() {
        val file = ScreenKey.NoteEditor("Forest/Plan.md", 2)
        val card = ScreenKey.TaskCard("Forest", "t1")
        val form = ScreenKey.Form("rename")
        fun stack(active: ScreenKey) = buildBackStack(true, "Forest", false, active, "t1", sourceFile = file)
        assertEquals(listOf(ScreenKey.Home, file, card), stack(card))
        assertEquals(listOf(ScreenKey.Home, file, card, form), stack(form))
    }

    @Test fun backStackPreservesProjectLayerBeneathEditorAndForms() {
        assertEquals(
            listOf(ScreenKey.Home),
            buildBackStack(projectOpen = false, projectName = null, panes = false, active = ScreenKey.Home),
        )
        assertEquals(
            listOf(ScreenKey.Home, ScreenKey.Project("Forest"), ScreenKey.NoteEditor("Forest/Plan.md", 3)),
            buildBackStack(
                projectOpen = true,
                projectName = "Forest",
                panes = false,
                active = ScreenKey.NoteEditor("Forest/Plan.md", 3),
            ),
        )
        assertEquals(
            listOf(ScreenKey.Home, ScreenKey.NoteEditor("Forest/Plan.md", 3)),
            buildBackStack(
                projectOpen = false,
                projectName = null,
                panes = true,
                active = ScreenKey.NoteEditor("Forest/Plan.md", 3),
            ),
        )
        assertEquals(
            listOf(ScreenKey.Home, ScreenKey.Project("Forest")),
            buildBackStack(
                projectOpen = true,
                projectName = "Forest",
                panes = false,
                active = ScreenKey.Project("Forest"),
            ),
        )
        assertEquals(
            listOf(ScreenKey.Home, ScreenKey.Project("Forest"), ScreenKey.TaskCard("Forest", "t1")),
            buildBackStack(
                projectOpen = true,
                projectName = "Forest",
                panes = false,
                active = ScreenKey.TaskCard("Forest", "t1"),
                taskCardId = "t1",
            ),
        )
        assertEquals(
            listOf(
                ScreenKey.Home,
                ScreenKey.Project("Forest"),
                ScreenKey.TaskCard("Forest", "t1"),
                ScreenKey.NoteEditor("Forest/Task.md", 1),
            ),
            buildBackStack(
                projectOpen = true,
                projectName = "Forest",
                panes = false,
                active = ScreenKey.NoteEditor("Forest/Task.md", 1),
                taskCardId = "t1",
            ),
        )
        assertEquals(
            listOf(ScreenKey.Home, ScreenKey.Project("Forest"), ScreenKey.NoteEditor("Forest/Note.md", 2)),
            buildBackStack(
                projectOpen = true,
                projectName = "Forest",
                panes = false,
                active = ScreenKey.NoteEditor("Forest/Note.md", 2),
                taskCardId = null,
            ),
        )
    }

    @Test fun backStackPreservesReviewBeneathNoteEditor() {
        val note = ScreenKey.NoteEditor("Inbox/entry.md", 4)
        assertEquals(
            listOf(ScreenKey.Home, ScreenKey.Review("e1"), note),
            buildBackStack(
                projectOpen = false,
                projectName = null,
                panes = false,
                active = note,
                reviewEntryId = "e1",
                openNote = note,
            ),
        )
    }

    @Test fun backStackPreservesNoteEditorBeneathForm() {
        val note = ScreenKey.NoteEditor("Forest/Plan.md", 3)
        val form = ScreenKey.Form("move")
        assertEquals(
            listOf(ScreenKey.Home, ScreenKey.Project("Forest"), note, form),
            buildBackStack(
                projectOpen = true,
                projectName = "Forest",
                panes = false,
                active = form,
                openNote = note,
            ),
        )
        assertEquals(
            listOf(ScreenKey.Home, note, form),
            buildBackStack(
                projectOpen = false,
                projectName = null,
                panes = true,
                active = form,
                openNote = note,
            ),
        )
    }
}
