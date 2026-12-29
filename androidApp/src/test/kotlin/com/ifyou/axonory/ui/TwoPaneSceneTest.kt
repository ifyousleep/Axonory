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
        fun stack(active: ScreenKey) = buildBackStack(true, "Forest", active, card, sourceFile = file)
        assertEquals(listOf(ScreenKey.Home, file, card), stack(card))
        assertEquals(listOf(ScreenKey.Home, file, card, form), stack(form))
    }

    @Test fun backStackPreservesProjectLayerBeneathEditorAndForms() {
        assertEquals(
            listOf(ScreenKey.Home),
            buildBackStack(projectOpen = false, projectName = null, active = ScreenKey.Home),
        )
        assertEquals(
            listOf(ScreenKey.Home, ScreenKey.Project("Forest"), ScreenKey.NoteEditor("Forest/Plan.md", 3)),
            buildBackStack(
                projectOpen = true,
                projectName = "Forest",
                active = ScreenKey.NoteEditor("Forest/Plan.md", 3),
            ),
        )
        assertEquals(
            listOf(ScreenKey.Home, ScreenKey.NoteEditor("Forest/Plan.md", 3)),
            buildBackStack(
                projectOpen = false,
                projectName = null,
                active = ScreenKey.NoteEditor("Forest/Plan.md", 3),
            ),
        )
        assertEquals(
            listOf(ScreenKey.Home, ScreenKey.Project("Forest")),
            buildBackStack(
                projectOpen = true,
                projectName = "Forest",
                active = ScreenKey.Project("Forest"),
            ),
        )
        assertEquals(
            listOf(ScreenKey.Home, ScreenKey.Project("Forest"), ScreenKey.TaskCard("Forest", "t1")),
            buildBackStack(
                projectOpen = true,
                projectName = "Forest",
                active = ScreenKey.TaskCard("Forest", "t1"),
                taskCard = ScreenKey.TaskCard("Forest", "t1"),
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
                active = ScreenKey.NoteEditor("Forest/Task.md", 1),
                taskCard = ScreenKey.TaskCard("Forest", "t1"),
            ),
        )
        assertEquals(
            listOf(ScreenKey.Home, ScreenKey.Project("Forest"), ScreenKey.NoteEditor("Forest/Note.md", 2)),
            buildBackStack(
                projectOpen = true,
                projectName = "Forest",
                active = ScreenKey.NoteEditor("Forest/Note.md", 2),
                taskCard = null,
            ),
        )
    }

    @Test fun whatLinksHaveOpenedLiesOnTheirCards() {
        val first = ScreenKey.TaskCard("Forest", "t1", 0)
        val second = ScreenKey.TaskCard("Garden", "t2", 1)
        // The same card again is another page.
        val again = ScreenKey.TaskCard("Forest", "t1", 2)
        val note = ScreenKey.NoteEditor("Reading.md", 5)
        val base = listOf(ScreenKey.Home, ScreenKey.Project("Forest"), first, second)
        assertEquals(base + again, buildBackStack(true, "Forest", again, again, trail = listOf(first, second)))
        assertEquals(base + note, buildBackStack(true, "Forest", note, openNote = note, trail = listOf(first, second)))
        assertEquals(
            base + ScreenKey.Review("e1"),
            buildBackStack(true, "Forest", ScreenKey.Review("e1"), trail = listOf(first, second), reviewEntryId = "e1"),
        )
    }

    @Test fun backStackPreservesReviewBeneathNoteEditor() {
        val note = ScreenKey.NoteEditor("Inbox/entry.md", 4)
        assertEquals(
            listOf(ScreenKey.Home, ScreenKey.Review("e1"), note),
            buildBackStack(
                projectOpen = false,
                projectName = null,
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
                active = form,
                openNote = note,
            ),
        )
        assertEquals(
            listOf(ScreenKey.Home, note, form),
            buildBackStack(
                projectOpen = false,
                projectName = null,
                active = form,
                openNote = note,
            ),
        )
    }
}
