package com.ifyou.axonory.workflow

import com.ifyou.axonory.contract.MemoryStore
import com.ifyou.axonory.contract.StoreContract
import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.knowledge.Property
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.knowledge.cards
import com.ifyou.axonory.knowledge.knowledgeIndex
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Reason
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.views.Backlog
import com.ifyou.axonory.views.BoardController
import com.ifyou.axonory.views.BoardReply
import com.ifyou.axonory.views.BoardResult
import com.ifyou.axonory.views.InboxRow
import com.ifyou.axonory.views.Obstacle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The rules of the commands on their own. The same commands on real files are tested together with the vault. */
class ScenarioTest {
    private val store = MemoryStore()
    private val ws = Workspace(store)
    private fun path(name: String) = Paths.document(store.identity, name)!!
    private fun project(name: String) = ws.execute(CreateProject(path("$name.md"), name)).saved!!
    private fun task(project: Version, title: String) = ws.execute(CreateTask(path("$title.md"), project, title, Priority.MEDIUM)).saved!!
    private fun note(id: String) = store.notes.getValue(id)

    @Test fun creationCannotBypassValidationThroughCopies() {
        val task = NewNote.Task("Title", "Project", Priority.HIGH)
        assertFailsWith<IllegalArgumentException> { task.copy(title = " ") }
        assertFailsWith<IllegalArgumentException> { task.copy(project = "../other") }
        assertFailsWith<IllegalArgumentException> { NewNote.Filed("a\nb", "P") }
        assertFailsWith<IllegalArgumentException> { NewNote.Project(" P") }
        assertFailsWith<IllegalArgumentException> { NewNote.Thought("\n") }
    }

    @Test fun memoryKeepsTheContract() = StoreContract.verify { store }

    @Test fun thoughtBecomesTaskAndIsDone() {
        val home = project("Дом")
        val thought = Capture(store.identity, "Купить лампу")
        val saved = ws.execute(thought).saved!!
        assertEquals("Inbox-${thought.noteId}.md", saved.address.path)
        assertEquals("Купить лампу", Backlog(ws.index!!, null).inbox.single().text)

        val filed = ws.execute(Triage(saved, home, Classification.TASK, "Лампа", Priority.HIGH)).saved!!
        val board = Backlog(ws.index!!, "Дом")
        assertTrue(board.inbox.isEmpty())
        val result = ws.execute(board.openTasks.single().change)
        assertEquals(TaskStatus.OPEN, result.event!!.previous)
        assertEquals(filed.noteId, result.event.saved.noteId)
        assertEquals(TaskStatus.DONE, note(filed.noteId).status)
    }

    @Test fun unreadableTrashNeverDoublesAProject() {
        val home = project("Дом")
        ws.execute(Delete(home))
        val item = ws.trash().items!!.single().version
        project("Дом")
        store.refuse = { path -> Status.ACCESS.takeIf { path == MemoryStore.BIN } }
        assertEquals(RemovalOutcome.NamesUnread, ws.execute(Restore(item)).outcome)
        store.refuse = { null }
        assertIs<RemovalOutcome.ProjectExists>(ws.execute(Restore(item)).outcome)
        assertEquals(1, store.notes.size)
    }

    @Test fun cardChangesAgainAfterAFailure() {
        val task = task(project("Дом"), "Лампа")
        store.refuse = { path -> Status.ACCESS.takeIf { path == "Лампа.md" } }
        assertEquals(Status.ACCESS, ws.execute(ChangeStatus(task, TaskStatus.DONE)).status)
        store.refuse = { Status.ACCESS }
        assertEquals(Status.ACCESS, ws.execute(ChangePriority(task, Priority.HIGH)).status)
        store.refuse = { null }
        val saved = ws.execute(ChangePriority(task, Priority.HIGH)).saved!!
        assertEquals(Status.OK, ws.execute(ChangeStatus(saved, TaskStatus.DONE)).status)
    }

