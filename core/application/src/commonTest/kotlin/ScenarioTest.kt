package com.ifyou.axonory.workflow

import com.ifyou.axonory.contract.StoreContract
import com.ifyou.axonory.knowledge.*
import com.ifyou.axonory.vault.*
import com.ifyou.axonory.views.*
import kotlin.test.*

/** Notes in memory, without files and without Markdown. */
class MemoryStore : NoteStore {
    override val identity = "memory"
    val notes = linkedMapOf<String, KnowledgeNote>()
    val bin = linkedMapOf<String, KnowledgeNote>()
    /** Refuses a step before anything changes. */
    var refuse: (path: String) -> Status? = { null }
    private var clock = 0L

    private fun version(id: String, path: String) = Version(Paths.document(identity, path)!!, id, (++clock).toString())
    private fun taken(path: String) = notes.values.any { nfc(it.path).lowercase() == nfc(path).lowercase() }
    private fun put(id: String, path: String, fields: Map<String, String>, preview: String?) = Written(Status.OK,
        KnowledgeNote(version(id, path), fields.mapValues { Property.Scalar(it.value) }, false, emptyList(),
            preview.takeIf { fields["type"] == "note" && fields["status"] == "inbox" }).also { notes[id] = it })

    override fun scan(visit: (KnowledgeNote) -> Unit): Scan {
        refuse("")?.let { return Scan(it) }
        notes.values.forEach(visit)
        return Scan(Status.OK)
    }

    override fun create(noteId: String, path: String, content: NewNote): Written {
        refuse(path)?.let { return Written(it) }
        if (noteId in notes || noteId in bin || taken(path)) return Written(Status.CONFLICT)
        return when (content) {
            is NewNote.Project -> put(noteId, path, mapOf("type" to "project", "project" to content.name), null)
            is NewNote.Task -> put(noteId, path, mapOf("type" to "task", "title" to content.title,
                "project" to content.project, "status" to "open", "priority" to content.priority.token), null)
            is NewNote.Thought -> put(noteId, path, mapOf("type" to "note", "status" to "inbox"), content.text)
        }
    }

    override fun change(note: KnowledgeNote, fields: Map<NoteField, String>): Written {
        refuse(note.path)?.let { return Written(it) }
        val old = notes[note.version.noteId]?.takeIf { it.version == note.version } ?: return Written(Status.CONFLICT)
        val values = old.properties.mapValues { (it.value as Property.Scalar).value } + fields.mapKeys { it.key.key }
        return put(note.version.noteId, note.path, values, old.inboxPreview)
    }

    override fun delete(version: Version): Written {
        refuse(version.address.path)?.let { return Written(it) }
        if (version.noteId in bin) return Written(Status.OK)
        val note = notes[version.noteId]?.takeIf { it.version == version } ?: return Written(Status.CONFLICT)
        notes -= version.noteId
        bin[version.noteId] = note
        return Written(Status.OK)
    }

    override fun restore(version: Version): Written {
        val note = bin.remove(version.noteId) ?: return Written(Status.CONFLICT)
        val path = if (taken(note.path)) note.path.dropLast(3) + " 2.md" else note.path
        val values = note.properties.mapValues { (it.value as Property.Scalar).value }
        return put(version.noteId, path, values, note.inboxPreview)
    }

    override fun purge(version: Version): Written {
        bin -= version.noteId
        return Written(Status.OK)
    }

    override fun trash(visit: (Version, Long, KnowledgeNote?) -> Unit): Scan {
        bin.values.reversed().forEach { visit(it.version, 0, it) }
        return Scan(Status.OK)
    }
}

/** The rules of the commands on their own. The same commands on real files are tested together with the vault. */
class ScenarioTest {
    private val store = MemoryStore()
    private val ws = Workspace(store)
    private fun path(name: String) = Paths.document(store.identity, name)!!
    private fun project(name: String) = ws.execute(CreateProject(path("$name.md"), name)).saved!!
    private fun task(project: Version, title: String) =
        ws.execute(CreateTask(path("$title.md"), project, title, Priority.MEDIUM)).saved!!
    private fun note(id: String) = store.notes.getValue(id)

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
}
