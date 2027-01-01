package com.ifyou.axonory.storage

import com.ifyou.axonory.contract.StoreContract
import com.ifyou.axonory.knowledge.NoteQuery
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.notes.bodyStart
import com.ifyou.axonory.sample.Sample
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.views.Backlog
import com.ifyou.axonory.views.BacklogFilter
import com.ifyou.axonory.views.BacklogRows
import com.ifyou.axonory.views.PriorityFilter
import com.ifyou.axonory.workflow.AssignProject
import com.ifyou.axonory.workflow.ChangePriority
import com.ifyou.axonory.workflow.ChangeStatus
import com.ifyou.axonory.workflow.CreateProject
import com.ifyou.axonory.workflow.CreateTask
import com.ifyou.axonory.workflow.Workspace
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorkflowTest {
    private val disk = WorkingTest.Disk()
    private val vault = vaultOn(disk).also { assertEquals(Status.OK, it.initialize(Sample).status) }
    private val ws = Workspace(vault.store)
    private fun path(name: String) = Paths.document(vault.identity, name)!!
    private val name = "Ёж: 'лес' # 🌿"
    private val first = CreateProject(path("ёж.md"), name)
    private val a = ws.execute(first).saved!!
    private val b = ws.execute(CreateProject(path("дом.md"), "Дом")).saved!!
    private val title = "Чай: 'мёд' # [\"я\"] 🍵"
    private val create = CreateTask(path("Лес/чай.md"), a, title, Priority.LOW)
    private fun board(project: String) = Backlog(ws.index!!, project)
    private fun restart() = Workspace(vaultOn(disk).store).also { assertEquals(Status.OK, it.rebuild()) }

    @Test fun markdownKeepsTheContract() {
        val disk = WorkingTest.Disk()
        assertEquals(Status.OK, vaultOn(disk).initialize(null).status)
        StoreContract.verify { vaultOn(disk).store }
    }

    @Test fun projectIsAddedAboveTheTextAsItWas() {
        val texts = listOf(
            "# Лук\nхранить в сухом\n",
            "",
            "одна строка",
            "\uFEFFстрока\r\nвторая\r\n",
            "\n\n--- \nне заголовок",
            "---\ntags: [еда]\n# слово\n---\nтекст",
            "---\n---\nтекст",
        )
        texts.forEachIndexed { i, text ->
            assertEquals(Status.OK, vault.seed("$i.md", text).status)
            assertEquals(Status.OK, ws.rebuild())
            val note = ws.index!!.query().single { it.path == "$i.md" }
            assertEquals(i != 5, note.bare)
            val saved = ws.execute(AssignProject(note.version, a)).saved
            assertNotNull(saved, text)
            val now = disk.files.getValue("${note.version.noteId}.md")
            val line = "project: ${yamlString(name)}"
            val expected = when (i) {
                3 -> "\uFEFF---\r\n$line\r\n---\r\nстрока\r\nвторая\r\n"
                5, 6 -> text.replaceFirst("---\n", "---\n$line\n")
                else -> "---\n$line\n---\n$text"
            }
            assertContentEquals(edited(expected).encodeToByteArray(), now.encodeToByteArray())
            assertEquals(note.lead to name, ws.index!!.get(saved.noteId)!!.let { it.lead to it.project })
            assertNotNull(ws.execute(AssignProject(saved, b)).saved)
            assertEquals(edited(expected.replace(yamlString(name), "'Дом'")), disk.files.getValue("${note.version.noteId}.md"))
        }
        assertEquals(ws.index!!.query(), restart().index!!.query())
        // A header that cannot be read is never touched.
        assertEquals(Status.OK, vault.seed("x.md", "---\nкак есть\n---\nтекст").status)
        assertEquals(Status.OK, ws.rebuild())
        assertEquals(Status.FAILED, ws.execute(AssignProject(ws.index!!.query().single { it.path == "x.md" }.version, a)).status)
    }

    @Test fun optionalPrioritySurvivesReopeningAndFiltering() {
        val priorities = listOf(null) + Priority.entries
        val tasks = priorities.mapIndexed { index, priority ->
            val saved = assertNotNull(ws.execute(CreateTask(path("Task$index.md"), a, title, priority)).saved)
            val text = disk.files.getValue("${saved.noteId}.md")
            val lines = text.lines().filter { it.startsWith("priority:") }
            assertEquals(listOfNotNull(priority?.let { "priority: ${it.token}" }), lines)
            saved.noteId
        }
        val index = restart().index!!
        assertEquals(priorities, tasks.map { assertNotNull(index.get(it)).priority })
        val rows = BacklogRows(Backlog(index, name), BacklogFilter(priority = PriorityFilter.NONE))
        assertEquals(tasks.size, rows.total)
        assertEquals(tasks.first(), rows.groups(true).single().rows.single().note.version.noteId)
    }

    @Test fun projectsAndCards() {
        assertTrue(board(name).openTasks.isEmpty())
        val v = ws.execute(create).saved!!
        val other = ws.execute(CreateTask(path("Сад/чай.md"), b, title, Priority.HIGH)).saved!!
        for ((folder, project) in listOf("Сад" to b, "Лес" to a)) {
            assertNotNull(ws.execute(CreateTask(path("$folder/ещё.md"), project, "Ещё", Priority.MEDIUM)).saved)
        }
        assertEquals(title, ws.index!!.get(v.noteId)!!.title)
        assertEquals(other, board("Дом").openTasks.first().change.expected)
        assertEquals(v, board(name).openTasks.last().change.expected)
        val before = disk.files.filterKeys { it.endsWith(".md") }
        val high = ws.execute(ChangePriority(v, Priority.HIGH)).saved!!
        assertEquals(high, board(name).openTasks.first().change.expected)
        assertEquals(Status.CONFLICT, ws.execute(ChangePriority(v, Priority.MEDIUM)).status)
        val done = ws.execute(board(name).openTasks.first().change).event!!.saved
        val moved = ws.execute(AssignProject(done, b)).saved!!
        assertEquals(4, listOf(v, high, done, moved).distinctBy { it.revision }.size)
        assertEquals(v.noteId, moved.noteId)
        assertEquals(v.address, moved.address)
        assertEquals(moved, board("Дом").doneTasks.single().change.expected)
        assertTrue(board(name).doneTasks.isEmpty())
        assertEquals(ws.index!!.query(), restart().index!!.query())
        for ((file, text) in before) {
            val expected = if (file != "${v.noteId}.md") {
                text
            } else {
                text.replace("P3", "P1")
                    .replace("status: open", "status: done").replace(yamlString(name), "'Дом'")
            }
            assertContentEquals(expected.encodeToByteArray(), disk.files.getValue(file).encodeToByteArray())
        }
    }

    @Test fun legacyAndMissingScalars() {
        val words = listOf(Priority.HIGH, Priority.MEDIUM, Priority.LOW)
        for ((i, token) in listOf("high", "medium", "low", "P1", "P2", "P3", null).withIndex()) {
            val line = token?.let { "priority: '$it' # keep\r\n" }.orEmpty()
            val raw = "\uFEFF---\r\ntype: task\r\nstatus: blocked\r\n${line}custom:\r\n  priority: low\r\n" +
                "  project: old\r\ntags: [x, y]\r\n...\r\n# 🌿  \npriority: high"
            val v = vault.seed("test$i.md", raw).document!!.version!!
            ws.rebuild()
            if (token != null) assertEquals(words[i % 3], ws.index!!.get(v.noteId)!!.priority)
            val target = words[(i + 1) % 3]
            val saved = ws.execute(ChangePriority(v, target)).saved!!
            val final = ws.execute(AssignProject(saved, a)).saved!!
            val expected = (
                if (token == null) {
                    edited(raw.replaceFirst("\r\n", "\r\npriority: ${target.token}\r\n"))
                } else {
                    edited(raw.replaceFirst("'$token'", "'${target.token}'"))
                }
                )
                .replaceFirst("\r\n", "\r\nproject: ${yamlString(name)}\r\n")
            assertEquals(expected, disk.files["${final.noteId}.md"])
        }
    }

    @Test fun priorityTakenAwayComesBackWithItsLine() {
        val raws = listOf("P1 # до пятницы", "'high'\t# до пятницы", "P1").map {
            listOf("\uFEFF---", "type: task", "status: open", "priority: $it", "tags: [x]", "---", "# x", "").joinToString("\r\n")
        }
        for ((i, raw) in raws.withIndex()) {
            fun text(note: Version) = disk.files["${note.noteId}.md"]
            val v = vault.seed("line$i.md", raw).document!!.version!!
            ws.rebuild()
            val bare = ws.execute(ChangePriority(v, null)).saved!!
            assertEquals(i != 2, text(bare)!!.contains("\r\n# до пятницы\r\n"))
            val back = ws.execute(ChangePriority(bare, Priority.HIGH)).saved!!
            assertEquals(edited(raw), text(back))
            // Another one takes the same place, also after a restart.
            val again = ws.execute(ChangePriority(back, null)).saved!!
            val low = restart().execute(ChangePriority(again, Priority.LOW)).saved!!
            assertEquals(edited(raw.replace("P1", "P3").replace("high", "P3")), text(low))
            ws.rebuild()
            // Once something else has changed, only the comment is certain.
            val gone = ws.execute(ChangePriority(low, null)).saved!!
            val done = ws.execute(ChangeStatus(gone, TaskStatus.DONE)).event!!.saved
            val kept = text(done)!!
            val late = ws.execute(ChangePriority(done, Priority.HIGH)).saved!!
            assertEquals(kept.replaceFirst("\r\n", "\r\npriority: P1\r\n"), text(late))
        }
    }

    @Test fun emptyUnrelatedPropertiesDoNotBlockTaskCommands() {
        val raw = "---\ntype: task\nproject: Дом\nstatus: open\ndue:\ntags: # later\n---\n# x\n"
        val v = vault.seed("empty.md", raw).document!!.version!!
        ws.rebuild()
        val done = ws.execute(ChangeStatus(v, TaskStatus.DONE)).event!!.saved
        assertEquals(edited(raw.replace("open", "done")), disk.files["${v.noteId}.md"])
        val high = ws.execute(ChangePriority(done, Priority.HIGH)).saved!!
        val moved = ws.execute(AssignProject(high, a)).saved!!
        assertEquals(
            edited(raw.replace("open", "done")).replaceFirst("\n", "\npriority: P1\n")
                .replace("project: Дом", "project: ${yamlString(name)}"),
            disk.files["${moved.noteId}.md"],
        )
        val empty = vault.seed("priority.md", raw.replace("due:", "priority:")).document!!.version!!
        ws.rebuild()
        assertEquals(Status.FAILED, ws.execute(ChangePriority(empty, Priority.HIGH)).status)
    }

    @Test fun rejectInvalidAndCollidingCreates() {
        val before = disk.files.toMap()
        for (bad in listOf("", " ", " x", "x\nstatus: done", "x\u0000", "\uD800", "x".repeat(1025))) {
            assertNull(ws.execute(create.copy(title = bad)).saved)
            assertNull(ws.execute(CreateProject(path("x.md"), bad)).saved)
        }
        for (bad in listOf("..", "a/b", "Е\u0308Ж: 'лес' # 🌿")) {
            assertNull(ws.execute(CreateProject(path("x.md"), bad)).saved)
        }
        val foreign = Paths.document("foreign", "a.md")!!
        for (bad in listOf(
            create.copy(destination = foreign),
            create.copy(destination = path("Е\u0308Ж.md")),
            create.copy(destination = path("missing/t.md")),
            create.copy(destination = path(".md")),
            create.copy(project = a.copy(address = foreign)),
            create.copy(project = a.copy(noteId = "missing")),
            create.copy(noteId = b.noteId),
            create.copy(noteId = "../x"),
        )) {
            assertNull(ws.execute(bad).saved)
        }
        assertEquals(before, disk.files)
    }

    @Test fun staleProjectDraftAndUnsupportedProperties() {
        val v = ws.execute(create).saved!!
        assertTrue(vault.read(v.address.path).document!!.checkpoint("draft"))
        val before = disk.files.toMap()
        assertEquals(Status.CONFLICT, ws.execute(AssignProject(v, b)).status)
        ws.rebuild()
        assertEquals(Status.CONFLICT, ws.execute(ChangePriority(v, Priority.HIGH)).status)
        assertEquals(before, disk.files)
        val next = vault.rename(a, "new.md").document!!.version!!
        assertEquals(Status.CONFLICT, ws.execute(create.copy(destination = path("other.md"))).status)
        for ((i, field) in listOf("priority: [low]", "priority: unknown", "priority: low\nother: &x test").withIndex()) {
            val bad = vault.seed("bad$i.md", "---\ntype: task\nstatus: open\n$field\n---").document!!.version!!
            ws.rebuild()
            val snapshot = disk.files.toMap()
            assertNull(ws.execute(ChangePriority(bad, Priority.HIGH)).saved)
            assertNull(ws.execute(AssignProject(bad, v)).saved)
            assertEquals(snapshot, disk.files)
        }
        vault.seed("dup.md", "---\ntype: project\nproject: ${yamlString(name)}\n---")
        assertNull(ws.execute(CreateTask(path("other.md"), next, title, Priority.HIGH)).saved)
    }

    @Test fun interruptedCreateAndReplay() {
        val file = "${create.noteId}.md"
        for (after in listOf(false, true)) {
            disk.fail = { if (after) it == "log" && file in disk.files else it == file }
            assertEquals(Status.ACCESS, ws.execute(create).status)
            assertNull(ws.index)
            disk.fail = { false }
            val recovered = restart()
            assertEquals(if (after) 1 else 0, Backlog(recovered.index!!, name).openTasks.size)
        }
        val saved = restart().index!!.get(create.noteId)!!.version
        assertEquals(Status.CONFLICT, ws.execute(create).status)
        vault.rename(saved, "moved.md")
        assertEquals(Status.CONFLICT, restart().execute(create).status)
        assertEquals(1, restart().index!!.query(NoteQuery(name, "task")).size)
    }

    @Test fun interruptedPriority() {
        val v = ws.execute(create).saved!!
        val file = "${v.noteId}.md"
        val original = disk.files.getValue(file)
        for (after in listOf(false, true)) {
            disk.fail = { if (after) it == "log" && disk.files[file] != original else it == file }
            assertEquals(Status.ACCESS, ws.execute(ChangePriority(v, Priority.HIGH)).status)
            assertNull(ws.index)
            disk.fail = { false }
            assertEquals(Status.OK, ws.rebuild())
            val note = ws.index!!.get(v.noteId)!!
            assertEquals(if (after) Priority.HIGH else Priority.LOW, note.priority)
            assertEquals(after, note.version != v)
            assertEquals(note, restart().index!!.get(v.noteId))
        }
    }

    @Test fun interruptedAssignment() {
        val text = "Тропа вдоль берега\n"
        val v = vault.seed("Тропа.md", text).document!!.version!!
        val file = "${v.noteId}.md"
        for (after in listOf(false, true)) {
            assertEquals(Status.OK, ws.rebuild())
            disk.fail = { if (after) it == "log" && disk.files[file] != text else it == file }
            assertEquals(Status.ACCESS, ws.execute(AssignProject(v, b)).status)
            disk.fail = { false }
            assertEquals(Status.OK, ws.rebuild())
            val note = ws.index!!.get(v.noteId)!!
            assertEquals(after, note.project != null)
            assertTrue(disk.files.getValue(file).endsWith(text))
            assertEquals(note, restart().index!!.get(v.noteId))
        }
    }

    @Test fun anotherCaseOfTheKeyIsNotAssigned() {
        val text = "---\nProject: Сад\n---\nтекст"
        val v = vault.seed("Сад.md", text).document!!.version!!
        assertEquals(Status.OK, ws.rebuild())
        val note = ws.index!!.get(v.noteId)!!
        assertTrue(note.plain && note.oddProject && !note.assignable)
        assertEquals(Status.FAILED, ws.execute(AssignProject(v, b)).status)
        assertEquals(text, disk.files["${v.noteId}.md"])
    }

    @Test fun quotedAssignmentAndInvalidProject() {
        val target = ws.execute(CreateProject(path("новый.md"), "Кафе \"А\" #1")).saved!!
        val raw = "\uFEFF---\r\ntype: task\r\nstatus: open\r\nproject: \"old\"  # keep\r\n" +
            "custom:\r\n  project: old\r\n---\n# old  \n"
        val v = vault.seed("quoted.md", raw).document!!.version!!
        val saved = ws.execute(AssignProject(v, target)).saved!!
        assertEquals(edited(raw.replaceFirst("\"old\"", "\"Кафе \\\"А\\\" #1\"")), disk.files["${v.noteId}.md"])
        assertEquals(Status.CONFLICT, ws.execute(AssignProject(v, b)).status)
        assertEquals(Status.FAILED, ws.execute(AssignProject(saved, target)).status)
        for ((i, field) in listOf("[old]", "''", "&old x", "old\r\nproject: dup").withIndex()) {
            val bad = vault.seed("invalid$i.md", raw.replaceFirst("\"old\"", field)).document!!.version!!
            val snapshot = disk.files.toMap()
            assertNull(ws.execute(AssignProject(bad, b)).saved)
            assertEquals(snapshot, disk.files)
        }
    }

    @Test fun orphanDraftAndRepeatedProject() {
        disk.files["${create.noteId}.draft"] = "untouched"
        val snapshot = disk.files.toMap()
        assertEquals(Status.CONFLICT, ws.execute(create).status)
        assertEquals(Status.CONFLICT, restart().execute(first).status)
        assertEquals(snapshot, disk.files)
    }

    @Test fun frontmatterRejectsNestedSequenceDropsAndAllowsQuotedHashInMultilineFlow() {
        val nested = parseHeader("---\ntags:\n  - [a, b]\n  - c\n---\nbody")
        assertNotNull(nested)
        assertEquals(com.ifyou.axonory.knowledge.Property.Invalid, nested.values["tags"])

        val quotedHash = parseHeader("---\ntags: [\n  \"C #1\",\n  \"B\"\n  ]\n---\nbody")
        assertNotNull(quotedHash)
        assertEquals(com.ifyou.axonory.knowledge.Property.Sequence(listOf("C #1", "B")), quotedHash.values["tags"])

        val quotedMultiline = parseHeader("---\ntitle: \"Item #1\n  continued\"\n---\nbody")
        assertNotNull(quotedMultiline)
        assertEquals(com.ifyou.axonory.knowledge.Property.Scalar("Item #1 continued"), quotedMultiline.values["title"])

        val singleEscaped = parseHeader("---\ntitle: 'It''s #1\n  ok'\n---\nbody")
        assertNotNull(singleEscaped)
        assertEquals(com.ifyou.axonory.knowledge.Property.Scalar("It's #1 ok"), singleEscaped.values["title"])

        val backslashQuote = parseHeader("---\ntitle: \"a \\\" #1\n  end\"\n---\nbody")
        assertNotNull(backslashQuote)
        assertEquals(com.ifyou.axonory.knowledge.Property.Scalar("a \" #1 end"), backslashQuote.values["title"])

        assertNull(parseHeader("---\n\"bad\\nkey\": 1\n---\n"))
        assertNull(parseHeader("---\n\"\uD800\": 1\n---\n"))
        assertEquals(0, bodyStart("---\u000B\ntitle: x\n---\nbody"))
    }

    @Test fun describeIgnoresWikiLinksInsideCodeAndTrimsAliases() {
        val doc = Paths.document(vault.identity, "code.md")!!
        val note = describe(
            Version(doc, "code-id", "rev"),
            "See [[Real |  alias  ]] and `[[Inline]]`\n```\n[[Fenced]]\n```\n~~~\n[[Tilde]]\n~~~\n```\n[[Unclosed]]",
        )
        assertEquals(listOf(com.ifyou.axonory.knowledge.NoteLink("Real", "alias")), note.links)
    }
}
