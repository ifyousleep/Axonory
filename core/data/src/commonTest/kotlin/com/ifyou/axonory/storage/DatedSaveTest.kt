package com.ifyou.axonory.storage

import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.notes.Document
import com.ifyou.axonory.notes.OpenNotice
import com.ifyou.axonory.notes.SaveReply
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.workflow.Capture
import com.ifyou.axonory.workflow.ChangePriority
import com.ifyou.axonory.workflow.ChangeStatus
import com.ifyou.axonory.workflow.Classification
import com.ifyou.axonory.workflow.CreateProject
import com.ifyou.axonory.workflow.CreateTask
import com.ifyou.axonory.workflow.NoteField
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
import kotlin.time.Instant

/** Dates of notes in a vault whose clock goes on by an hour every time it is asked. */
class DatedSaveTest {
    private var hour = 8
    private var broken = false
    private fun now(): Instant {
        check(!broken)
        return Instant.parse(at(++hour))
    }

    private fun at(hour: Int) = "2027-01-01T${hour.toString().padStart(2, '0')}:00:00Z"
    private fun vaultOn(files: WorkingFiles) = WorkingVault(files, ::now)
    private val disk = WorkingTest.Disk(visible = true)
    private val vault = vaultOn(disk).also { assertEquals(Status.OK, it.initialize(null).status) }
    private fun text(path: String) = disk.files.getValue("/$path")
    private fun Document.saved(value: String) = save(value).also { assertEquals(SaveReply.SAVED, it.reply) }.document
    private fun dates(created: Int?, updated: Int) = listOfNotNull(
        created?.let { "created: '${at(it)}'\n" },
        "updated: '${at(updated)}'\n",
    ).joinToString("")

    @Test fun onlyAnEditOfTheUserTakesTheTime() {
        val first = vault.create("a.md", "# A\n").document!!
        assertEquals("---\n${dates(9, 9)}---\n# A\n", text("a.md"))
        assertEquals("# A\n", first.body)
        // Typing, a draft and the way back are no edits yet.
        assertTrue(first.checkpoint("# B\n") && first.checkpoint("# A\n"))
        assertEquals(SaveReply.UNCHANGED, first.save("# A\n").reply)
        assertEquals(SaveReply.DISCARDED, first.also { it.checkpoint("x") }.discard().reply)
        assertEquals("---\n${dates(9, 9)}---\n# A\n", text("a.md"))
        val second = vault.read("a.md").document!!.saved("# B\n")
        assertEquals("---\n${dates(9, 10)}---\n# B\n", text("a.md"))
        // Neither another name, nor the trash, nor a reader is an edit.
        val moved = vault.rename(second.version!!, "b.md").document!!
        assertEquals(Status.OK, vault.delete(moved.version!!).status)
        val restored = vault.restore(moved.version!!.let { version -> vault.trashed().single { it.noteId == version.noteId } })
        assertEquals(Status.OK, restored.status)
        vaultOn(disk).scan { }
        assertEquals("---\n${dates(9, 10)}---\n# B\n", text("b.md"))
        assertEquals(10, hour)
    }

    private fun WorkingVault.trashed() = buildList { trash { version, _, _ -> add(version) } }

    @Test fun aNoteOfAnotherProgramIsLeftAloneUntilItIsEdited() {
        val raw = "---\ncreated: 2026-12-01\ntags: [сад]\n---\nтекст"
        vault.seed("a.md", "")
        disk.files["/a.md"] = raw
        val open = vault.read("a.md").document!!
        assertEquals(raw, text("a.md"))
        open.saved("текст!")
        assertEquals(raw.replace("created", "updated: '${at(9)}'\ncreated") + "!", text("a.md"))
        // A date that is not ours to rewrite stays.
        disk.files["/a.md"] = raw.replace("created", "updated: вчера\ncreated")
        vault.read("a.md").document!!.saved("иначе")
        assertEquals(raw.replace("created", "updated: вчера\ncreated").replace("текст", "иначе"), text("a.md"))
        assertEquals(9, hour)
    }