    @Test fun confirmedThoughtFreesItsKey() {
        val board = BoardController(store)
        val first = board.capture("мысль")
        assertEquals(first, board.capture("мысль"))
        assertTrue(board.show(null, first).captured)
        assertNotEquals(first.noteId, board.capture("мысль").noteId)
    }

    @Test fun boardControllerStoresAndClearsThoughtDraft() {
        val board = BoardController(store)
        assertEquals(null, board.thoughtDraft())
        assertTrue(board.keepThoughtDraft("черновик мысли"))
        assertEquals(ThoughtDraft("черновик мысли"), board.thoughtDraft())
        assertTrue(board.keepThoughtDraft("   "))
        assertEquals(null, board.thoughtDraft())
        val cmd = board.capture("снова")
        assertTrue(board.keepThoughtDraft(cmd))
        assertEquals(ThoughtDraft("снова", cmd.noteId), board.thoughtDraft())
        assertTrue(board.keepThoughtDraft("снова"))
        assertEquals(ThoughtDraft("снова", cmd.noteId), board.thoughtDraft())
        assertTrue(board.keepThoughtDraft("изменена"))
        assertEquals(ThoughtDraft("изменена", null), board.thoughtDraft())
        assertTrue(board.keepThoughtDraft(cmd))
        store.create(cmd.noteId, "Inbox-${cmd.noteId}.md", NewNote.Thought(cmd.text))
        assertEquals(null, board.thoughtDraft())
    }

    @Test fun triageWithoutAChoiceKeepsThePriorityOfTheEntry() {
        val home = project("Дом")
        val plain = ws.execute(Capture(store.identity, "Купить лампу")).saved!!
        assertFalse(InboxRow(note(plain.noteId)).keepsPriority)
        val urgent = note(plain.noteId).run {
            KnowledgeNote(version, properties + ("priority" to Property.Scalar("P1")), invalidHeader, links, inboxPreview, lead)
        }
        store.notes[plain.noteId] = urgent
        assertTrue(InboxRow(urgent).keepsPriority)
        // The index of the first workspace has been read before the edit.
        val saved = Workspace(store).execute(Triage(plain, home, Classification.TASK, "Лампа")).saved!!
        assertEquals(Priority.HIGH, note(saved.noteId).priority)
    }

    @Test fun filedThoughtGetsAReadableNameAndKeepsItsId() {
        val home = project("Дом")
        val saved = ws.execute(Capture(store.identity, "Купить лампу\nи провод")).saved!!
        assertEquals("Купить лампу", note(saved.noteId).heading)
        val filing = Triage(saved, home, Classification.NOTE, "Лампа", path = "Лампа.md")
        for (bad in listOf("Лампа", "../Лампа.md", "Лампа .md", "")) {
            assertEquals(Status.FAILED, ws.execute(filing.copy(path = bad)).status, bad)
        }
        assertEquals(saved, note(saved.noteId).version)

        // A taken name leaves the thought in the Inbox under its old one, and the board tells why.
        val refused = BoardController(store).show("Дом", filing.copy(path = "дом.md"))
        assertEquals(BoardReply.REFUSED, refused.reply)
        assertEquals(Reason.PATH_TAKEN, refused.refusal?.reason)
        assertEquals(saved, refused.board!!.inbox.single().expected)

        // Stopped halfway, the thought has its name already and the same choice can be sent again.
        store.refuse = { if (it == "Лампа.md" && note(saved.noteId).path == it) Status.ACCESS else null }
        assertEquals(Status.ACCESS, ws.execute(filing).status)
        val half = note(saved.noteId)
        assertTrue(half.path == "Лампа.md" && half.inboxPreview != null)
        store.refuse = { null }
        assertEquals(Status.CONFLICT, ws.execute(filing).status)
        val filed = ws.execute(filing.copy(expected = half.version)).saved!!
        assertEquals("Лампа.md" to saved.noteId, filed.address.path to filed.noteId)
        assertEquals("Лампа" to null, note(filed.noteId).let { it.title to it.inboxPreview })
    }

