package com.ifyou.axonory.storage

import com.ifyou.axonory.knowledge.LinkIndex
import com.ifyou.axonory.knowledge.NoteLink
import com.ifyou.axonory.knowledge.NoteQuery
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.knowledge.Property
import com.ifyou.axonory.knowledge.Resolution
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.sample.Example
import com.ifyou.axonory.sample.Sample
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.views.Backlog
import com.ifyou.axonory.views.BoardController
import com.ifyou.axonory.views.BoardReply
import com.ifyou.axonory.workflow.ChangeStatus
import com.ifyou.axonory.workflow.Workspace
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KnowledgeTest {
    private val disk = WorkingTest.Disk()
    private val vault = WorkingVault(disk).also { assertEquals(Status.OK, it.initialize(Sample).status) }
    private val workspace = Workspace(vault.store).also { assertEquals(Status.OK, it.rebuild()) }
    private val initial = workspace.index!!
    private val board = Backlog(initial, "Лес")
    private val command = board.openTasks.first().change
    private val version = command.expected
    private val filename = "${version.noteId}.md"
    private fun resolve(link: NoteLink) = LinkIndex(workspace.index!!, vault.store.attachments()!!).resolve(link, version.address.path)

    @Test fun queriesAndLinks() {
        assertEquals(4, initial.query().size)
        assertEquals(listOf("Лес/План.md", "Лес/Полив.md"), board.openTasks.map { it.change.expected.address.path })
        val note = initial.query(NoteQuery("Лес", "task", TaskStatus.OPEN, Priority.HIGH)).single()
        assertEquals(version, note.version)
        assertEquals(listOf("сад", "task"), note.tags)
        assertEquals(Property.Scalar("open"), (note.property("custom") as Property.Mapping).values["status"])
        assertEquals("Ссылка", note.links.first().alias)
        assertEquals(version.noteId, resolve(note.links.first()).found?.id)
        assertEquals(Resolution.AMBIGUOUS, resolve(note.links.last()).resolution)
        assertEquals(Resolution.MISSING, resolve(NoteLink("Нет", null)).resolution)
        assertEquals("Сад/План.md", resolve(NoteLink("Сад/План.md", null)).found?.path)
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
        for (bad in listOf(
            "Status: done", "x".repeat(1025) + ": 1",
            "x" + " ".repeat(1024) + ": 1", "status: done", "other: [", "other: \"x", "other: {x: 1", "other: &a open", "other: [a}",
            "other: *x", "other: |x\n  text", "other: [x,,y]", "other: \"\\q\"", "\tother: x",
            "other:\n    x: a\n  y: b", "- x", "broken", "  status: x", "other: 'x'#bad",
            "other: a: b", "other: a\rb", "other:\n  x: a\n  x: b", "other: [one, 'two]",
        )) {
            assertNull(parseHeader("---\ntype: task\nstatus: open\n$bad\n---\n"), bad)
        }
        assertEquals(Property.Scalar("null"), parseHeader("---\nproject: 'null'\n---")!!.values["project"])
        val text = "---\ntype: task\nstatus: open\nstatus: done\n---"
        val invalid = vault.create("bad.md", text).document!!.version!!
        workspace.rebuild()
        assertEquals(Property.Invalid, workspace.index!!.get(invalid.noteId)!!.property("status"))
        val before = disk.files.toMap()
        assertEquals(Status.FAILED, workspace.execute(ChangeStatus(invalid, TaskStatus.DONE)).status)
        assertEquals(before, disk.files)
    }

    @Test fun plainAndQuotedValues() {
        for ((raw, value) in listOf(
            "Починить поиск, фильтры" to "Починить поиск, фильтры",
            "Fix [bug] in {list}  # note" to "Fix [bug] in {list}",
            "C# notes" to "C# notes",
            "'it''s'" to "it's",
            "\"a \\\"b\\\" \\\\\"" to "a \"b\" \\",
            "''" to "",
        )) {
            assertEquals(Property.Scalar(value), parseHeader("---\ntitle: $raw\n---")?.values?.get("title"), raw)
        }
        for (bad in listOf("[a]b", "]a", ", a", "\"a\\\"", "'a''", "[a, b c]d", "[a #b]")) {
            assertNull(parseHeader("---\ntitle: $bad\n---"), bad)
        }
        val card = "---\ntype: task\ntitle: 'Дом, ''сад'''\nproject: Сад, дом\nstatus: 'open'\n---\n"
        assertEquals(card.replace("open", "done"), parseHeader(card)!!.patch(card, "status", "done"))
    }

    /** What Obsidian writes and accepts must not take a note out of its project. */
    @Test fun headersFromObsidian() {
        fun value(text: String) = parseHeader("---\ntype: task\n$text\nstatus: open\n---\nтекст").let { header ->
            assertNotNull(header, text)
            assertEquals(Property.Scalar("open"), header.values["status"], text)
            header.values.filterKeys { it != "type" && it != "status" }.values.single()
        }
        fun list(vararg items: String) = Property.Sequence(items.toList())
        for ((text, expected) in listOf(
            "tags:\n- дом\n- сад" to list("дом", "сад"), "tags:\n    - дом\n    - сад" to list("дом", "сад"),
            "tags:\n  - дом\n  -\n  - null" to list("дом"), "aliases: [C#, -1, 'a, b']" to list("C#", "-1", "a, b"),
            "tags: [дом,\n  сад]" to list("дом", "сад"), "tags: []" to list(),
            "дата сдачи: 2026-01-02" to Property.Scalar("2026-01-02"), "'a: b': x" to Property.Scalar("x"),
            "n: -1" to Property.Scalar("-1"), "n:\tx\t# y" to Property.Scalar("x"),
            "n: \"\\u0436\\x41\\U0001F331\"" to Property.Scalar("жA🌱"), "n: https://a.b/c#d" to Property.Scalar("https://a.b/c#d"),
            "title: >-\n  длинное\n  название" to Property.Scalar("длинное название"),
            "title: длинное\n  название" to Property.Scalar("длинное название"),
            "map:\n    a: 1\n    b: x" to Property.Mapping(mapOf("a" to Property.Scalar("1"), "b" to Property.Scalar("x"))),
        )) {
            assertEquals(expected, value(text), text)
        }
        // The app has no use for these. Only the property itself is lost for it.
        for (text in listOf(
            "due: null", "due: ~", "due:", "x: {a: 1, b: '}'}", "up: [[Лес]]", "up: [[Лес|я]] # x", "x: {{title}}",
            "x: |\n  status: done\n\n  # не комментарий\n    глубже", "x: |-\n  одна", "x: >\n  a\n\n  b", "x: \"a\\nb\"",
            "x: \"\\ud83c\"", "x:\n  - a: 1\n    b: 2\n  - a: 3", "x:\n  - - a", "x:\n  a:\n    b: 1\n  c: 2",
            "x:\n  - |\n    status: done", "x: \"a\\\n  b\"",
        )) {
            assertEquals(Property.Invalid, value(text), text)
        }
    }

    @Test fun onlyThePriorityGoesAndItsCommentStays() {
        fun drop(source: String, key: String = "priority") = parseHeader(source)!!.drop(source, key)
        for (end in listOf("\n", "\r\n")) {
            for ((value, comment) in listOf(
                "P1" to "",
                "'P2'" to "",
                "whatever" to "",
                "P1  " to "",
                "a#b" to "",
                "P1 " to "# до пятницы",
                """"high" """ to "# mine # too  ",
                "'P2'\t" to "#",
            )) {
                val rest = listOf("\uFEFF---$end", "type: task$end# above$end", "tags:$end- a$end---${end}priority: P1 # x$end")
                val source = rest[0] + rest[1] + "priority: $value$comment$end" + rest[2]
                val left = if (comment.isEmpty()) "" else comment + end
                assertEquals(rest[0] + rest[1] + left + rest[2], drop(source))
            }
        }
        fun lines(vararg lines: String) = lines.joinToString("\n")
        assertEquals(lines("---", "---", "текст"), drop(lines("---", "priority: P1", "---", "текст")))
        // Other properties, values in several lines and a missing one.
        assertNull(drop(lines("---", "status: open", "priority: P1", "---", ""), "status"))
        assertNull(drop(lines("---", "priority: >-", "  P1", "---", "")))
        assertNull(drop(lines("---", "priority:", "  P1: 1", "---", "")))
        assertNull(drop(lines("---", "type: task", "---", "priority: P1", "")))
        assertNull(drop(lines("priority: P1", "")))
    }

    @Test fun changesLeaveForeignPropertiesAsTheyWere() {
        val card = "---\nтеги:\n- дом\ntype: task\ntitle: >-\n  длинное\n  название\n" +
            "письмо: |\n  status: open\n\ndue: null\nup: [[Лес]]\nstatus: open\n---\nтекст"
        val header = parseHeader(card)!!
        assertEquals(card.replace("\nstatus: open", "\nstatus: done"), header.patch(card, "status", "done"))
        assertEquals(card.replaceFirst("---\n", "---\nproject: 'Сад'\n"), header.patch(card, "project", "Сад"))
        assertNull(header.patch(card, "title", "другое"))
        assertNull(parseHeader("---\nstatus: null\n---\n")!!.patch("---\nstatus: null\n---\n", "status", "done"))
    }

    @Test fun ruleAboveTheTextIsNotAHeader() {
        val text = "---\nstatus: open"
        val note = describe(version, text)
        assertFalse(note.invalidHeader)
        assertTrue(note.plain && note.bare)
        assertEquals("---\nproject: 'Сад'\n---\n$text", parseHeader(text)!!.patch(text, "project", "Сад"))
        assertTrue(describe(version, "---\nслова\n---\n").invalidHeader)
        assertEquals("x", describe(version, "---\t\ntitle: x\n---\t\nтекст").title)
    }

    @Test fun summaryCountsEveryNoteOnce() {
        val vault = WorkingVault(WorkingTest.Disk()).also { it.initialize(null) }
        listOf(
            "---\ntype: project\nproject: Дом\n---\n",
            "---\ntype: project\n---\n",
            "---\ntype: task\nproject: Дом\nstatus: open\n---\n",
            "мысль",
        )
            .forEachIndexed { i, text -> assertEquals(Status.OK, vault.create("$i.md", text).status) }
        val ws = com.ifyou.axonory.workflow.Workspace(vault.store).also { it.rebuild() }
        val board = com.ifyou.axonory.views.Backlog(ws.index!!, null)
        assertEquals(4, board.taskCount + board.noteCount + board.projectNotes.size)
    }

    @Test fun linksOfTheTextOnly() {
        for (header in listOf("up: \"[[Верх]]\"", "сломано [[Верх]]")) {
            val note = describe(version, "---\n$header\n---\n![[схема.png]] [[#Раздел]] [[Лес#Сосны|я]] [[|x]]![[a]][[Сад]]")
            val expected =
                listOf(
                    NoteLink("схема.png", null, embed = true),
                    NoteLink("Лес", "я"),
                    NoteLink("a", null, embed = true),
                    NoteLink("Сад", null),
                )
            assertEquals(expected, note.links, header)
        }
    }

    @Test fun linksAfterCodeAreSeen() {
        fun targets(text: String) = describe(version, text).links.map { it.target }
        val cases = listOf(
            // The closing run may be longer than the opening one, never shorter or of the other sign.
            "```\n[[x]]\n````\n[[Сад]]",
            "~~~ kotlin\n[[x]]\n~~~~~  \n[[Сад]]",
            "````\n[[x]]\n```\n[[x]]\n~~~~\n[[x]]\n````\n[[Сад]]",
            "```\n[[x]]\n``` x\n[[x]]\n```\n[[Сад]]",
            // A backtick behind the run makes it inline code.
            "```[[x]]``` и [[Сад]]",
            // Inline code goes on in the next line.
            "`начало\n[[x]]\nконец` [[Сад]]",
            "``a ` b\n[[x]]`` [[Сад]]",
            "> `a\n> [[x]]` [[Сад]]",
            // It ends with its block, where a lone backtick is only a sign.
            "один ` знак\n\n[[Сад]] и ` ещё",
            "один ` знак\n \t\n[[Сад]] и ` ещё",
            "# один ` знак\n[[Сад]] и ` ещё",
            "один ` знак\n## [[Сад]] и ` ещё",
            "- один ` знак\n- [[Сад]] и ` ещё",
            "1. один ` знак\n2) [[Сад]] и ` ещё",
            "один ` знак\n> [[Сад]] и ` ещё",
            "один ` знак\n---\n[[Сад]] и ` ещё",
            "| ` | знак |\n| [[Сад]] | ` |",
            "один ` знак\n```\n[[x]]\n```\n[[Сад]] и ` ещё",
            "\\` знак [[Сад]] и ` ещё",
            // A quote has blocks of its own.
            "> один ` знак\n>\n> [[Сад]] и ` ещё",
            "> - один ` знак\n> - [[Сад]] и ` ещё",
            "> один ` знак\n>> [[Сад]] и ` ещё",
            "> [!note]\n> ```\n> [[x]]\n>\n> [[x]]\n> ````\n> [[Сад]]",
            "> ```\n> [[x]]\n[[Сад]]",
            "```\n> ```\n[[x]]\n```\n[[Сад]]",
            "> `a\n[[x]]` [[Сад]]",
        )
        for (text in cases + cases.map { it.replace("\n", "\r\n") }) assertEquals(listOf("Сад"), targets(text), text)
        assertEquals(emptyList(), targets("```\n[[x]]\n\n[[x]]"))
    }

    @Test fun linksIgnoreUnicodeForm() {
        vault.create("Мой ёж.md".decomposed(), "")
        workspace.rebuild()
        assertEquals(Resolution.FOUND, resolve(NoteLink("Мой ёж", null)).resolution)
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
        for (header in listOf(
            "type: task",
            "type: task\nstatus: [open]",
            "type: task\nstatus: other",
            "type: idea\nstatus: open",
            "status: open",
            "type: task\nstatus:",
        )) {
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
        assertEquals(Resolution.FOUND, resolve(NoteLink("Новый", null)).resolution)
    }

    @Test fun deletedAndExternallyChanged() {
        val original = disk.files.getValue(filename)
        for (text in listOf(null, original + "external")) {
            if (text == null) disk.files.remove(filename) else disk.files[filename] = text
            assertEquals(Status.CONFLICT, workspace.execute(command).status)
            assertEquals(text, disk.files[filename])
            if (text == null) {
                assertEquals(Status.OK, workspace.rebuild())
                assertNull(workspace.index!!.get(version.noteId))
            } else {
                assertEquals(Status.CONFLICT, workspace.rebuild())
                assertNull(workspace.index)
            }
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
            disk.fail = { if (after) it == "log" && disk.files[filename] != original else it == filename }
            val result = workspace.execute(command)
            assertEquals(Status.ACCESS, result.status)
            assertNull(result.event)
            assertNull(workspace.index)
            disk.fail = { false }
            assertEquals(Status.OK, workspace.rebuild())
            assertEquals(if (after) TaskStatus.DONE else TaskStatus.OPEN, workspace.index!!.get(version.noteId)!!.status)
        }
    }

    @Test fun exampleHasNothingToRepair() {
        val example = WorkingVault(WorkingTest.Disk()).also { assertEquals(Status.OK, it.initialize(Example).status) }
        val board = assertNotNull(BoardController(example.store).show("Forest", null).board)
        assertTrue(board.projects.all(board::hasDescription) && board.invalid.isEmpty() && board.loose.isEmpty())
        assertEquals(1, board.inbox.size)
        assertNotNull(board.destination)
    }
}