    @Test fun theHeaderThatASaveAddsStaysOutOfSight() {
        val note = vault.seed("a.md", "text").document!!.saved("typed")
        assertEquals("typed" to false, note.body to note.source)
        assertEquals("---\n${dates(null, 9)}---\ntyped", text("a.md"))
        // Also when only recovery finds out that the text was saved.
        disk.fail = { it.endsWith(".draft") && "more" in text("a.md") }
        assertEquals(SaveReply.UNCONFIRMED, note.save("more").reply)
        disk.fail = { false }
        val open = vaultOn(disk).read("a.md").document!!
        assertEquals(Triple("more", false, null), Triple(open.initial, open.source, open.notice))
        // A header that the user has typed is there to be seen, with the new line.
        val typed = vault.seed("b.md", "").document!!.saved("---\ntags: [a]\n---\nx")
        assertTrue(typed.source)
        assertEquals(text("b.md"), typed.body)
    }

    /** Stop before every write of a save. Whoever repeats it, now or later, publishes the same bytes under the same revision. */
    @Test fun aRepeatedSaveKeepsItsTimeAndRevision() {
        for (visible in listOf(true, false)) for (restart in listOf(true, false)) repeatedSave(visible, restart)
    }

    private fun repeatedSave(visible: Boolean, restart: Boolean) {
        val seen = mutableSetOf<String>()
        var stop = 0
        while (true) {
            val copy = WorkingTest.Disk(visible)
            val target = vaultOn(copy).also { it.initialize(null) }
            val before = "---\ncreated: '${at(1)}'\n---\n"
            val doc = target.seed("a.md", before + "text").document!!
            val id = doc.version!!.noteId
            val name = if (visible) "/a.md" else "$id.md"
            hour = 8
            var writes = 0
            copy.fail = { writes++ >= stop }
            val done = doc.save("new").success
            copy.fail = { false }
            if (done) break
            val open = if (restart) vaultOn(copy).read("a.md").document!! else doc
            val after = "---\nupdated: '${at(if (stop == 0) 10 else 9)}'\ncreated: '${at(1)}'\n---\nnew"
            if (restart && stop == 0) {
                assertEquals("text", open.initial)
            } else if (open.initial == "new" && open.body == "new") {
                assertEquals(after, copy.files[name])
            } else {
                val prepared = copy.files["$id.draft"]?.let(Draft::read)?.record?.prepared
                val saved = open.save("new")
                assertEquals(SaveReply.SAVED, saved.reply, "step $stop")
                assertEquals(after, copy.files[name], "step $stop")
                if (prepared != null) assertEquals(prepared.operation, saved.document.version!!.revision)
                // The previous version was not pushed out by the repetition.
                assertEquals(before + "text", target.previous(saved.document.version!!).text, "step $stop")
                assertEquals("new", saved.document.body)
            }
            if (!(restart && stop == 0)) assertNull(copy.files["$id.draft"])
            seen += copy.files.getValue(name)
            stop++
        }
        assertEquals(6, stop)
    }

    @Test fun aNewTextAfterAnInterruptionGetsItsOwnTime() {
        val doc = vault.seed("a.md", "---\ntags: []\n---\ntext").document!!
        disk.fail = { it == "/a.md" }
        assertEquals(SaveReply.NO_ACCESS, doc.save("one").reply)
        disk.fail = { false }
        assertTrue(doc.checkpoint("two"))
        assertNull(Draft.read(disk.files.getValue("${doc.version!!.noteId}.draft")).record.prepared)
        doc.saved("two")
        assertEquals("---\n${dates(null, 10)}tags: []\n---\ntwo", text("a.md"))
    }

    @Test fun withoutAClockTheTextIsNotLost() {
        val doc = vault.seed("a.md", "text").document!!
        assertTrue(doc.checkpoint("typed"))
        broken = true
        assertFalse(doc.save("typed").success)
        assertEquals("typed", vaultOn(disk).read("a.md").document!!.initial)
        assertEquals("text", text("a.md"))
        broken = false
        doc.saved("typed")
    }

    /** The source shows the date, so a text that was typed on during the save still has the old one. */
    @Test fun typingOnInTheSourceDuringASave() {
        vault.create("a.md", "text")
        val doc = vault.readSource("a.md").document!!
        val submitted = doc.body + " 1"
        val next = doc.saved(submitted)
        assertEquals("---\n${dates(9, 10)}---\ntext 1", next.body)
        val typed = "$submitted and on"
        assertTrue(next.checkpoint(next.rebase(typed)))
        // The draft is an ordinary edit of the saved text and not an edit of its date.
        assertEquals(next.body + " and on", vaultOn(disk).readSource("a.md").document!!.initial)
        val last = next.saved(next.rebase(typed))
        assertEquals("---\n${dates(9, 11)}---\ntext 1 and on", last.body)
        // Who goes back to what was saved has nothing to save.
        assertEquals(next.body, next.rebase(submitted))
        assertEquals(last.body, last.rebase(last.body))
        // A date that the user has changed meanwhile is theirs, and so is a header that was taken away.
        for (mine in listOf(typed.replace("updated: '${at(9)}'", "updated: 2020-01-01"), "text 1 and on")) {
            assertNotEquals(typed, mine)
            assertEquals(mine, next.rebase(mine))
        }
    }

