package com.ifyou.axonory.storage

import com.ifyou.axonory.knowledge.NoteKind
import com.ifyou.axonory.notes.VaultResult
import com.ifyou.axonory.vault.Reason
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.views.BoardController
import com.ifyou.axonory.workflow.Delete
import com.ifyou.axonory.workflow.RemovalOutcome
import com.ifyou.axonory.workflow.Restore
import com.ifyou.axonory.workflow.Workspace
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TrashTest {
    private val both = listOf(false, true)
    private fun vault(disk: WorkingTest.Disk) = WorkingVault(disk).also { assertEquals(Status.OK, it.initialize(null).status) }
    private fun WorkingVault.add(path: String, text: String) = create(path, text).document!!.version!!
    private fun WorkingVault.items() = Workspace(this.store).trash().items!!
    private fun WorkingVault.texts() = buildMap {
        assertEquals(
            Status.OK,
            scan {
                put(it.path, listOfNotNull(it.properties.takeIf { p -> p.isNotEmpty() }, it.lead).joinToString(" "))
            }.status,
        )
    }
    private fun card(type: String, project: String) = "---\ntype: $type\nproject: $project\nstatus: open\n---\n"

    @Test fun deletedNoteComesBackWithIdentityAndHistory() = both.forEach { visible ->
        val disk = WorkingTest.Disk(visible)
        val vault = vault(disk)
        val old = vault.create("a.md", "one").document!!.save("two").document.version!!
        assertEquals(Status.OK, vault.delete(old).status)
        assertTrue(vault.list("").items.isEmpty() && vault.texts().isEmpty())
        assertNull(disk.files["/a.md"])
        assertEquals(Status.FAILED, vault.read("a.md").status)
        // The app may be installed again in between.
        val again = WorkingVault(disk)
        val item = again.items().single()
        assertEquals("two", item.heading)
        assertTrue(item.removed > 1_700_000_000_000 && !item.damaged)
        val back = again.restore(item.version).document!!
        assertEquals("two", back.body)
        assertEquals(old.noteId, back.version!!.noteId)
        assertNotEquals(old.revision, back.version!!.revision)
        assertEquals("one", again.previous(back.version!!).text)
        assertTrue(again.items().isEmpty())
        if (visible) assertEquals(setOf("index", "log", "/a.md", "${old.noteId}.0"), disk.files.keys)
    }

    @Test fun repeatedCommandsSucceedOnceAndStaleOnesAreRefused() = both.forEach { visible ->
        val vault = vault(WorkingTest.Disk(visible))
        val stale = vault.add("a.md", "one")
        val fresh = vault.read("a.md").document!!.save("two").document.version!!
        assertEquals(Status.CONFLICT, vault.delete(stale).status)
        assertEquals("two", vault.read("a.md").document!!.body)
        repeat(2) { assertEquals(Status.OK, vault.delete(fresh).status) }
        val item = vault.items().single().version
        assertEquals(Status.CONFLICT, vault.restore(fresh).status)
        assertEquals(Status.CONFLICT, vault.purge(fresh).status)
        repeat(2) { assertEquals("two", vault.restore(item).document!!.body) }
        assertEquals(Status.CONFLICT, vault.purge(item).status)
        assertEquals(setOf("a.md"), vault.texts().keys)
    }

    @Test fun unsavedTextAndOutsideEditsStopADeletion() = both.forEach { visible ->
        val disk = WorkingTest.Disk(visible)
        val vault = vault(disk)
        val doc = vault.create("a.md", "text").document!!
        assertTrue(doc.checkpoint("mine"))
        val refused = vault.delete(doc.version!!)
        assertEquals(Status.CONFLICT, refused.status)
        assertEquals(Reason.HAS_DRAFT, refused.problem?.reason)
        assertEquals("mine", vault.read("a.md").document!!.initial)
        assertTrue(doc.checkpoint(doc.body))
        disk.files[if (visible) "/a.md" else "${doc.version!!.noteId}.md"] = "outside"
        assertEquals(Status.CONFLICT, vault.delete(doc.version!!).status)
        assertContains(disk.files.values, "outside")
        assertTrue(vault.items().isEmpty())
    }

    @Test fun takenPathIsNeverReplaced() = both.forEach { visible ->
        val disk = WorkingTest.Disk(visible)
        val vault = vault(disk)
        assertEquals(Status.OK, vault.delete(vault.add("a.md", "first")).status)
        assertEquals(Status.OK, vault.delete(vault.add("a.md", "second")).status)
        vault.add("A.md", "third")
        for (item in vault.items()) assertEquals(Status.OK, vault.restore(item.version).status)
        val texts = vault.texts()
        assertEquals(setOf("first", "second", "third"), texts.values.toSet())
        assertEquals("third", texts["A.md"])
        assertContains(texts.keys, "a (restored).md")
        if (!visible) return@forEach
        // A file that the vault does not know has the same right to its name.
        assertEquals(Status.OK, vault.delete(vault.read("A.md").document!!.version!!).status)
        disk.files["/A.md"] = "foreign"
        assertTrue(vault.restore(vault.items().single().version).document!!.id.path.startsWith("A ("))
        assertEquals("foreign", disk.files["/A.md"])
    }

    @Test fun purgeLeavesOnlyAMark() = both.forEach { visible ->
        val disk = WorkingTest.Disk(visible)
        val vault = vault(disk)
        val old = vault.create("Тайна.md", "one").document!!.save("two").document.version!!
        assertEquals(Status.CONFLICT, vault.purge(old).status)
        vault.delete(old)
        val item = vault.items().single().version
        repeat(2) { assertEquals(Status.OK, vault.purge(item).status) }
        assertEquals(setOf("index", "log"), disk.files.keys)
        assertFalse(disk.files.values.any { "Тайна" in it })
        val again = WorkingVault(disk)
        assertTrue(again.items().isEmpty())
        assertEquals(Status.CONFLICT, again.restore(item).status)
        // A late retry of the command that made the note must not bring it back.
        assertEquals(Status.CONFLICT, again.createCommitted(old.noteId, "Тайна.md", "one").status)
        assertEquals(Status.OK, again.create("Тайна.md", "new").status)
    }

    /** Stop before every single write, then open the vault again. Exactly one copy of the text is left. */
    @Test fun anyInterruptionLeavesTheNoteInOnePlace() = both.forEach { visible ->
        fun interrupted(prepare: (WorkingVault) -> Version, work: (WorkingVault, Version) -> VaultResult, gone: Boolean = false): Int {
            var stop = 0
            while (true) {
                val disk = WorkingTest.Disk(visible)
                val target = vault(disk)
                val version = prepare(target)
                var writes = 0
                disk.fail = { writes++ >= stop }
                val status = work(target, version).status
                if (writes <= stop) return stop.also { assertEquals(Status.OK, status) }
                assertNotEquals(Status.OK, status, "step $stop")
                disk.fail = { false }
                val again = WorkingVault(disk)
                val live = again.texts().values
                val items = again.items()
                assertTrue(items.none { it.damaged }, "step $stop")
                assertEquals(if (gone && items.isEmpty()) 0 else 1, live.size + items.size, "step $stop")
                val left = disk.files.filterKeys { it !in setOf("index", "log") && !it.endsWith(".0") }
                assertEquals(live.size + items.size, left.size, "step $stop")
                assertTrue(left.values.all { it == "two" })
                assertEquals(Status.OK, again.create("later.md", "").status, "step $stop")
                items.singleOrNull()?.let { again.restore(it.version) }
                if (live.size + items.size == 1) {
                    // The history may be gone by now, saving goes on.
                    val note = again.read("a.md").document!!.save("three").also { assertTrue(it.success, "step $stop") }.document
                    assertTrue(note.save("four").success, "step $stop")
                }
                stop++
            }
        }
        fun WorkingVault.note() = create("a.md", "one").document!!.save("two").document.version!!
        fun WorkingVault.trashed() = note().let {
            delete(it)
            items().single().version
        }
        val moves = if (visible) 4 else 1
        assertEquals(moves, interrupted({ it.note() }, { v, n -> v.delete(n) }))
        assertEquals(moves, interrupted({ it.trashed() }, { v, n -> v.restore(n) }))
        assertEquals(4, interrupted({ it.trashed() }, { v, n -> v.purge(n) }, gone = true))
    }

    @Test fun outsideEditDuringAnInterruptedDeletionWins() {
        val disk = WorkingTest.Disk(true)
        val vault = vault(disk)
        val version = vault.add("a.md", "text")
        disk.fail = { it == "/a.md" }
        assertNotEquals(Status.OK, vault.delete(version).status)
        disk.fail = { false }
        disk.files["/a.md"] = "outside"
        val again = WorkingVault(disk)
        assertEquals("outside", again.texts()["a.md"])
        assertTrue(again.items().isEmpty())
        assertEquals(Status.OK, again.delete(again.read("a.md").document!!.version!!).status)
        assertEquals("outside", disk.files["${version.noteId}.trash"])
    }

    @Test fun failedPurgeKeepsTheNoteAndTheVaultUsable() {
        val disk = WorkingTest.Disk(true)
        val vault = vault(disk)
        vault.delete(vault.add("a.md", "text"))
        val item = vault.items().single().version
        disk.fail = { it.endsWith(".trash") }
        assertEquals(Status.ACCESS, vault.purge(item).status)
        assertEquals("text", vault.items().single().let { disk.files["${it.version.noteId}.trash"] })
        disk.fail = { false }
        assertEquals("text", vault.restore(item).document!!.body)
    }

    @Test fun damagedTextIsShownAndNotRestored() {
        val disk = WorkingTest.Disk(true)
        val vault = vault(disk)
        val id = vault.add("a.md", "text").also(vault::delete).noteId
        disk.files.remove("$id.trash")
        val item = vault.items().single()
        assertTrue(item.damaged)
        assertEquals(Status.CONFLICT, vault.restore(item.version).status)
        vault.add("b.md", "live")
        val copy = WorkingVault(WorkingTest.Disk(true))
        val made = copy.initializeFrom(vault)
        assertEquals(listOf("a.md"), made.skipped.map { it.path })
        assertEquals(setOf("b.md"), copy.texts().keys)
        assertTrue(copy.items().isEmpty())
        assertEquals(Status.OK, vault.purge(item.version).status)
    }

    @Test fun vaultsAreIsolatedAndCopiesKeepTheTrash() {
        val private = WorkingTest.Disk()
        val old = vault(private)
        old.delete(old.add("Вопрос?.md", "text"))
        old.delete(old.add("b.md", "secret"))
        old.purge(old.items().first { it.path == "b.md" }.version)
        val item = old.items().single().version
        val target = WorkingTest.Disk(true)
        val next = WorkingVault(target)
        assertEquals(Status.OK, next.initializeFrom(old).status)
        for (action in listOf(next::delete, next::restore, next::purge)) assertEquals(Status.CONFLICT, action(item).status)
        assertEquals("text", next.restore(next.items().single().version).document!!.body)
        assertEquals("text", target.files["/Вопрос-.md"])
        assertEquals(1, old.items().size)
        val out = mutableListOf<String>()
        old.exportTo(object : ExportTarget {
            override fun add(path: String, binary: Boolean, data: String?) = Status.OK.also { out += path }
        })
        assertTrue(out.isEmpty())
        old.add("c.md", "").let { old.read("c.md").document!!.checkpoint("draft") }
        assertEquals(listOf(1, 1, 1, 0), old.contents()!!.let { listOf(it.notes, it.drafts, it.trashed, it.attachments) })
        private.files["log"] = "damaged"
        assertNull(old.contents())
    }

    private fun projects(vault: WorkingVault) {
        for (name in listOf("Дом", "Сад")) vault.add("$name.md", card("project", name))
        vault.add("t.md", card("task", "Дом"))
        vault.add("n.md", card("note", "Дом"))
        vault.add("other.md", card("task", "Сад"))
    }

    @Test fun deletedProjectLeavesItsCards() = both.forEach { visible ->
        val vault = vault(WorkingTest.Disk(visible)).also(::projects)
        val before = vault.texts()
        val control = BoardController(vault.store)
        val board = control.show("Дом", null).board!!
        val project = board.description("Дом")!!.version
        val impact = board.impact(project.noteId)!!
        assertEquals(listOf(1, 1), listOf(impact.tasks, impact.notes))
        assertEquals(listOf("Сад"), impact.targets.map { it.project })
        assertNull(board.impact(board.openTasks.single().change.expected.noteId))
        val result = control.remove("Дом", Delete(project))
        assertTrue(result.done)
        assertEquals(before - "Дом.md", vault.texts())
        val after = result.result.board!!
        assertEquals("Дом", after.project)
        assertEquals(1, after.openTasks.size)
        assertFalse(after.hasDescription("Дом"))
        val item = control.trash().items!!.single()
        assertEquals(NoteKind.PROJECT to "Дом", item.type to item.heading)
        assertTrue(control.remove("Дом", Restore(item.version)).result.board!!.hasDescription("Дом"))
        assertEquals(before, vault.texts())
    }

    @Test fun cardsMoveBeforeTheirProjectIsDeleted() = both.forEach { visible ->
        val vault = vault(WorkingTest.Disk(visible)).also(::projects)
        val control = BoardController(vault.store)
        val board = control.show("Дом", null).board!!
        val command = Delete(board.description("Дом")!!.version, board.description("Сад")!!.version)
        // A draft on one of the cards stops the whole deletion, whatever has moved by then stays readable.
        val draft = vault.read("t.md").document!!.also { assertTrue(it.checkpoint("mine")) }
        val refused = control.remove("Дом", command)
        assertFalse(refused.done)
        assertEquals("t.md", (refused.outcome as RemovalOutcome.CardNotMoved).path)
        assertTrue(refused.result.board!!.hasDescription("Дом"))
        assertEquals("mine", vault.read("t.md").document!!.initial)
        assertTrue(draft.checkpoint(draft.body))
        val result = control.remove("Дом", command)
        assertTrue(result.done)
        assertTrue(control.remove("Дом", command).done)
        assertEquals(listOf("Сад"), result.result.board!!.projects)
        assertEquals(setOf("Сад.md", "t.md", "n.md", "other.md"), vault.texts().keys)
        assertTrue(vault.texts().values.none { "Дом" in it })
    }

    @Test fun restoredProjectMustNotDoubleAnother() {
        val vault = vault(WorkingTest.Disk(true)).also(::projects)
        val control = BoardController(vault.store)
        control.remove(null, Delete(control.show(null, null).board!!.description("Дом")!!.version))
        vault.add("Новый дом.md", card("project", "дом"))
        val refused = control.remove(null, Restore(control.trash().items!!.single().version))
        assertFalse(refused.done)
        assertIs<RemovalOutcome.ProjectExists>(refused.outcome)
        assertEquals(1, control.trash().items!!.size)
    }

    @Test fun deletedThoughtLeavesTheInbox() {
        val vault = vault(WorkingTest.Disk(true))
        val control = BoardController(vault.store)
        val row = control.show(null, control.capture("\n Купить лампу\nи провод")).board!!.inbox.single()
        val result = control.remove(null, Delete(row.expected))
        assertTrue(result.done && result.result.board!!.inbox.isEmpty())
        assertEquals("Купить лампу", control.trash().items!!.single().heading)
    }

    @Test fun purgeEvictsNoteFromDeviceCacheOnDisk() {
        val base = WorkingTest.Disk(visible = false)
        var cached: String? = null
        val stampedDisk = object : WorkingFiles by base, StampedFiles {
            override fun stamps(names: List<String>) = names.associateWith { "${base.files[it]?.hashCode()}" }
            override fun drafts() = base.files.keys.filter { it.endsWith(".draft") }
            override fun recall(): String? = cached
            override fun remember(data: String) {
                cached = data
            }
        }
        val managed = WorkingVault(stampedDisk).also { assertEquals(Status.OK, it.initialize(null).status) }
        val secret = managed.create("SecretPlan.md", "---\ntype: note\nstatus: inbox\n---\nTop secret body").document!!.version!!
        val ws = Workspace(managed.store)
        assertEquals(Status.OK, ws.rebuild())
        // Force a cache flush by triggering a scan on another note
        val kept = managed.create("Kept.md", "visible").document!!.version!!
        assertEquals(Status.OK, ws.rebuild())
        // Simulate persisted cache containing both notes before purge
        val rows = listOf(secret, kept)
        val known = rows.associate { v ->
            val text = base.files.getValue("${v.noteId}.md")
            v.noteId to Known(base.digest(text), "${text.hashCode()}", describe(v, text))
        }
        cached = NoteCache.encode(base.identity, base::digest, known)
        val beforePurge = requireNotNull(cached)
        assertTrue(beforePurge.contains("SecretPlan"))
        assertTrue(beforePurge.contains("Top secret body"))

        val fresh = WorkingVault(stampedDisk)
        assertEquals(Status.OK, fresh.delete(secret).status)
        val trashed = Workspace(fresh.store).trash().items!!.single().version
        assertEquals(Status.OK, fresh.purge(trashed).status)
        val afterPurge = requireNotNull(cached)
        assertFalse(afterPurge.contains("SecretPlan"), "purged path must not stay in notes.cache")
        assertFalse(afterPurge.contains("Top secret body"), "purged preview must not stay in notes.cache")
        assertTrue(afterPurge.contains("Kept"))
    }
}
