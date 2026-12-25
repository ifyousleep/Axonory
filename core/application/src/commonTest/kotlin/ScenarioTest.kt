package com.ifyou.axonory.workflow

import com.ifyou.axonory.contract.StoreContract
import com.ifyou.axonory.knowledge.*
import com.ifyou.axonory.vault.*
import com.ifyou.axonory.views.*
import kotlin.test.*

private const val BIN = "trash"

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
    private fun put(id: String, path: String, fields: Map<String, String>, preview: String?, lead: String? = preview?.let(::leadLine)) = Written(Status.OK,
        KnowledgeNote(version(id, path), fields.mapValues { Property.Scalar(it.value) }, false, emptyList(),
            preview.takeIf { fields["type"] == "note" && fields["status"] == "inbox" }, lead).also { notes[id] = it })

    override fun recall(visit: (KnowledgeNote) -> Unit) = refuse("") == null && scan(null, visit).status == Status.OK
    override fun scan(watch: ((Int, Int) -> Boolean)?, visit: (KnowledgeNote) -> Unit): Scan {
        refuse("")?.let { return Scan(it) }
        scans++
        notes.values.forEach(visit)
        seen = notes.toMap()
        return Scan(Status.OK)
    }

    var scans = 0
    private var seen: Map<String, KnowledgeNote>? = null
    override fun update(visit: (KnowledgeNote) -> Unit, gone: (String) -> Unit): Scan {
        val last = seen ?: return Scan(Status.CONFLICT)
        refuse("")?.let { return Scan(it) }
        notes.values.filter { last[it.version.noteId] !== it }.forEach(visit)
        (last.keys - notes.keys).forEach(gone)
        seen = notes.toMap()
        return Scan(Status.OK)
    }

    override fun holds(version: Version) = notes[version.noteId]?.version == version

    override fun create(noteId: String, path: String, content: NewNote): Written {
        refuse(path)?.let { return Written(it) }
        if (noteId in notes || noteId in bin || taken(path)) return Written(Status.CONFLICT)
        return when (content) {
            is NewNote.Project -> put(noteId, path, mapOf("type" to "project", "project" to content.name), null)
            is NewNote.Task -> put(noteId, path, mapOf("type" to "task", "title" to content.title,
                "project" to content.project, "status" to "open", "priority" to content.priority.token), null)
            is NewNote.Filed -> put(noteId, path, mapOf("type" to "note", "title" to content.title,
                "project" to content.project, "status" to "filed"), content.title)
            is NewNote.Thought -> put(noteId, path, mapOf("type" to "note", "status" to "inbox"), content.text)
        }
    }

    override fun change(note: KnowledgeNote, fields: Map<NoteField, String>): Written {
        refuse(note.path)?.let { return Written(it) }
        val old = notes[note.version.noteId]?.takeIf { it.version == note.version } ?: return Written(Status.CONFLICT)
        val values = old.properties.mapValues { (it.value as Property.Scalar).value } + fields.mapKeys { it.key.key }
        return put(note.version.noteId, note.path, values, old.inboxPreview, old.lead)
    }

    override fun accepts(note: KnowledgeNote, fields: Map<NoteField, String>) = holds(note.version)

    override fun move(version: Version, path: String): Written {
        refuse(path)?.let { return Written(it) }
        val old = notes[version.noteId]?.takeIf { it.version == version } ?: return Written(Status.CONFLICT)
        notes -= version.noteId
        if (taken(path)) return Written(Status.CONFLICT, problem = Problem(path, Reason.PATH_TAKEN)).also { notes[version.noteId] = old }
        return Written(Status.OK, old.copy(version = version(version.noteId, path)).also { notes[version.noteId] = it })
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
        refuse(BIN)?.let { return Scan(it) }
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

    @Test fun unreadableTrashNeverDoublesAProject() {
        val home = project("Дом")
        ws.execute(Delete(home))
        val item = ws.trash().items!!.single().version
        project("Дом")
        store.refuse = { path -> Status.ACCESS.takeIf { path == BIN } }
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

    private fun import(id: String, path: String, vararg fields: Pair<String, Property>) {
        store.notes[id] = KnowledgeNote(Version(path(path), id, "1"), mapOf(*fields), false, emptyList(), lead = path.substringAfterLast('/').dropLast(3))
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
        fun Backlog.filing(tag: String?) = filed(tag).map { group -> group.folder to group.notes.map { it.version.noteId } }
        assertEquals(listOf("Кухня" to listOf("b", "a"), "" to listOf(saved.noteId)), board.filing(null))
        assertEquals(listOf("Кухня" to listOf("a")), board.filing("печь"))
        assertEquals(listOf("еда", "печь"), board.tags)
        assertEquals(1 to 3, board.extent("Дом").let { it.open to it.notes })
        assertEquals(0 to 1, board.extent("Архив").let { it.open to it.notes })
        assertEquals(listOf("d", "e"), board.loose.map { it.version.noteId })
        assertEquals(listOf(thought), board.inbox.map { it.expected })
        assertEquals(Obstacle.NO_DESCRIPTION, Backlog(ws.index!!, "Архив").obstacle)
        val shown = board.projects.flatMap { name -> Backlog(ws.index!!, name).let { b ->
            b.filed(null).flatMap { it.notes }.map { it.version.noteId } + (b.openTasks + b.doneTasks).map { it.change.expected.noteId } } } +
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
}