    /** The save has reached the file, but nobody could say so. The same session goes on, and its editor shows the former date
     * until a save is confirmed. */
    @Test fun typingOnInTheSourceAfterAnUnconfirmedSave() {
        vault.create("a.md", "text")
        val doc = vault.readSource("a.md").document!!
        fun unconfirmed(value: String) {
            disk.fail = { it.endsWith(".draft") && value.substringAfterLast('\n') in text("a.md") }
            assertEquals(SaveReply.UNCONFIRMED, doc.save(value).reply)
            disk.fail = { false }
        }
        val typed = doc.body + " 1"
        unconfirmed(typed)
        assertTrue(doc.checkpoint("$typed 2"))
        assertEquals("---\n${dates(9, 10)}---\ntext 1 2", vaultOn(disk).readSource("a.md").document!!.initial)
        unconfirmed("$typed 2")
        assertTrue(doc.checkpoint("$typed 2 3"))
        assertEquals("---\n${dates(9, 11)}---\ntext 1 2 3", vaultOn(disk).readSource("a.md").document!!.initial)
        val saved = doc.saved("$typed 2 3")
        assertEquals("---\n${dates(9, 12)}---\ntext 1 2 3", saved.body)
        // Now the editor shows the new date, and the former one is an edit.
        assertEquals("$typed 2 3", saved.saved("$typed 2 3").body)
    }

    @Test fun aDateMayMakeTheNoteTooLong() {
        val doc = vault.seed("a.md", "x").document!!
        val longest = "a".repeat(NOTE_LIMIT - "---\n${dates(null, 9)}---\n".length)
        assertEquals(SaveReply.TOO_LARGE, doc.save(longest + "a").reply)
        assertEquals("x", text("a.md"))
        assertEquals(longest + "a", vaultOn(disk).read("a.md").document!!.initial)
        doc.saved(longest)
        assertEquals(NOTE_LIMIT, text("a.md").length)
    }

    /** The same bytes came back from outside. Nobody knows what happened in between, so the user decides. */
    @Test fun theSameTextUnderAnotherRevisionIsNoProof() {
        val doc = vault.seed("a.md", "text").document!!
        val draft = Draft(
            DocumentCheckpoint(
                CheckpointBinding.Managed(doc.version!!.noteId, "a.md", uuid()),
                "text",
                EditorInput(EditorMode.BODY, "mine"),
            ),
        )
        disk.files["${doc.version!!.noteId}.draft"] = draft.data
        val open = vault.read("a.md").document!!
        assertEquals(Triple(true, "mine", OpenNotice.FILE_CHANGED), Triple(open.conflict, open.initial, open.notice))
        // An ordinary save does not decide for the user, not even with more text or after a restart.
        val before = text("a.md")
        for (restart in listOf(false, true)) {
            val session = if (restart) vaultOn(disk).read("a.md").document!! else open
            for (value in listOf("mine", "mine too")) {
                assertEquals(SaveReply.CONFLICT, session.save(value).reply)
                assertEquals(before, text("a.md"))
                val kept = Draft.read(disk.files.getValue("${doc.version!!.noteId}.draft")).record
                assertEquals(value to draft.record.revision, kept.editor.buffer to kept.revision)
            }
        }
        // The choice does.
        val last = vaultOn(disk).read("a.md").document!!
        assertTrue(last.conflict)
        val copy = last.saveCopy(last.initial)
        assertEquals(SaveReply.COPIED to "mine too", copy.reply to copy.document.body)
        assertFalse(vaultOn(disk).read("a.md").document!!.conflict)
    }

    /** The file went to another text and back while the note was open. */
    @Test fun aSessionOfAnEarlierRevisionDoesNotSaveOverTheSameText() {
        val doc = vault.seed("a.md", "text").document!!
        for (value in listOf("other", "text")) {
            disk.files["/a.md"] = value
            assertEquals(value, vault.read("a.md").document!!.body)
        }
        val outcome = doc.save("mine")
        assertEquals(SaveReply.CONFLICT to "text", outcome.reply to text("a.md"))
        assertEquals("mine" to true, vaultOn(disk).read("a.md").document!!.let { it.initial to it.conflict })
    }

