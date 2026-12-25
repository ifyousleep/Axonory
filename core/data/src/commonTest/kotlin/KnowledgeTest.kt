package com.ifyou.axonory.storage

import com.ifyou.axonory.knowledge.*
import com.ifyou.axonory.notes.*
import com.ifyou.axonory.vault.*
import com.ifyou.axonory.views.*
import com.ifyou.axonory.workflow.*
import com.ifyou.axonory.sample.Sample
import kotlin.test.*

class KnowledgeTest {
    private val disk = WorkingTest.Disk()
    private val vault = WorkingVault(disk).also { assertEquals(Status.OK, it.initialize(Sample).status) }
    private val workspace = Workspace(vault.store).also { assertEquals(Status.OK, it.rebuild()) }
    private val initial = workspace.index!!
    private val board = Backlog(initial, "Лес")
    private val command = board.openTasks.first().change
    private val version = command.expected
    private val filename = "${version.noteId}.md"

    @Test fun queriesAndLinks() {
        assertEquals(4, initial.query().size)
        assertEquals(listOf("Лес/План.md", "Лес/Полив.md"), board.openTasks.map { it.change.expected.address.path })
        val note = initial.query(NoteQuery("Лес", "task", TaskStatus.OPEN, Priority.HIGH)).single()
        assertEquals(version, note.version)
        assertEquals(listOf("сад", "task"), note.tags)
        assertEquals(Property.Scalar("open"), (note.property("custom") as Property.Mapping).values["status"])
        assertEquals("Ссылка", note.links.first().alias)
        assertEquals(version, initial.resolve(note.links.first()).candidates.single())
        assertEquals(Resolution.AMBIGUOUS, initial.resolve(note.links.last()).resolution)
        assertEquals(Resolution.MISSING, initial.resolve(WikiLink("Нет", null)).resolution)
        assertEquals("Сад/План.md", initial.resolve(WikiLink("Сад/План.md", null)).candidates.single().address.path)
    }

    @Test fun openDocumentDescribesTheRegisteredTextOnly() {
        val doc = vault.read(version.address.path).document!!
        assertEquals(initial.get(version.noteId), doc.describe())
        assertTrue(doc.checkpoint("---\ntype: note\n---\n"))
        assertEquals("task", vault.readSource(version.address.path).document!!.describe()!!.type)
        disk.files[filename] = "external"
        assertNull(vault.read(version.address.path).document!!.describe())
        val blocked = BoardController(vault.store).show(null, null)
        assertNull(blocked.board)
        assertEquals(version.address.path, blocked.problem?.path)
    }

    @Test fun exactBytesEventAndRestart() {
        val before = disk.files.filterKeys { it.endsWith(".md") }
        val result = workspace.execute(command)
        assertEquals(Status.OK, result.status)
        val event = assertNotNull(result.event)
        assertEquals(TaskStatus.OPEN, event.previous)
        assertNotEquals(version.revision, event.saved.revision)
        assertEquals(version.noteId, event.saved.noteId)
        for ((key, text) in before) {
            val expected = if (filename == key) text.replaceFirst("'open'", "'done'") else text
            assertContentEquals(expected.encodeToByteArray(), disk.files.getValue(key).encodeToByteArray())
        }
        val updated = workspace.index!!
        assertEquals(event.saved, Backlog(updated, "Лес").doneTasks.first().change.expected)
        assertEquals(1, Backlog(updated, "Лес").openTasks.size)
        assertEquals(Status.CONFLICT, workspace.execute(command).status)
        for (session in listOf(workspace, Workspace(WorkingVault(disk).store))) {
            assertEquals(Status.OK, session.rebuild())
            assertEquals(updated.query(), session.index!!.query())
        }
    }

    @Test fun unsupportedOrMalformed() {
        for (bad in listOf("Status: done", "project: null", "project: ~", "x".repeat(1025) + ": 1",
            "x" + " ".repeat(1024) + ": 1", "status: done", "other: [", "other: \"x", "other: {x: 1}", "other: &a open",
            "other: *x", "other: |\n  text", "other: [x,,y]", "broken", "  status: x", "other: 'x'#bad",
            "other: a: b", "other: a\rb", "other:\n  x: a\n  x: b", "other: [one, 'two]")) {
            assertNull(parseHeader("---\ntype: task\nstatus: open\n$bad\n---\n"), bad)
        }
        assertEquals(Property.Scalar("null"), parseHeader("---\nproject: 'null'\n---")!!.values["project"])
        assertNull(parseHeader("---\nstatus: open"))
        val text = "---\ntype: task\nstatus: open\nstatus: done\n---"
        val invalid = vault.create("bad.md", text).document!!.version!!
        workspace.rebuild()
        assertEquals(Property.Invalid, workspace.index!!.get(invalid.noteId)!!.property("status"))
        val before = disk.files.toMap()
        assertEquals(Status.FAILED, workspace.execute(ChangeStatus(invalid, TaskStatus.DONE)).status)
        assertEquals(before, disk.files)
    }

