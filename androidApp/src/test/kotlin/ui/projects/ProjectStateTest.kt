package com.ifyou.axonory.ui.projects

import com.ifyou.axonory.files.PrivateFiles
import com.ifyou.axonory.files.WorkingBrowser
import com.ifyou.axonory.files.checked
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.sample.Sample
import com.ifyou.axonory.storage.WorkingFiles
import com.ifyou.axonory.storage.WorkingVault
import com.ifyou.axonory.texts.destinationHint
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.views.BoardController
import com.ifyou.axonory.workflow.*
import java.util.UUID
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProjectStateTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var store: WorkingBrowser
    private lateinit var controller: BoardController
    private val vault get() = store.vault

    @Before fun init() {
        store = WorkingBrowser(WorkingVault(PrivateFiles(folder.newFolder(UUID.randomUUID().toString()).canonicalFile)))
        vault.initialize(Sample).checked()
        controller = BoardController(vault.store)
    }

    private fun create(name: String): ProjectChoice {
        val form = NewCard(title = name)
        val result = controller.loadProject(store, name, null, form.command(vault.identity)!!)
        assertTrue(result.confirmed)
        return ProjectChoice(name, result.board!!.destination!!)
    }

    private fun task(project: ProjectChoice, path: String? = null): TaskDetails {
        val form = NewCard(project, "Карта · P1", Priority.LOW, path)
        val result = controller.loadProject(store, project.name, form.id, form.command(vault.identity)!!)
        assertTrue(result.confirmed)
        return result.task!!
    }

    @Test fun defaultsValidationAndStableRetries() {
        val form = NewCard(create("Озеро"), "Собрать рюкзак")
        assertNull(form.command(vault.identity))
        assertEquals("Озеро — Собрать рюкзак.md", form.path)
        val ready = form.copy(priority = Priority.MEDIUM, customPath = "Лес/Рюкзак.md")
        val cmd = ready.command(vault.identity) as CreateTask
        assertEquals(cmd, ready.command(vault.identity))
        assertEquals("Лес/Рюкзак.md", cmd.destination.path)
        assertNull(ready.copy(customPath = "../a.md").command(vault.identity))
        assertNotNull(ready.copy(customPath = "ё".repeat(65) + ".md").pathError(vault.identity, null))
        val long = form.copy(title = "ё".repeat(200), priority = Priority.LOW)
        assertNull(long.pathError(vault.identity, null))
        assertEquals(120, long.path.encodeToByteArray().size)
        assertNotNull(long.command(vault.identity))
        assertNotNull(NewCard(title = "a\u2028b").titleError(null))
        assertNull(NewCard(title = "a/b").command(vault.identity))
        assertNull(NewCard(title = "  ").command(vault.identity))
    }

    @Test fun projectsUseCanonicalNamesAndExistingPaths() {
        create("Озеро")
        val before = controller.show("Лес", null).board!!
        assertTrue(before.hasDescription("ОЗЕРО"))
        assertTrue(before.containsPath("озеро.MD"))
        assertNull(before.destination)
        assertTrue(before.openTasks.isNotEmpty())
        vault.create("other.md", "---\ntype: project\nproject: озеро\n---\n").checked()
        val board = controller.show("Озеро", null).board!!
        assertTrue(board.choices().isEmpty())
        assertNull(board.destination)
        assertNotNull(board.destinationHint)
    }

    @Test fun duplicateTitlesStayIndependentAcrossGroupsAndProjects() {
        val lake = create("Озеро")
        val river = create("Река")
        val first = task(lake).note
        val second = task(lake, "Ещё.md").note
        val other = task(river).note
        val id = first.version.noteId
        val promoted = controller.loadProject(store, lake.name, id, ChangePriority(first.version, Priority.HIGH))
        assertEquals(id, promoted.board!!.openTasks.first().change.expected.noteId)
        val done = controller.loadProject(store, lake.name, id, ChangeStatus(promoted.task!!.note.version, TaskStatus.DONE))
        assertEquals(id, done.board!!.doneTasks.single().change.expected.noteId)
        val reopened = controller.loadProject(store, lake.name, id, ChangeStatus(done.task!!.note.version, TaskStatus.OPEN))
        val moved = controller.loadProject(store, river.name, id, AssignProject(reopened.task!!.note.version, river.description))
        assertEquals(river.name, moved.task!!.note.project)
        assertEquals(first.path, moved.task.note.path)
        assertEquals(2, moved.board!!.openTasks.size)
        val restored = BoardController(vault.store).show(lake.name, null).board!!
        assertEquals(second.version, restored.openTasks.single().change.expected)
        assertEquals(other.version, restored.note(other.version.noteId)!!.version)
    }

    @Test fun staleTaskRefreshesWithoutOverwriting() {
        val note = task(create("Озеро")).note
        assertTrue(store.open(note.path).save("Правки").success)
        val result = controller.loadProject(store, "Озеро", note.version.noteId, ChangeStatus(note.version, TaskStatus.DONE))
        assertFalse(result.confirmed)
        assertEquals("Правки", result.task!!.body)
        assertEquals(TaskStatus.OPEN, result.task.note.status)
    }

    @Test fun sourceDraftLocksCommandsAndDoesNotExposeYaml() {
        val note = task(create("Озеро")).note
        val source = vault.readSource(note.path).checked().document!!
        assertTrue(source.checkpoint(source.body + "Текст"))
        val result = controller.loadProject(store, "Озеро", note.version.noteId)
        assertTrue(result.task!!.locked)
        assertTrue(result.task.body.isEmpty())
    }

    @Test fun interruptedCreationLeadsToThePublishedFile() {
        val disk = PrivateFiles(folder.newFolder(UUID.randomUUID().toString()).canonicalFile)
        var published: String? = null
        val flaky = WorkingBrowser(WorkingVault(object : WorkingFiles by disk {
            override fun put(name: String, expected: String?, value: String?): Status {
                // The Markdown is on disk, the registry commit right after it is refused once.
                if (name == "log" && published?.let { disk.fetch("$it.md").text } != null) {
                    published = null
                    return Status.ACCESS
                }
                return disk.put(name, expected, value)
            }
        }))
        flaky.vault.initialize(Sample).checked()
        val board = BoardController(flaky.vault.store)
        fun send(form: NewCard) = board.loadProject(flaky, form.project?.name ?: form.title, null,
            form.command(flaky.vault.identity)!!).also { result ->
            assertFalse(result.confirmed)
            val note = form.created(result.board)!!
            assertEquals(form.id, note.version.noteId)
            assertTrue(note.path in result.error)
        }

        val lake = NewCard(title = "Озеро")
        assertNull(lake.created(board.show(null, null).board))
        published = lake.id
        val project = send(lake).board!!
        val form = NewCard(ProjectChoice("Озеро", project.destination!!), "Рюкзак", Priority.LOW)
        published = form.id
        send(form)
        // Another path cannot help while the UUID is taken, so the form keeps pointing at the file.
        send(form.copy(customPath = "Другой.md"))
        val opened = board.loadProject(flaky, "Озеро", form.id)
        assertTrue(opened.confirmed)
        assertEquals("Рюкзак", opened.task!!.note.title)
        assertEquals(1, opened.board!!.openTasks.size)
    }

    @Test fun invalidPathAndStaleProjectDoNotCreateTasks() {
        val project = create("Озеро")
        val form = NewCard(project, "Палатка", Priority.HIGH, "Нет/Файл.md")
        assertFalse(controller.loadProject(store, project.name, null, form.command(vault.identity)!!).confirmed)
        assertTrue(store.open(project.description.address.path).save("Изменения").success)
        val result = controller.loadProject(store, project.name, null, form.copy(customPath = null).command(vault.identity)!!)
        assertFalse(result.confirmed)
        assertTrue(result.board!!.openTasks.isEmpty())
    }
}