    @Test fun filedThoughtGoesBackToTheInbox() {
        val home = project("Дом")
        for (kind in Classification.entries) {
            val saved = ws.execute(Capture(store.identity, "Купить лампу")).saved!!
            val before = note(saved.noteId)
            val filing = Triage(saved, home, kind, "Лампа", Priority.HIGH.takeIf { kind == Classification.TASK }, "Лампа.md")
            val filed = ws.execute(filing).saved!!
            val undo = UndoTriage(filed, saved.address.path)
            for (bad in listOf("Лампа", "../Лампа.md", "")) assertEquals(Status.FAILED, ws.execute(undo.copy(path = bad)).status, bad)

            // A taken name and a refused write change nothing, and the same command works later.
            val refused = BoardController(store).show("Дом", undo.copy(path = "дом.md"))
            assertEquals(BoardReply.REFUSED to Reason.PATH_TAKEN, refused.reply to refused.refusal?.reason)
            store.refuse = { if (it == "Лампа.md") Status.ACCESS else null }
            assertEquals(Status.ACCESS, ws.execute(undo).status)
            store.refuse = { null }
            assertEquals(filed, note(filed.noteId).version)

            val back = ws.execute(undo).saved!!
            assertEquals(before.copy(version = back), note(saved.noteId))
            assertEquals(saved.address, back.address)
            assertEquals(Status.CONFLICT, ws.execute(undo).status)
            assertEquals(Status.FAILED, ws.execute(undo.copy(expected = back)).status)
            assertEquals(home, note(home.noteId).version)
            assertNotNull(ws.execute(filing.copy(expected = back, path = "Лампа $kind.md")).saved)
        }
    }

    @Test fun thoughtIsBackEvenIfItsNameIsNot() {
        val home = project("Дом")
        val saved = ws.execute(Capture(store.identity, "Купить лампу")).saved!!
        val filed = ws.execute(Triage(saved, home, Classification.NOTE, "Лампа", path = "Лампа.md")).saved!!
        store.refuse = { if (it == saved.address.path) Status.ACCESS else null }
        val result = ws.execute(UndoTriage(filed, saved.address.path))
        assertEquals(Status.OK, result.status)
        val back = ws.index!!.get(saved.noteId)!!
        assertEquals(result.saved, back.version)
        assertEquals("Лампа.md" to "Купить лампу", back.path to back.inboxPreview)
    }

    /** Whatever was done to the note after its filing is newer than the wish to take the filing back. */
    @Test fun changedNoteIsNotTakenBack() {
        val home = project("Дом")
        val saved = ws.execute(Capture(store.identity, "Купить лампу")).saved!!
        val filed = ws.execute(Triage(saved, home, Classification.TASK, "Лампа")).saved!!
        val done = ws.execute(ChangeStatus(filed, TaskStatus.DONE)).event!!.saved
        assertEquals(Status.CONFLICT, ws.execute(UndoTriage(filed, saved.address.path)).status)
        assertEquals(Status.FAILED, ws.execute(UndoTriage(done, saved.address.path)).status)
        assertEquals(done, note(saved.noteId).version)
        ws.execute(Delete(done))
        assertEquals(Status.CONFLICT, ws.execute(UndoTriage(done, saved.address.path)).status)
    }

    private fun import(id: String, path: String, vararg fields: Pair<String, Property>) {
        store.notes[id] =
            KnowledgeNote(Version(path(path), id, "1"), mapOf(*fields), false, emptyList(), lead = path.substringAfterLast('/').dropLast(3))
    }
    private fun text(value: String) = Property.Scalar(value)

