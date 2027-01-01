package com.ifyou.axonory.ui

import androidx.navigation3.runtime.NavEntry
import com.ifyou.axonory.window.Pick
import com.ifyou.axonory.window.Place
import com.ifyou.axonory.window.ProjectFolder
import com.ifyou.axonory.window.Route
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

    /** Every open folder of a project is a page of its own, under its notes and forms too. */
    @Test fun foldersOfAProjectLieOnItsList() {
        val outer = ScreenKey.Project("Forest", folder = "Forest/Design")
        val inner = ScreenKey.Project("Forest", folder = "Forest/Design/Colors")
        val base = listOf(ScreenKey.Home, ScreenKey.Project("Forest"), outer, inner)
        val note = ScreenKey.NoteEditor("Forest/Design/Colors/Moss.md", 2)
        val form = ScreenKey.Form("folder")
        val open = listOf("Forest/Design", "Forest/Design/Colors")
        assertEquals(base, buildBackStack(true, "Forest", inner, projectFolders = open))
        assertEquals(base + note, buildBackStack(true, "Forest", note, openNote = note, projectFolders = open))
        assertEquals(base + form, buildBackStack(true, "Forest", form, projectFolders = open))
        assertEquals(base.dropLast(1), buildBackStack(true, "Forest", outer, projectFolders = open.take(1)))
        // The trash was opened above the folder and returns to it.
        val from = Place(Route.Notes("Forest", ProjectFolder("Forest/Design/Colors", "Forest/Design")))
        assertEquals(base + ScreenKey.Trash, buildBackStack(false, null, ScreenKey.Trash, returnFrom = from))

        val search = ScreenKey.Search(4)
        fun found(folder: String?) = ScreenKey.Project("Forest", 4, folder)
        assertEquals(
            listOf(ScreenKey.Home, search, found(null)) + open.map(::found),
            buildSearchResultStack(listOf(ScreenKey.Home), search, true, "Forest", found(open.last()), projectFolders = open),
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

    /** A back step may only take the last page away. Any other change would look like a step forward. */
    @Test fun pagesKeepTheirKeysOnTheWholeWayBack() {
        val first = Place(Route.Folder(""), Pick.Note("А.md"))
        val card = Place(Route.Project("Forest"), Pick.Card("t1"))
        val second = Place(Route.Loose, Pick.Card("n1"), source = true)
        val names = mapOf("n1" to "Б.md")
        fun keys(trail: List<Place>, opened: Int) = trailKeys(trail, opened, path = names::get).map { it.first }
        val top = ScreenKey.NoteEditor("В.md", 5)
        val full = buildBackStack(false, null, top, openNote = top, trail = keys(listOf(first, card, second), 5))
        assertEquals(
            listOf(
                ScreenKey.Home,
                ScreenKey.NoteEditor("А.md", 7),
                ScreenKey.TaskCard("Forest", "t1", 1),
                ScreenKey.NoteEditor("Б.md", 6),
                top,
            ),
            full,
        )
        // Every note that opens again takes the next session, and a card closes the note above it.
        val back = ScreenKey.NoteEditor("Б.md", 6)
        assertEquals(full.dropLast(1), buildBackStack(false, null, back, openNote = back, trail = keys(listOf(first, card), 6)))
        val task = ScreenKey.TaskCard("Forest", "t1", 1)
        assertEquals(full.dropLast(2), buildBackStack(false, null, task, task, trail = keys(listOf(first), 6)))
        val start = ScreenKey.NoteEditor("А.md", 7)
        assertEquals(full.dropLast(3), buildBackStack(false, null, start, openNote = start, trail = keys(emptyList(), 7)))
        // A note that is gone has no page to return to.
        assertEquals(emptyList<ScreenKey>(), trailKeys(listOf(second), 5) { null })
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

    @Test fun backStackPreservesOriginProjectUnderDifferentProjectAndOverlays() {
        val origin = Place(Route.Project("Garden"))
        assertEquals(
            listOf(ScreenKey.Home, ScreenKey.Project("Garden"), ScreenKey.Project("Forest")),
            buildBackStack(
                projectOpen = true,
                projectName = "Forest",
                active = ScreenKey.Project("Forest"),
                returnFrom = origin,
            ),
        )
        assertEquals(
            listOf(ScreenKey.Home, ScreenKey.Project("Garden"), ScreenKey.Project("Forest"), ScreenKey.Search(1)),
            buildBackStack(
                projectOpen = true,
                projectName = "Forest",
                active = ScreenKey.Search(1),
                returnFrom = origin,
            ),
        )
    }

    @Test fun searchResultStackKeepsSearchAndDropsToolPages() {
        val search = ScreenKey.Search(2)
        val origin = listOf(ScreenKey.Home, ScreenKey.Project("Garden"), ScreenKey.Tool(com.ifyou.axonory.ui.vault.VaultPage.SETTINGS))
        val opened = ScreenKey.Project("Forest", 2)
        assertEquals(
            listOf(ScreenKey.Home, ScreenKey.Project("Garden"), search, opened),
            buildSearchResultStack(origin, search, openedProject = true, projectName = "Forest", active = opened),
        )
        val card = ScreenKey.TaskCard("Forest", "t1", searchSession = 2)
        assertEquals(
            listOf(ScreenKey.Home, ScreenKey.Project("Garden"), search, opened, card),
            buildSearchResultStack(origin, search, openedProject = true, projectName = "Forest", active = card, taskCard = card),
        )
    }
}