    /** Whoever sees the new date and types the former one means it. */
    @Test fun aFormerDateTypedByHandStays() {
        vault.create("a.md", "text")
        val former = vault.readSource("a.md").document!!
        val saved = former.saved(former.body + " 1")
        val mine = saved.body.replace("updated: '${at(10)}'", "updated: '${at(9)}'")
        assertNotEquals(saved.body, mine)
        assertTrue(saved.checkpoint(mine))
        assertEquals(mine, vaultOn(disk).readSource("a.md").document!!.initial)
        val last = saved.saved(mine)
        assertEquals(mine to mine, text("a.md") to last.body)
        // With that date left alone, the next edit is dated as ever.
        assertEquals("---\n${dates(9, 11)}---\ntext 1 2", last.saved("$mine 2").body)
    }

    @Test fun aDraftThatCannotBeReadKeepsItsNoteClosed() {
        val doc = vault.seed("a.md", "text").document!!
        val other = vault.seed("b.md", "text").document!!
        assertTrue(other.checkpoint("mine"))
        val name = "${doc.version!!.noteId}.draft"
        for (bad in listOf("SB1 4 4\ntextmine", "", disk.files.getValue("${other.version!!.noteId}.draft"))) {
            disk.files[name] = bad
            val before = disk.files.toMap()
            assertEquals(Status.FAILED, vaultOn(disk).read("a.md").status)
            assertFalse(doc.save("mine").success)
            assertEquals(before, disk.files)
        }
    }

    @Test fun commandsDateTheirNoteOnceAndUndoBringsTheThoughtBack() {
        val ws = Workspace(vault.store)
        fun path(name: String) = Paths.document(vault.identity, name)!!
        val project = ws.execute(CreateProject(path("Дом.md"), "Дом")).saved!!
        assertEquals(8, hour)
        assertFalse("created" in text("Дом.md"))
        val task = ws.execute(CreateTask(path("Чай.md"), project, "Чай", Priority.LOW)).saved!!
        val before = text("Чай.md")
        assertTrue(before.startsWith("---\n${dates(9, 9)}type: task\n"))
        val done = ws.execute(ChangeStatus(task, TaskStatus.DONE)).event!!.saved
        val open = ws.execute(ChangeStatus(done, TaskStatus.OPEN)).event!!.saved
        assertEquals(before.replace(dates(9, 9), dates(9, 11)), text("Чай.md"))
        val bare = ws.execute(ChangePriority(open, null)).saved!!
        ws.execute(ChangePriority(bare, Priority.LOW)).saved!!
        assertEquals(before.replace(dates(9, 9), dates(9, 13)), text("Чай.md"))

        val capture = Capture(vault.identity, "мысль")
        val thought = ws.execute(capture).saved!!
        val raw = text(thought.address.path)
        assertEquals("---\n${dates(14, 14)}type: note\nstatus: inbox\n---\nмысль", raw)
        val filed = ws.execute(Triage(thought, project, Classification.TASK, "Мысль", Priority.HIGH, "Мысль.md")).saved!!
        assertTrue(dates(14, 15) in text("Мысль.md"))
        val back = ws.execute(UndoTriage(filed, thought.address.path)).saved!!
        assertEquals(raw, text(back.address.path))
        // One word more, and it is not the note that the filing has left.
        val again = ws.execute(Triage(back, project, Classification.TASK, "Мысль")).saved!!
        vault.read(again.address.path).document!!.saved("мысль дальше")
        assertEquals(Status.OK, ws.rebuild())
        val edited = ws.index!!.get(again.noteId)!!.version
        assertNull(ws.execute(UndoTriage(edited, thought.address.path)).saved)
        assertEquals(17, hour)
    }

    @Test fun theSameValueIsNoChange() {
        val note = vault.store.let { store ->
            vault.seed("a.md", "---\ntype: task\nstatus: open\n---\n")
            buildList { store.scan(null) { add(it) } }.single()
        }
        val before = disk.files.toMap()
        val same = vault.store.change(note, mapOf(NoteField.STATUS to "open"))
        assertEquals(Status.OK to note.version, same.status to assertNotNull(same.note).version)
        assertEquals(before, disk.files)
        assertEquals(8, hour)
        assertNotEquals(note.version, vault.store.change(note, mapOf(NoteField.STATUS to "done")).note?.version)
    }
}