    @Test fun everyNoteHasOnePlace() {
        val home = project("Дом")
        task(home, "Полка")
        val saved = ws.execute(CreateNote(path("Рецепт.md"), home, "Рецепт")).saved!!
        val thought = ws.execute(Capture(store.identity, "Мысль")).saved!!
        import("a", "Кухня/Хлеб.md", "project" to text("Дом"), "tags" to Property.Sequence(listOf("еда", "печь")))
        import("b", "Кухня/Борщ.md", "project" to text("Дом"), "type" to text("рецепт"), "tags" to text("еда"))
        import("c", "Архив/Поход.md", "project" to text("Архив"))
        import("d", "Лук.md")
        import("e", "Чеснок.md", "project" to Property.Sequence(listOf("Дом", "Сад")))
        assertEquals(Status.OK, ws.rebuild())

        val board = Backlog(ws.index!!, "Дом")
        assertEquals(listOf("Архив", "Дом"), board.projects)
        assertEquals(setOf("a", "b", saved.noteId), board.filed(null).map { it.version.noteId }.toSet())
        assertEquals(board.filed(null).map { it.heading!!.lowercase() }.sorted(), board.filed(null).map { it.heading!!.lowercase() })
        assertEquals(listOf("a"), board.filed("печь").map { it.version.noteId })
        assertEquals(listOf("b", "a"), board.filedIn("Кухня").map { it.version.noteId })
        assertEquals(listOf("еда", "печь"), board.tags)
        assertEquals(1 to 3, board.extent("Дом").let { it.open to it.notes })
        assertEquals(0 to 1, board.extent("Архив").let { it.open to it.notes })
        assertEquals(listOf("d", "e"), board.loose.map { it.version.noteId })
        assertEquals(listOf(thought), board.inbox.map { it.expected })
        assertEquals(Obstacle.NO_DESCRIPTION, Backlog(ws.index!!, "Архив").obstacle)
        val shown = board.projects.flatMap { name ->
            Backlog(ws.index!!, name).let { b ->
                b.filed(null).map { it.version.noteId } + (b.openTasks + b.doneTasks).map { it.change.expected.noteId }
            }
        } +
            board.loose.map { it.version.noteId } + board.inbox.map { it.expected.noteId } + board.projectNotes.map { it.version.noteId }
        assertEquals(store.notes.keys.sorted(), shown.sorted())
    }

    @Test fun noteGetsAProjectOnlyByCommand() {
        val home = project("Дом")
        val garden = project("Сад")
        import("a", "Лук.md")
        import("b", "Чеснок.md", "project" to Property.Sequence(listOf("Дом", "Сад")))
        val thought = ws.execute(Capture(store.identity, "Мысль")).saved!!
        val first = ws.execute(AssignProject(note("a").version, home)).saved!!
        assertEquals("Дом", note("a").project)
        assertEquals(Status.FAILED, ws.execute(AssignProject(first, home)).status)
        assertEquals("Лук.md", ws.execute(AssignProject(first, garden)).saved!!.address.path)
        assertEquals(Status.CONFLICT, ws.execute(AssignProject(first, home)).status)
        for (other in listOf(note("b").version, thought, garden)) {
            assertEquals(Status.FAILED, ws.execute(AssignProject(other, home)).status)
            assertEquals(other, note(other.noteId).version)
        }
        assertEquals(Status.FAILED, ws.execute(ChangePriority(note("a").version, Priority.HIGH)).status)
        assertEquals(Status.FAILED, ws.execute(CreateNote(path("Б.md"), home, " ")).status)
        assertEquals(Status.CONFLICT, ws.execute(CreateNote(path("лук.md"), home, "Б")).status)
    }

    @Test fun staleVersionsAndRepeatedKeysAreRefused() {
        val home = project("Дом")
        val create = CreateTask(path("Полка.md"), home, "Полка", Priority.LOW)
        val old = ws.execute(create).saved!!
        assertEquals(Status.CONFLICT, ws.execute(create).status)
        assertEquals(Status.CONFLICT, ws.execute(create.copy(noteId = "other")).status)
        assertEquals(Status.OK, ws.rebuild())
        assertNotNull(ws.execute(ChangePriority(old, Priority.HIGH)).saved)
        assertEquals(Status.CONFLICT, ws.execute(ChangePriority(old, Priority.MEDIUM)).status)
        assertEquals(Status.CONFLICT, ws.execute(CreateProject(path("дом 2.md"), "ДОМ")).status)
        assertEquals(Status.FAILED, ws.execute(CreateProject(path("Дом 2.md"), "Дом/2")).status)
        assertEquals(2, store.notes.size)
    }