    @Test fun plainAndQuotedValues() {
        for ((raw, value) in listOf("Починить поиск, фильтры" to "Починить поиск, фильтры",
            "Fix [bug] in {list}  # note" to "Fix [bug] in {list}", "C# notes" to "C# notes",
            "'it''s'" to "it's", "\"a \\\"b\\\" \\\\\"" to "a \"b\" \\", "''" to "")) {
            assertEquals(Property.Scalar(value), parseHeader("---\ntitle: $raw\n---")?.values?.get("title"), raw)
        }
        for (bad in listOf("[a]b", "]a", ", a", "{a}", "\"a \\n\"", "\"a\\\"", "'a''", "[a, b c]d", "[a#b]")) {
            assertNull(parseHeader("---\ntitle: $bad\n---"), bad)
        }
        val card = "---\ntype: task\ntitle: 'Дом, ''сад'''\nproject: Сад, дом\nstatus: 'open'\n---\n"
        assertEquals(card.replace("open", "done"), parseHeader(card)!!.patch(card, "status", "done"))
    }

    @Test fun linksIgnoreUnicodeForm() {
        vault.create("Мой ёж.md".decomposed(), "")
        workspace.rebuild()
        assertEquals(Resolution.FOUND, workspace.index!!.resolve(WikiLink("Мой ёж", null)).resolution)
    }

    @Test fun changedNoteIsNamedAndCanBeSettled() {
        disk.files[filename] = disk.files.getValue(filename) + "external"
        val controller = BoardController(vault.store)
        val blocked = controller.show("Лес", null)
        assertEquals(BoardReply.UNREAD, blocked.reply)
        assertEquals(version.address.path, blocked.problem?.path)
        assertTrue(vault.read(version.address.path).document!!.acceptDisk().success)
        assertNotNull(controller.show("Лес", null).board)
    }

    @Test fun missingAndWrongFields() {
        for (header in listOf("type: task", "type: task\nstatus: [open]", "type: task\nstatus: other",
            "type: idea\nstatus: open", "status: open", "type: task\nstatus:")) {
            val v = vault.create("a${disk.files.size}.md", "---\n$header\n---").document!!.version!!
            workspace.rebuild()
            assertEquals(Property.Missing, workspace.index!!.get(v.noteId)!!.property("priority"))
            assertEquals(Status.FAILED, workspace.execute(ChangeStatus(v, TaskStatus.DONE)).status)
        }
        val raw = "---\ntitle: \"Сад: #1\"\ntags:\n  - сад\n  - task\nstatus:  open # x\n...\nstatus: open"
        assertEquals(listOf("сад", "task"), describe(version, raw).tags)
        assertEquals(raw.replaceFirst("open", "done"), parseHeader(raw)!!.patch(raw, "status", "done"))
        assertNull(parseHeader(raw)!!.patch(raw, "status", "done\nx: bad"))
    }

    @Test fun renameAndReusedPath() {
        val moved = vault.rename(version, "Лес/Новый.md").document!!.version!!
        vault.create(version.address.path, "new")
        assertEquals(Status.CONFLICT, workspace.execute(command).status)
        workspace.rebuild()
        assertEquals(moved, workspace.index!!.get(version.noteId)!!.version)
        assertEquals(Resolution.FOUND, workspace.index!!.resolve(WikiLink("Новый", null)).resolution)
    }

    @Test fun deletedAndExternallyChanged() {
        val original = disk.files.getValue(filename)
        for (text in listOf(null, original + "external")) {
            if (text == null) disk.files.remove(filename) else disk.files[filename] = text
            assertEquals(Status.CONFLICT, workspace.execute(command).status)
            assertEquals(text, disk.files[filename])
            assertEquals(Status.CONFLICT, workspace.rebuild())
            assertNull(workspace.index)
            disk.files[filename] = original
            assertEquals(Status.OK, workspace.rebuild())
        }
    }

    @Test fun draftBlocksChange() {
        assertTrue(vault.read(version.address.path).document!!.checkpoint("draft"))
        val before = disk.files.toMap()
        workspace.rebuild()
        assertEquals(Status.CONFLICT, workspace.execute(command).status)
        assertEquals(before, disk.files)
    }

    @Test fun failedWriteNeverPublishes() {
        for (after in listOf(false, true)) {
            val original = disk.files[filename]
            disk.fail = { if (after) it == "index" && disk.files[filename] != original else it == filename }
            val result = workspace.execute(command)
            assertEquals(Status.ACCESS, result.status)
            assertNull(result.event)
            assertNull(workspace.index)
            disk.fail = { false }
            assertEquals(Status.OK, workspace.rebuild())
            assertEquals(if (after) TaskStatus.DONE else TaskStatus.OPEN, workspace.index!!.get(version.noteId)!!.status)
        }
    }
}
