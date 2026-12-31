package com.ifyou.axonory.window

import com.ifyou.axonory.contract.Disk
import com.ifyou.axonory.contract.Shelf
import com.ifyou.axonory.contract.TestWindow
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.notes.FolderBatch
import com.ifyou.axonory.notes.Notes
import com.ifyou.axonory.notes.VaultResult
import com.ifyou.axonory.presentation.Attempt
import com.ifyou.axonory.storage.FileValue
import com.ifyou.axonory.storage.ImportSource
import com.ifyou.axonory.storage.WorkingVault
import com.ifyou.axonory.vault.Item
import com.ifyou.axonory.views.BoardResult
import com.ifyou.axonory.workflow.AssignProject
import com.ifyou.axonory.workflow.ChangeStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WindowStoreTest {
    private val garden = Route.Project("Сад")
    private fun window(columns: Boolean = false) = TestWindow(columns).apply {
        project("Сад")
        enter()
    }

    @Test fun cardFileAndBack() {
        val window = window()
        val task = window.task("Полив", "Сад")
        window.go(garden, Pick.Card(task.noteId))
        assertEquals("текст Полив", window.state.details!!.text) // the title stands above it
        assertNull(window.desk.document)
        window.send(WindowIntent.Flip)
        assertEquals("Полив.md", window.desk.document?.id?.path)
        assertTrue(window.place!!.source)
        window.back()
        assertNull(window.desk.document)
        assertEquals(Place(garden, Pick.Card(task.noteId)), window.place)
        window.back()
        window.back()
        assertEquals(Place(Route.Projects), window.place)
        window.back()
        assertEquals(Place(Route.Inbox), window.place)
    }

    @Test fun cardOpenedFromItsFileReturnsThere() {
        val window = window()
        val task = window.task("Полив", "Сад")
        window.go(Route.Folder(""), Pick.Note("Полив.md"))
        window.go(garden, Pick.Card(task.noteId), from = window.place)
        assertNull(window.desk.document)
        assertNotNull(window.state.details)
        window.back()
        assertEquals("Полив.md", window.desk.document?.id?.path)
        assertEquals(Place(Route.Folder(""), Pick.Note("Полив.md"), from = Place(Route.Inbox)), window.place)
    }

    @Test fun fileOpensInsideTheListThatHasIt() {
        val window = window()
        val note = window.note("Лес/Тропа.md", "---\nproject: Сад\n---\nтропа")
        window.go(Route.Notes("Сад"))
        window.send(WindowIntent.Open("Лес/Тропа.md"))
        assertEquals(Place(Route.Notes("Сад"), Pick.Card(note.noteId), source = true), window.place)
        window.back()
        assertEquals(note.noteId, window.state.origin)
        assertEquals(setOf("Сад"), window.state.atNotes)
        window.go(Route.Inbox)
        window.send(WindowIntent.Open("Лес/Тропа.md"))
        assertEquals(Place(Route.Folder("Лес"), Pick.Note("Лес/Тропа.md"), from = Place(Route.Inbox)), window.place)
        window.back()
        assertEquals("Тропа.md", window.state.origin)
        window.back()
        assertEquals("Лес", window.state.origin)
    }

    /** The lists of a project were read together. */
    @Test fun anotherListOfTheSameProjectComesAtOnce() {
        val window = window()
        window.go(garden)
        window.store.accept(WindowIntent.Go(Place(Route.Notes("Сад")), null))
        assertFalse(window.desk.busy)
        assertEquals(Place(Route.Notes("Сад")), window.place)
        // The same list again is read again.
        window.store.accept(WindowIntent.Go(Place(Route.Notes("Сад")), null))
        assertTrue(window.desk.busy)
        window.desk.settle()
        assertEquals(setOf("Сад"), window.state.atNotes)
    }

    @Test fun placeSurvivesARestart() {
        for (columns in listOf(false, true)) {
            val window = window(columns)
            val task = window.task("Полив", "Сад")
            window.note("Лес/Тропа.md", "тропа")
            window.go(Route.Folder("Лес"), Pick.Note("Лес/Тропа.md"))
            assertEquals("Лес/Тропа.md", window.restart().desk.document?.id?.path)
            window.go(garden, Pick.Card(task.noteId), source = true)
            window.desk.draft = "не сохранено"
            window.go(Route.Inbox)
            window.go(garden, Pick.Card(task.noteId), source = true)
            val next = window.restart()
            assertEquals(window.place, next.place)
            assertEquals("не сохранено", next.desk.draft)
            assertEquals("Лес", next.state.folder)
        }
    }

    @Test fun filesKeepTheEntryListWhenTheSavedFolderIsGone() {
        val window = window()
        val projects = Place(Route.Projects)
        window.enter(Place(Route.Folder("нет"), from = projects))
        assertEquals(Route.Folder(""), window.place?.route)
        window.back()
        assertEquals(projects, window.place)
    }

    @Test fun filesAreaOpensLastFolderAndPreservesOrigin() {
        val window = window()
        window.send(WindowIntent.Turn(Area.FILES))
        assertEquals(Place(Route.Folder(""), from = Place(Route.Inbox)), window.place)
        window.go(Route.Folder("Лес"))
        window.back()
        assertEquals(Place(Route.Folder(""), from = Place(Route.Inbox)), window.place)
        window.back()
        assertEquals(Place(Route.Inbox), window.place)
        window.go(Route.Projects)
        window.send(WindowIntent.Turn(Area.FILES))
        assertEquals(Place(Route.Folder(""), from = Place(Route.Projects)), window.place)
        // From a card nothing says which list a folder should return to.
        window.go(garden)
        window.go(Route.Folder("Лес"))
        assertNull(window.place?.from)
    }

    private fun TestWindow.names(folder: String) = state.folders[folder]?.items?.map { it.name }?.sorted()

    /** The gesture back shows the folder above before it is opened, whatever has led here. */
    @Test fun theFoldersAboveComeWithThePlace() {
        val window = window()
        window.note("Лес/Тропа.md", "тропа")
        window.note("Дом.md", "дом")
        window.send(WindowIntent.Reveal("Лес/Тропа.md"))
        val root = window.names("")
        assertEquals(true, root?.containsAll(listOf("Дом.md", "Лес")))
        assertEquals(listOf("Тропа.md"), window.names("Лес"))
        window.send(WindowIntent.Go(Place(Route.Trash, from = window.place), null))
        assertEquals(root, window.names(""))
        assertEquals(listOf("Тропа.md"), window.names("Лес"))
        val next = window.restart()
        assertEquals(root, next.names(""))
        next.go(Route.Inbox)
        assertEquals(emptyMap(), next.state.folders)
    }

    @Test fun theFoldersAboveFollowEditsFromOutside() {
        val window = window()
        window.note("Лес/Тропа.md", "тропа")
        window.go(Route.Folder(""))
        window.go(Route.Folder("Лес"))
        window.vault.create("Дом.md", "дом")
        window.send(WindowIntent.Look(returned = true))
        assertEquals(true, window.names("")?.contains("Дом.md"))
    }

    /** An open text is left alone by such an edit, so the way back from it reads the folders again. */
    @Test fun theFoldersAboveAreReadAgainAfterANote() {
        val window = window()
        window.note("Лес/Тропа.md", "тропа")
        window.go(Route.Folder("Лес"))
        window.send(WindowIntent.Go(Place(Route.Folder("Лес"), Pick.Note("Лес/Тропа.md"), from = window.place?.from), null))
        window.vault.create("Дом.md", "дом")
        window.send(WindowIntent.Look(returned = true))
        window.back()
        assertEquals("Лес", window.state.folder)
        assertEquals(true, window.names("")?.contains("Дом.md"))
    }

    /** With columns there is a tree instead. */
    @Test fun aWindowWithColumnsKeepsNoFoldersAbove() {
        val window = window(columns = true)
        window.note("Лес/Тропа.md", "тропа")
        window.go(Route.Folder("Лес"))
        assertEquals(emptyMap(), window.state.folders)
    }

    @Test fun placeThatIsGoneIsLeftOut() {
        val window = window(columns = true)
        val task = window.task("Полив", "Сад")
        fun after(place: Place) = TestWindow(true, Shelf(window.disk)).also { it.enter(place) }.place
        assertEquals(Place(garden, Pick.Card(task.noteId)), after(Place(garden, Pick.Card(task.noteId))))
        assertEquals(Place(garden), after(Place(garden, Pick.Card("нет"))))
        assertEquals(Place(Route.Inbox), after(Place(Route.Project("нет"))))
        assertEquals(Place(Route.Folder("")), after(Place(Route.Folder("нет"), Pick.Note("нет/а.md"))))
    }

    @Test fun commandMovesTheWindowOnlyWhenItIsConfirmed() {
        val window = window(columns = true)
        val target = window.project("Дом")
        val (first, second) = listOf("Полив", "Сорняки").map { window.task(it, "Сад") }
        window.go(garden, Pick.Card(first.noteId))
        val away = Place(garden, Pick.Card(second.noteId))
        window.disk.full = true
        window.run(AssignProject(first, target), away)
        assertEquals(first.noteId, window.place?.card)
        assertIs<WindowLabel.Refused>(window.labels.last())
        window.disk.full = false
        window.run(AssignProject(first, target), away)
        assertEquals(away, window.place)
        assertNotNull(window.state.details)
        assertEquals("Дом", window.board.note(first.noteId)?.project)
        window.run(ChangeStatus(second, TaskStatus.DONE))
        assertEquals(TaskStatus.DONE, window.state.task?.status)
    }

    @Test fun unwrittenDraftKeepsThePlace() {
        val window = window()
        window.note("а.md", "текст")
        window.go(Route.Folder(""), Pick.Note("а.md"))
        window.desk.draft = "мой"
        window.disk.full = true
        window.back()
        assertEquals(listOf(Attempt.OPEN_FOLDER), window.desk.failures)
        assertEquals("мой", window.desk.draft)
        window.send(WindowIntent.Discard)
        assertNull(window.desk.document)
        assertEquals(Place(Route.Folder(""), from = Place(Route.Inbox)), window.place)
    }

    @Test fun editFromOutsideReachesTheOpenCard() {
        for (columns in listOf(false, true)) {
            val window = window(columns)
            val task = window.task("Полив", "Сад")
            window.go(garden, Pick.Card(task.noteId))
            window.outside(task) { it.replace("текст Полив", "чужой текст").replace("title: Полив", "title: Другое") }
            window.send(WindowIntent.Look(returned = true))
            // The vault asks to look at the file, the window says which one.
            assertNull(window.state.board)
            assertEquals("Полив.md", window.state.failure?.problem?.path)
            window.send(WindowIntent.Open("Полив.md"))
            assertTrue(window.desk.document!!.conflict)
            val around = checkNotNull(window.store.around(window.desk.document!!))
            val outcome = window.desk.document!!.acceptDisk()
            around.read()
            window.send(WindowIntent.Written(outcome, around))
            assertNull(window.state.failure)
            assertEquals("Другое", window.board.note(task.noteId)?.title)
        }
    }

    /** Fields are locked during a step, and the user may be typing in one of them. */
    @Test fun checkIsNotAStepAndLeavesTheMarkedRow() {
        val window = window()
        window.note("Лес/Тропа.md", "тропа")
        window.send(WindowIntent.Reveal("Лес/Тропа.md"))
        window.desk.message = "Готово"
        window.desk.steps.clear()
        window.vault.create("Лес/Ручей.md", "ручей")
        window.send(WindowIntent.Look(returned = true))
        assertEquals(listOf("Ручей.md", "Тропа.md"), window.state.files.items?.map { it.name }?.sorted())
        assertEquals(emptyList(), window.desk.steps)
        assertEquals("Тропа.md", window.state.revealed)
        assertEquals("Тропа.md", window.state.origin)
        assertEquals("Готово", window.desk.message)
    }

    @Test fun lateCheckDoesNotBringThePlaceBack() {
        val window = window()
        window.go(Route.Folder("Лес"))
        window.vault.create("Лес/Ручей.md", "ручей")
        val late = mutableListOf<() -> Unit>().also { window.desk.beside = it }
        window.send(WindowIntent.Look(returned = true))
        window.go(garden)
        late.single()()
        assertEquals(Place(garden), window.place)
    }

    @Test fun textThatNamesAnotherProjectTakesTheWindowAlong() {
        val window = window(columns = true)
        val note = window.note("Гвозди.md", "---\nproject: Ящик\n---\nгвозди")
        window.go(Route.Notes("Ящик"), Pick.Card(note.noteId))
        val source = window.vault.readSource("Гвозди.md").document!!
        val around = checkNotNull(window.store.around(source))
        val outcome = source.save("---\nproject: Сад\n---\nгвозди")
        around.read()
        window.send(WindowIntent.Written(outcome, around))
        assertEquals(Route.Notes("Сад"), window.place?.route)
        assertEquals("Сад", window.state.listed?.project)
    }

    @Test fun moreThanOneStepIsNotTaken() {
        val window = window()
        window.store.accept(WindowIntent.Go(Place(garden), null))
        window.store.accept(WindowIntent.Back)
        window.store.accept(WindowIntent.Go(Place(Route.Loose), null))
        window.desk.settle()
        assertEquals(Place(garden), window.place)
    }

    @Test fun leavingForgetsEverything() {
        val window = window()
        window.go(garden)
        window.send(WindowIntent.Leave)
        assertEquals(WindowState(columns = false).copy(files = window.state.files, branches = window.state.branches), window.state)
        window.go(Route.Inbox)
        assertNull(window.place)
    }

    @Test fun demoShowsOnlyItsFiles() {
        assertNull(WindowState().start(Area.INBOX))
        assertEquals(Place(Route.Folder("")), WindowState().start(Area.FILES))
    }

    @Test fun folderBatchReadsMissingAncestorsOnceAndFallsBackWithoutIt() {
        val (disk, vault) = nestedVault()
        val batchSpy = object : Notes by vault, FolderBatch {
            val listCalls = mutableListOf<String>()
            val batchCalls = mutableListOf<List<String>>()
            override fun list(folder: String): VaultResult = vault.list(folder).also { listCalls += folder }
            override fun listAll(folders: List<String>): Map<String, VaultResult> = vault.listAll(folders).also { batchCalls += folders }
        }
        val window = TestWindow(columns = false, Shelf(disk))
        enterWith(window, vault, batchSpy)
        batchSpy.listCalls.clear()
        batchSpy.batchCalls.clear()
        window.go(Route.Folder("Forest/Stream"))
        assertEquals(listOf("Forest/Stream"), batchSpy.listCalls)
        assertEquals(listOf(listOf("", "Forest")), batchSpy.batchCalls)
        assertEquals(window.state.folders["Forest/Stream"], window.state.files)

        // Fallback when Notes does not implement FolderBatch (e.g. Swift PlainNotes).
        val plainSpy = object : Notes by vault {
            val listCalls = mutableListOf<String>()
            override fun list(folder: String): VaultResult = vault.list(folder).also { listCalls += folder }
        }
        val fallbackWindow = TestWindow(columns = false, Shelf(disk))
        enterWith(fallbackWindow, vault, plainSpy)
        plainSpy.listCalls.clear()
        fallbackWindow.go(Route.Folder("Forest/Stream"))
        assertEquals(listOf("Forest/Stream", "", "Forest"), plainSpy.listCalls)
        assertEquals(fallbackWindow.state.folders["Forest/Stream"], fallbackWindow.state.files)
    }

    @Test fun warmSaveAndCaptureInvalidateOnlyAffectedFolders() {
        val (disk, vault) = nestedVault()
        val spy = object : Notes by vault, FolderBatch {
            val listCalls = mutableListOf<String>()
            val batchCalls = mutableListOf<List<String>>()
            override fun list(folder: String): VaultResult = vault.list(folder).also { listCalls += folder }
            override fun listAll(folders: List<String>): Map<String, VaultResult> = vault.listAll(folders).also { batchCalls += folders }
        }
        val window = TestWindow(columns = false, Shelf(disk))
        enterWith(window, vault, spy)
        window.go(Route.Folder("Forest/Stream"), Pick.Note("Forest/Stream/water.md"))
        spy.listCalls.clear()
        spy.batchCalls.clear()

        val doc = checkNotNull(window.desk.document)
        val around = checkNotNull(window.store.around(doc))
        val saved = doc.save("updated water")
        around.read()
        window.send(WindowIntent.Written(saved, around))
        window.desk.show(Page(saved.document, null), kept = false)
        assertEquals(listOf("Forest/Stream"), spy.listCalls)
        assertEquals(emptyList(), spy.batchCalls)
        assertEquals(window.state.folders["Forest/Stream"], window.state.files)

        // Capture writes Inbox-<id>.md in root "", so only "" is re-read.
        spy.listCalls.clear()
        spy.batchCalls.clear()
        val feature = FeatureWindow(window.store.steps)
        val command = checkNotNull(feature.thought("Quick idea"))
        var captured = false
        feature.capture(command, failed = { error("capture failed") }) { ok, _ -> captured = ok }
        window.desk.settle()
        assertTrue(captured)
        assertEquals(emptyList(), spy.listCalls)
        assertEquals(listOf(listOf("")), spy.batchCalls)
        assertTrue(window.state.folders[""]?.items?.any { it.name.startsWith("Inbox-") } == true)
        assertEquals(window.state.folders["Forest/Stream"], window.state.files)
    }

    @Test fun anExternalChangeInvalidatesOnlyItsCachedAncestorDuringSaveAndCheck() {
        val (disk, vault) = nestedVault()
        val spy = object : Notes by vault, FolderBatch {
            val listCalls = mutableListOf<String>()
            val batchCalls = mutableListOf<List<String>>()
            override fun list(folder: String): VaultResult = vault.list(folder).also { listCalls += folder }
            override fun listAll(folders: List<String>): Map<String, VaultResult> = vault.listAll(folders).also { batchCalls += folders }
        }
        val window = TestWindow(columns = false, Shelf(disk))
        enterWith(window, vault, spy)
        window.go(Route.Folder("Forest/Stream"), Pick.Note("Forest/Stream/water.md"))
        val document = checkNotNull(window.desk.document)
        val other = WorkingVault(disk)
        val root = checkNotNull(other.read("root.md").document)
        assertTrue(root.save("# changed outside").success)
        spy.listCalls.clear()
        spy.batchCalls.clear()

        val around = checkNotNull(window.store.around(document))
        val saved = document.save("updated water")
        around.read()
        window.send(WindowIntent.Written(saved, around))
        window.desk.show(Page(saved.document, null), kept = false)
        assertEquals("changed outside", window.state.folders[""]?.items?.single { it.name == "root.md" }?.heading)
        assertEquals(listOf("Forest/Stream"), spy.listCalls)
        assertEquals(listOf(listOf("")), spy.batchCalls)

        assertTrue(checkNotNull(other.read("Forest/plan.md").document).save("# changed plan").success)
        spy.listCalls.clear()
        spy.batchCalls.clear()
        window.send(WindowIntent.Look(returned = true))
        assertEquals("changed plan", window.state.folders["Forest"]?.items?.single { it.name == "plan.md" }?.heading)
        assertEquals(emptyList(), spy.listCalls)
        assertEquals(listOf(listOf("Forest")), spy.batchCalls)
        assertEquals(saved.document.id, window.desk.document?.id)

        // The capture writes only root, but an indexed change elsewhere must still refresh that preview.
        assertTrue(checkNotNull(other.read("Forest/plan.md").document).save("# changed before capture").success)
        spy.listCalls.clear()
        spy.batchCalls.clear()
        val feature = FeatureWindow(window.store.steps)
        val command = checkNotNull(feature.thought("another thought"))
        feature.capture(command, failed = { error("capture failed") }) { captured, _ -> assertTrue(captured) }
        window.desk.settle()
        assertEquals("changed before capture", window.state.folders["Forest"]?.items?.single { it.name == "plan.md" }?.heading)
        assertEquals(emptyList(), spy.listCalls)
        assertEquals(listOf(listOf("", "Forest")), spy.batchCalls)
    }

    private fun nestedVault(): Pair<Disk, WorkingVault> {
        val disk = Disk()
        val vault = WorkingVault(disk)
        vault.initialize(object : ImportSource {
            override fun legacy(path: String) = FileValue(null)
            override fun childrenAt(folder: String) = when (folder) {
                "" -> listOf(Item("root.md", false), Item("Forest", true))
                "Forest" -> listOf(Item("plan.md", false), Item("Stream", true))
                "Forest/Stream" -> listOf(Item("water.md", false))
                else -> emptyList()
            }
            override fun load(path: String, binary: Boolean) = "body $path"
        })
        return disk to vault
    }

    private fun enterWith(window: TestWindow, vault: WorkingVault, notes: Notes) {
        val browser = object : Browser {
            override val key = vault.identity
            override val label = "vault"
            override val notes = notes
            override val portable = true
        }
        window.send(
            WindowIntent.Enter(object : Door {
                override fun open() = Found(Arrival(browser, vault.store, Place(Route.Inbox), emptyList(), emptySet(), false, null))
                override fun leaving() = Unit
                override fun entered(arrival: Arrival?, lists: BoardResult?) = Unit
                override fun failed() = Unit
            }),
        )
    }
}