    @Test fun projectIsDeletedAfterItsCardsHaveMoved() {
        val home = project("Дом")
        val garden = project("Сад")
        val cards = listOf(task(home, "а"), task(home, "б"))
        store.refuse = { if (it == "б.md") Status.ACCESS else null }
        assertEquals(Status.ACCESS, ws.execute(Delete(home, garden)).status)
        assertEquals(listOf("Сад", "Дом"), cards.map { note(it.noteId).project })
        assertTrue(home.noteId in store.notes)

        store.refuse = { null }
        assertEquals(Status.OK, ws.execute(Delete(home, garden)).status)
        assertEquals(listOf("Сад", "Сад"), cards.map { note(it.noteId).project })
        val item = ws.trash().items!!.single()
        assertEquals("Дом", item.project)

        project("дом")
        assertEquals(Status.CONFLICT, ws.execute(Restore(item.version)).status)
        assertEquals(Status.OK, ws.execute(Purge(item.version)).status)
        assertTrue(ws.trash().items!!.isEmpty())
    }

    @Test fun refusedThoughtKeepsItsKeyUntilItIsConfirmed() {
        val board = BoardController(store)
        store.refuse = { if (it.isEmpty()) null else Status.ACCESS }
        val first = board.capture("мысль")
        assertFalse(board.show(null, first).captured)
        assertEquals(first, board.capture("мысль"))
        store.refuse = { null }
        assertTrue(board.show(null, first).captured)
        assertNotEquals(first, board.capture("мысль"))
    }

    @Test fun incrementalOverviewMatchesFreshRebuild() {
        val board = BoardController(store)
        val home = project("Дом")
        val garden = project("Сад")
        val a = task(home, "А")
        val b = task(home, "Б")
        task(garden, "В")

        fun assertMatches(result: BoardResult, selected: String) {
            val inc = assertNotNull(result.board)
            val fresh = Backlog(knowledgeIndex(store.notes.values.toList()), selected)
            assertEquals(fresh.openTasks.map { it.note }, inc.openTasks.map { it.note })
            assertEquals(fresh.doneTasks.map { it.note }, inc.doneTasks.map { it.note })
            assertEquals(fresh.extent("Дом").open, inc.extent("Дом").open)
            assertEquals(fresh.extent("Дом").notes, inc.extent("Дом").notes)
            assertEquals(fresh.extent("Сад").open, inc.extent("Сад").open)
            assertEquals(fresh.taskCount, inc.taskCount)
            assertEquals(fresh.noteCount, inc.noteCount)
        }

        val initial = board.show("Дом", null)
        assertMatches(initial, "Дом")

        val p1 = board.show("Дом", ChangePriority(b, Priority.HIGH))
        assertMatches(p1, "Дом")

        val done = board.show("Дом", ChangeStatus(p1.board!!.note(b.noteId)!!.version, TaskStatus.DONE))
        assertMatches(done, "Дом")

        val reopened = board.show("Дом", ChangeStatus(done.board!!.note(b.noteId)!!.version, TaskStatus.OPEN))
        assertMatches(reopened, "Дом")

        val p3 = board.show("Дом", ChangePriority(a, Priority.LOW))
        assertMatches(p3, "Дом")
    }

    @Test fun staleKeepThoughtDraftAfterConfirmedCaptureIsIgnoredUntilAcknowledged() {
        val store = MemoryStore()
        val board = BoardController(store)
        val cmd = board.capture("мысль")
        assertTrue(board.keepThoughtDraft(cmd))
        assertTrue(board.show(null, cmd).captured)
        assertTrue(board.keepThoughtDraft("мысль"))
        assertNull(board.thoughtDraft())
        assertTrue(board.keepThoughtDraft("новая"))
        assertEquals("новая", board.thoughtDraft()?.text)
        assertNull(board.thoughtDraft()?.noteId)
        board.acknowledgeCapture(cmd.noteId)
        assertTrue(board.keepThoughtDraft("мысль"))
        assertEquals("мысль", board.thoughtDraft()?.text)
        assertNull(board.thoughtDraft()?.noteId)
    }
}
