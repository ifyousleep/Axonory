package com.ifyou.axonory.storage

import com.ifyou.axonory.forms.CardRules
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.knowledge.WikiLink
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Reason
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.views.Backlog
import com.ifyou.axonory.views.BoardController
import com.ifyou.axonory.views.BoardReply
import com.ifyou.axonory.views.Obstacle
import com.ifyou.axonory.workflow.Capture
import com.ifyou.axonory.workflow.Classification
import com.ifyou.axonory.workflow.CreateProject
import com.ifyou.axonory.workflow.Delete
import com.ifyou.axonory.workflow.Triage
import com.ifyou.axonory.workflow.UndoTriage
import com.ifyou.axonory.workflow.Workspace
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InboxTest {
    private val disk = WorkingTest.Disk()
    private val vault = WorkingVault(disk).also { assertEquals(Status.OK, it.initialize(null).status) }
    private val ws = Workspace(vault.store)
    private val project = ws.execute(CreateProject(Paths.document(vault.identity, "p.md")!!, "O'Neil")).saved!!
    private val body = "  🌿\r\n[[Лес#часть|я]]  \n---\nstatus: inbox"
    private val capture = Capture(vault.identity, body)
    private val file = "${capture.noteId}.md"
    private val source = "---\ntype: note\nstatus: inbox\n---\n$body"
    private fun restart() = Workspace(WorkingVault(disk).store).also { assertEquals(Status.OK, it.rebuild()) }
    private fun Workspace.board() = Backlog(index!!, "O'Neil")
    private fun task(version: Version) = Triage(version, project, Classification.TASK, "Чай: '🍵'", Priority.HIGH)

    @Test fun captureAndClassifySameFiles() {
        val first = ws.execute(capture).saved!!
        val second = ws.execute(Capture(vault.identity, body)).saved!!
        assertEquals(source, disk.files[file])
        val next = restart()
        assertEquals(setOf(first, second), next.board().inbox.map { it.expected }.toSet())
        val saved = next.execute(task(first)).saved!!
        assertEquals(first.copy(revision = saved.revision), saved)
        assertNotEquals(first.revision, saved.revision)
        assertEquals(source, vault.previous(saved).text)
        assertEquals(Status.CONFLICT, next.execute(task(first)).status)
        assertEquals(Status.FAILED, next.execute(task(saved)).status)
        val note = next.execute(Triage(second, project, Classification.NOTE, "Запись")).saved!!
        assertEquals(second.noteId, note.noteId)
        assertEquals(source, vault.previous(note).text)
        val reopened = restart()
        assertEquals(next.index!!.query(), reopened.index!!.query())
        assertTrue(reopened.board().inbox.isEmpty())
        assertEquals(saved, reopened.board().openTasks.single().change.expected)
        for (v in listOf(saved, note)) {
            assertEquals(WikiLink("Лес", "я"), reopened.index!!.get(v.noteId)!!.links.single())
            assertEquals(body, disk.files.getValue("${v.noteId}.md").substringAfter("\n---\n"))
        }
        assertEquals(3, reopened.index!!.query().size)
    }

    @Test fun patchOnlyTopLevelScalars() {
        val raw = "\uFEFF---\r\ntype: 'note' # keep\r\nstatus: \"inbox\"\r\nproject: old\r\n" +
            "custom:\r\n  status: inbox\r\n  title: 🐾\r\ntitle: 'old'  # untouched\n...\r\n$body"
        val v = vault.create("other.md", raw).document!!.version!!
        val before = disk.files.toMap()
        val saved = ws.execute(task(v)).saved!!
        val expected = raw.replaceFirst("\r\n", "\r\npriority: P1\r\n").replace("'note'", "'task'")
            .replace("\"inbox\"", "\"open\"").replace("project: old", "project: 'O''Neil'")
            .replace("'old'", "'Чай: ''🍵'''")
        assertEquals(expected, disk.files["${v.noteId}.md"])
        assertEquals(raw, vault.previous(saved).text)
        for ((key, bytes) in before) if (key != "log" && key != "${v.noteId}.md") assertEquals(bytes, disk.files[key])
    }

    @Test fun invalidInputAndCollision() {
        for (value in listOf("", " \r\n", "\uD800")) assertNull(ws.execute(capture.copy(text = value)).saved)
        assertNull(ws.execute(capture.copy(vaultId = "other")).saved)
        assertNull(ws.execute(capture.copy(noteId = "../x")).saved)
        vault.create("inbox-$file", "other")
        val before = disk.files.toMap()
        assertEquals(Status.CONFLICT, ws.execute(capture).status)
        assertEquals(before, disk.files)
    }

    @Test fun unsafeHeadersAndTargets() {
        for ((i, field) in listOf(
            "Status: inbox",
            "x: |",
            "x: [",
            "project: [a]",
            "title: [x]",
            "priority: unknown",
            "Title: keep",
            "custom:",
        ).withIndex()) {
            val v = vault.create("$i.md", source.replaceFirst("type:", "$field\ntype:")).document!!.version!!
            val before = disk.files.toMap()
            assertNull(ws.execute(task(v)).saved)
            // Nor does the note get the new name without the new properties.
            assertNull(ws.execute(task(v).copy(path = "имя $i.md")).saved)
            assertEquals(before, disk.files)
        }
        val v = ws.execute(capture).saved!!
        val command = task(v)
        val snapshot = disk.files.toMap()
        for (bad in listOf(
            command.copy(title = " "),
            command.copy(title = "x\ny"),
            command.copy(project = v),
            command.copy(project = project.copy(noteId = "missing")),
            command.copy(kind = Classification.NOTE),
            command.copy(expected = v.copy(revision = "old")),
            command.copy(project = project.copy(revision = "old")),
        )) {
            assertNull(ws.execute(bad).saved)
            assertEquals(snapshot, disk.files)
        }
        assertTrue(vault.read(v.address.path).document!!.checkpoint("draft"))
        val before = disk.files.toMap()
        assertEquals(Status.CONFLICT, ws.execute(command).status)
        assertEquals(before, disk.files)
        disk.files[file] = "external"
        assertNull(ws.execute(command).saved)
        assertEquals("external", disk.files[file])
    }

    @Test fun interruptedCaptureAndTriage() {
        for (after in listOf(false, true)) {
            disk.fail = { if (after) it == "log" && file in disk.files else it == file }
            assertEquals(Status.ACCESS, ws.execute(capture).status)
            assertNull(ws.index)
            disk.fail = { false }
            assertEquals(if (after) 1 else 0, restart().board().inbox.size)
        }
        val version = restart().board().inbox.single().expected
        assertEquals(Status.CONFLICT, ws.execute(capture).status)
        for (after in listOf(false, true)) {
            disk.fail = { if (after) it == "log" && disk.files[file] != source else it == file }
            assertEquals(Status.ACCESS, ws.execute(task(version)).status)
            assertNull(ws.index)
            disk.fail = { false }
            val board = restart().board()
            assertEquals(after, board.inbox.isEmpty())
            assertEquals(after, board.openTasks.isNotEmpty())
        }
        assertEquals(Status.CONFLICT, restart().execute(task(version)).status)
        assertEquals(Status.CONFLICT, restart().execute(capture).status)
        assertEquals(2, restart().index!!.query().size)
    }

    @Test fun controllerRecoversWithoutReportingSuccessOrBlockingNextThought() {
        val ui = BoardController(vault.store)
        val command = ui.capture(body)
        var failOnce = true
        disk.fail = {
            val stop = failOnce && it == "log" && "${command.noteId}.md" in disk.files
            if (stop) failOnce = false
            stop
        }
        val uncertain = ui.show(null, command)
        assertFalse(uncertain.captured)
        assertEquals(BoardReply.TAKEN, uncertain.reply)
        assertEquals(command.noteId, uncertain.board!!.inbox.single().expected.noteId)
        assertEquals(command, ui.capture(body))
        assertFalse(ui.show(null, ui.capture(body)).captured)
        val next = ui.capture("следующая")
        assertNotEquals(command.noteId, next.noteId)
        assertTrue(ui.show(null, next).captured)
        assertEquals(2, restart().board().inbox.size)
        assertNotEquals(next.noteId, ui.capture(next.text).noteId)
    }

    @Test fun filedNoteIsRenamedInBothKindsOfVault() = listOf(false, true).forEach { visible ->
        val disk = WorkingTest.Disk(visible)
        val vault = WorkingVault(disk).also { it.initialize(null) }
        val ui = BoardController(vault.store)
        val home = ui.show("Дом", CreateProject(Paths.document(vault.identity, "Дом.md")!!, "Дом")).board!!.destination!!
        fun file(command: Triage) = ui.show("Дом", command)
        val ids = List(2) { ui.show("Дом", ui.capture("# Ёлка\n\n$it")).board!!.inbox.single { row -> row.text.endsWith("$it") }.expected }
        for ((i, id) in ids.withIndex()) {
            val name = CardRules.filedName("Ёлка", null, id, ui.show("Дом", null).board)
            assertEquals(if (i == 0) "Ёлка.md" else "Ёлка 2.md", name)
            if (visible) { // a file that the vault does not know keeps its place
                disk.files["/чужой.md"] = "чужое"
                val refused = file(Triage(id, home, Classification.NOTE, "Ёлка", path = "чужой.md"))
                assertEquals(Reason.FILE_EXISTS, refused.refusal?.reason)
                assertEquals("чужое", disk.files.remove("/чужой.md"))
            }
            val note = file(Triage(id, home, Classification.NOTE, "Ёлка", path = name)).board!!.note(id.noteId)!!
            assertEquals(listOf(name, "Ёлка", "Дом"), listOf(note.path, note.heading, note.project))
            assertTrue(vault.read(name).document!!.body == "# Ёлка\n\n$i")
            assertEquals("---\ntype: note\nstatus: inbox\n---\n# Ёлка\n\n$i", vault.previous(note.version).text)
        }
        if (visible) assertEquals(setOf("/Дом.md", "/Ёлка.md", "/Ёлка 2.md"), disk.files.keys.filter { it.startsWith("/") }.toSet())
        assertEquals(listOf("Дом", "Ёлка", "Ёлка"), vault.list("").items.map { it.heading })
    }

    /** Quotes, comments, the order of the fields and the absence of a field come back too,
     * and so does a name that would not do for a new note. */
    @Test fun undoRestoresEveryByte() = listOf(false, true).forEach { visible ->
        val disk = WorkingTest.Disk(visible)
        val vault = WorkingVault(disk).also { it.initialize(null) }
        val ws = Workspace(vault.store)
        val home = ws.execute(CreateProject(Paths.document(vault.identity, "Дом.md")!!, "Дом")).saved!!
        val header =
            listOf("---", "type: 'note' # keep", """status: "inbox"""", "custom:", "  title: 🐾", "title: 'old'  # untouched", "...")
        val raw = "\uFEFF" + (header + body).joinToString("\r\n")
        for (kind in Classification.entries) {
            val old = vault.create("мысль .md", raw).document!!.version!!
            val file = if (visible) "/мысль .md" else "${old.noteId}.md"
            val priority = Priority.HIGH.takeIf { kind == Classification.TASK }
            val filed = ws.execute(Triage(old, home, kind, "Чай", priority, "Чай.md")).saved!!
            assertEquals("Чай.md", filed.address.path)
            // Neither a new session nor a restart is needed to know what was there, only the files.
            val next = Workspace(WorkingVault(disk).store)
            val back = next.execute(UndoTriage(filed, "мысль .md")).saved!!
            assertEquals(old.address to old.noteId, back.address to back.noteId)
            assertEquals(raw, disk.files[file])
            if (visible) assertFalse("/Чай.md" in disk.files)
            assertEquals(Status.OK, WorkingVault(disk).read("мысль .md").status)
            assertEquals(Status.OK, ws.execute(Delete(back)).status)
        }
    }

    @Test fun undoIsRefusedWithoutALoss() {
        val disk = WorkingTest.Disk(true)
        val vault = WorkingVault(disk).also { it.initialize(null) }
        val ui = BoardController(vault.store)
        val home = ui.show(null, CreateProject(Paths.document(vault.identity, "Дом.md")!!, "Дом")).board!!.destination!!
        val old = ui.show("Дом", ui.capture(body)).board!!.inbox.single().expected
        val filed = ui.show("Дом", Triage(old, home, Classification.TASK, "Чай", path = "Чай.md")).board!!.note(old.noteId)!!.version
        val undo = UndoTriage(filed, old.address.path)
        val text = disk.files.getValue("/Чай.md")
        fun refused(reason: Reason?, change: () -> Unit) {
            change()
            val result = ui.show("Дом", undo)
            assertEquals(BoardReply.REFUSED to reason, result.reply to result.refusal?.reason)
            assertTrue(result.board!!.inbox.isEmpty())
        }
        // Another program has taken the old name.
        refused(Reason.FILE_EXISTS) { disk.files["/${old.address.path}"] = "чужое" }
        assertEquals("чужое", disk.files.remove("/${old.address.path}"))
        assertEquals(text, disk.files["/Чай.md"])
        refused(null) { disk.fail = { it == "/Чай.md" } }
        disk.fail = { false }
        assertEquals(text, disk.files["/Чай.md"])
        // An edit from outside is newer.
        refused(Reason.FILE_CHANGED) { disk.files["/Чай.md"] = text + "правка" }
        refused(null) {}
        assertEquals(text + "правка", disk.files["/Чай.md"])
    }

    /** Whatever stops the undo, the file holds one of the two texts and the lists agree with it. */
    @Test fun interruptedUndoIsSettled() = listOf(false, true).forEach { visible ->
        for (step in 1..12) {
            val disk = WorkingTest.Disk(visible)
            val vault = WorkingVault(disk).also { it.initialize(null) }
            val ws = Workspace(vault.store)
            val home = ws.execute(CreateProject(Paths.document(vault.identity, "Дом.md")!!, "Дом")).saved!!
            val old = ws.execute(Capture(vault.identity, body)).saved!!
            val filed = ws.execute(Triage(old, home, Classification.TASK, "Чай", path = "Чай.md")).saved!!
            var writes = 0
            disk.fail = { ++writes >= step }
            val _ = ws.execute(UndoTriage(filed, old.address.path))
            disk.fail = { false }
            val next = Workspace(WorkingVault(disk).store).also { assertEquals(Status.OK, it.rebuild()) }
            val note = next.index!!.get(old.noteId)!!
            assertEquals(note.inboxPreview == null, note.type == "task", "$visible $step")
            assertTrue(note.path in listOf("Чай.md", old.address.path))
            val file = if (visible) "/${note.path}" else "${old.noteId}.md"
            assertEquals(body, disk.files.getValue(file).substringAfter("\n---\n"))
            if (visible) assertEquals(2, disk.files.keys.count { it.startsWith("/") }, "$step")
        }
    }

    @Test fun controllerTrimsTitle() {
        val version = ws.execute(capture).saved!!
        val result = BoardController(vault.store).show("O'Neil", task(version).copy(title = " Поход  "))
        assertTrue(result.confirmed)
        assertTrue(result.board!!.inbox.isEmpty())
        assertEquals("Поход", restart().index!!.get(version.noteId)!!.title)
    }

    @Test fun destinationMatchesWhatTriageAccepts() {
        val note = ws.execute(capture).saved!!
        assertEquals(project, ws.board().destination)
        assertNull(ws.board().obstacle)
        fun describe(path: String, name: String) =
            vault.create(path, "---\ntype: project\nproject: ${yamlString(name)}\n---\n").document!!.version!!
        val invalid = listOf("Дом/Сад", " Дом", "x".repeat(1025)).mapIndexed { i, name -> name to describe("bad$i.md", name) }
        val twins = listOf("Озеро", "озеро").mapIndexed { i, name -> name to describe("twin$i.md", name) }
        ws.rebuild()
        for ((name, version) in invalid + twins) {
            val board = Backlog(ws.index!!, name)
            assertEquals(name, board.project)
            assertNull(board.destination, name)
            assertEquals(if (name in twins.map { it.first }) Obstacle.SEVERAL_DESCRIPTIONS else Obstacle.BAD_NAME, board.obstacle, name)
            assertEquals(Status.CONFLICT, ws.execute(task(note).copy(project = version)).status)
        }
        assertEquals(listOf("twin0.md", "twin1.md"), Backlog(ws.index!!, "Озеро").descriptions.map { it.path }.sorted())
        assertNotNull(ws.execute(task(note)).saved)
    }

    @Test fun previewDoesNotSplitSurrogateOrTruncateSource() {
        val text = "a".repeat(511) + body.trimStart()
        val version = ws.execute(capture.copy(text = text)).saved!!
        assertEquals("a".repeat(511) + "…", ws.board().inbox.single().text)
        assertNotNull(ws.execute(task(version)).saved)
        assertTrue(disk.files.getValue(file).endsWith(text))
    }
}
