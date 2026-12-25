package com.ifyou.axonory.storage

import com.ifyou.axonory.knowledge.*
import com.ifyou.axonory.notes.*
import com.ifyou.axonory.vault.*
import com.ifyou.axonory.views.*
import com.ifyou.axonory.workflow.*
import kotlin.test.*

/** A vault whose notes are ordinary files in a folder of the user. */
class FolderTest {
    private val disk = WorkingTest.Disk(visible = true)
    private val vault = WorkingVault(disk).also { assertEquals(Status.OK, it.initialize(null).status) }
    private val doc = vault.create("a.md", "text").document!!
    private val id = doc.version!!.noteId

    /** The app was removed together with its drafts. Only the folder is left. */
    private fun reinstall(): WorkingVault {
        disk.files.keys.filter { it.endsWith(".draft") }.forEach(disk.files::remove)
        assertEquals(disk.identity, VaultFolder.identity(disk.files["index"]))
        return WorkingVault(disk)
    }

    @Test fun notesLieUnderTheirOwnNames() {
        assertEquals("text", disk.files["/a.md"])
        assertTrue(doc.save("text 2").success)
        assertEquals("text 2", disk.files["/a.md"])
        assertEquals(setOf("index", "/a.md", "$id.0"), disk.files.keys)
        assertEquals("text", disk.files["$id.0"])
    }

    @Test fun everythingConfirmedSurvivesReinstallation() {
        val board = BoardController(vault.store)
        board.show(null, CreateProject(Paths.document(vault.identity, "Сад.md")!!, "Сад"))
        val project = board.show("Сад", null).board!!.destination!!
        board.show("Сад", CreateTask(Paths.document(vault.identity, "Полив.md")!!, project, "Полив", Priority.HIGH))
        board.show("Сад", board.capture("мысль"))
        val saved = doc.save("saved").document
        assertTrue(saved.checkpoint("only a draft"))
        fun ids(from: WorkingVault) = buildMap { from.scan { version, text -> put(version, text) } }
        val before = ids(vault)
        val again = reinstall()
        assertEquals(before, ids(again))
        assertEquals("saved", again.read("a.md").document!!.initial)
        val restored = BoardController(again.store).show("Сад", null).board!!
        assertEquals(1, restored.openTasks.size)
        assertEquals(1, restored.inbox.size)
        assertEquals("text", again.previous(saved.version!!).text)
    }

    @Test fun identityComesOnlyFromAFolderRegistry() {
        val private = WorkingTest.Disk()
        WorkingVault(private).initialize(null)
        for (index in listOf(null, "", "a\nb", "a\nSBV2\tb\n", private.files["index"])) assertNull(VaultFolder.identity(index))
        disk.files["index"] = disk.files["index"]!!.replace("a.md", "b.md")
        assertEquals(Status.FAILED, WorkingVault(disk).list("").status)
        assertEquals("text", disk.files["/a.md"])
    }

    @Test fun existingRegistryIsNeverReplaced() {
        val before = disk.files.toMap()
        assertEquals(Status.CONFLICT, WorkingVault(disk).initialize(null).status)
        assertEquals(before, disk.files)
    }

    @Test fun unknownFilesStayUntouched() {
        disk.files["/foreign.md"] = "foreign"
        val created = vault.create("foreign.md", "mine")
        assertEquals(Status.CONFLICT, created.status)
        assertEquals("foreign.md", created.problem?.path)
        assertEquals(Status.CONFLICT, vault.rename(doc.version!!, "foreign.md").status)
        assertEquals("foreign", disk.files["/foreign.md"])
        assertEquals(listOf("a.md"), vault.list("").items.map { it.name })
    }

    @Test fun outsideEditWithoutDraftBecomesARevision() {
        disk.files["/a.md"] = "outside"
        val open = vault.read("a.md").document!!
        assertFalse(open.conflict)
        assertEquals("outside", open.body)
        assertEquals(id, open.version!!.noteId)
        assertNotEquals(doc.version!!.revision, open.version!!.revision)
        assertTrue(open.save("next").success)
        assertEquals("outside", disk.files["$id.0"])
    }

    @Test fun outsideEditNeverLosesADraft() {
        assertTrue(doc.checkpoint("mine"))
        disk.files["/a.md"] = "outside"
        vault.scan { _, text -> assertEquals("outside", text) }
        val open = vault.read("a.md").document!!
        assertTrue(open.conflict)
        assertEquals("mine", open.initial)
        assertEquals(Status.CONFLICT, open.save("mine").status)
        assertEquals("outside", disk.files["/a.md"])
        assertTrue(open.saveCopy("mine").success)
        assertEquals("outside", vault.read("a.md").document!!.body)
    }

    @Test fun openSessionTurnsIntoAConflictAfterAScan() {
        disk.files["/a.md"] = "outside"
        vault.scan { _, _ -> }
        assertTrue(doc.checkpoint(doc.body) && !doc.conflict)
        assertTrue(doc.checkpoint("mine"))
        assertTrue(doc.conflict)
        assertEquals(Status.CONFLICT, doc.save("mine!").status)
        assertEquals("outside", disk.files["/a.md"])
        val again = WorkingVault(disk).read("a.md").document!!
        assertEquals("mine!", again.initial)
        assertEquals("outside", again.acceptDisk().document.body)
    }

    @Test fun missingAndUnreadableNotesDoNotHideTheRest() {
        vault.create("b.md", "---\ntype: note\nstatus: inbox\n---\nмысль")
        disk.files.remove("/a.md")
        val board = BoardController(vault.store).show(null, null).board!!
        assertEquals(1, board.inbox.size)
        assertEquals("a.md", board.unread.single().path)
        // The file may only be late, for example in a synchronized folder.
        disk.files["/a.md"] = "text"
        assertTrue(BoardController(vault.store).show(null, null).board!!.unread.isEmpty())
        assertEquals(id, vault.read("a.md").document!!.version!!.noteId)
    }

    @Test fun commandAfterAnOutsideEditKeepsBothChanges() {
        val board = BoardController(vault.store)
        board.show(null, CreateProject(Paths.document(vault.identity, "Сад.md")!!, "Сад"))
        val project = board.show("Сад", null).board!!.destination!!
        board.show("Сад", CreateTask(Paths.document(vault.identity, "Полив.md")!!, project, "Полив", Priority.HIGH))
        val stale = board.show("Сад", null).board!!.openTasks.single().change
        disk.files["/Полив.md"] += "строка\n"
        assertNull(board.show("Сад", stale).board)
        val fresh = board.show("Сад", null).board!!.openTasks.single().change
        assertEquals(1, board.show("Сад", fresh).board!!.doneTasks.size)
        assertContains(disk.files["/Полив.md"]!!, "строка")
        assertContains(disk.files["/Полив.md"]!!, "status: done")
    }

    @Test fun moveKeepsIdentityAndHistory() {
        val saved = doc.save("second").document
        val moved = vault.rename(saved.version!!, "b.md").document!!
        assertEquals(id, moved.version!!.noteId)
        assertEquals("second", disk.files["/b.md"])
        assertNull(disk.files["/a.md"])
        assertEquals("text", vault.previous(moved.version!!).text)
    }

    /** Stop before every single write of a create, a save and a move, then open the folder again. */
    @Test fun anyInterruptionLeavesOneReadableNote() {
        fun interrupted(work: (WorkingVault) -> Unit): Int {
            var stop = 0
            while (true) {
                val copy = WorkingTest.Disk(visible = true)
                val target = WorkingVault(copy).also { it.initialize(null) }
                target.create("a.md", "text")
                var writes = 0
                copy.fail = { writes++ >= stop }
                work(target)
                if (writes <= stop) return stop
                copy.fail = { false }
                val again = WorkingVault(copy)
                val texts = mutableMapOf<String, String>()
                val result = again.scan { version, text -> texts[version.address.path] = text }
                assertEquals(Status.OK, result.status, "step $stop")
                assertTrue(result.skipped.isEmpty(), "step $stop")
                assertEquals(texts, copy.files.filterKeys { it.startsWith("/") }.mapKeys { it.key.drop(1) }, "step $stop")
                assertTrue("text" in texts.values || "new" in texts.values)
                assertEquals(Status.OK, again.create("later.md", "").status, "step $stop")
                stop++
            }
        }
        assertEquals(3, interrupted { it.create("b.md", "other") })
        assertEquals(6, interrupted { it.read("a.md").document!!.save("new") })
        assertEquals(4, interrupted { it.rename(it.read("a.md").document!!.version!!, "b.md") })
    }

    @Test fun moveInterruptedByAnOutsideEditKeepsTheEdit() {
        for (path in listOf("/a.md", "/b.md")) {
            val copy = WorkingTest.Disk(visible = true)
            val target = WorkingVault(copy).also { it.initialize(null) }
            val version = target.create("a.md", "text").document!!.version!!
            copy.fail = { it == "/a.md" }
            assertNotEquals(Status.OK, target.rename(version, "b.md").status)
            copy.fail = { false }
            assertEquals("text", copy.files["/b.md"])
            copy.files[path] = "outside"
            val texts = mutableListOf<String>()
            WorkingVault(copy).scan { _, text -> texts += text }
            assertContains(copy.files.values, "outside")
            assertEquals(if (path == "/a.md") "outside" else "text", texts.single())
        }
    }

    @Test fun outsideEditAfterAnInterruptionDoesNotBlockTheVault() {
        disk.fail = { it == "/a.md" }
        assertFalse(doc.save("mine").success)
        disk.fail = { false }
        disk.files["/a.md"] = "outside"
        val open = WorkingVault(disk).read("a.md").document!!
        assertTrue(open.conflict)
        assertEquals("mine", open.initial)
        assertEquals("outside", disk.files["/a.md"])
    }

    @Test fun folderWithoutWriteAccessStaysReadable() {
        disk.files["/a.md"] = "outside"
        val before = disk.files.toMap()
        disk.fail = { true }
        val again = WorkingVault(disk)
        val texts = mutableListOf<String>()
        assertEquals(Status.OK, again.scan { version, text -> assertEquals(doc.version, version); texts += text }.status)
        assertEquals(listOf("outside"), texts)
        assertEquals("outside", again.read("a.md").document!!.body)
        assertEquals(before, disk.files)
        disk.fail = { false }
        assertFalse(again.read("a.md").document!!.conflict)
    }

    @Test fun exportTakesWhatTheFolderHolds() {
        disk.files["/a.md"] = "outside"
        val gone = vault.create("b.md", "").document!!
        disk.files.remove("/${gone.id.path}")
        val out = mutableMapOf<String, String?>()
        val result = vault.exportTo(object : ExportTarget {
            override fun add(path: String, binary: Boolean, data: String?) = Status.OK.also { out[path] = data }
        })
        assertEquals(mapOf<String, String?>("a.md" to "outside"), out)
        assertEquals(listOf("b.md"), result.skipped.map { it.path })
    }

    @Test fun missingFolderIsNotATakenPath() {
        val problem = vault.create("Нет/a.md", "").problem!!
        assertEquals("Нет" to Reason.FOLDER_MISSING, problem.path to problem.reason)
    }

    @Test fun namesMustSuitEverySystem() {
        for (name in listOf(".a.md", "a?.md", "a:b.md", "b|.md")) {
            val result = vault.create(name, "")
            assertEquals(Status.FAILED, result.status, name)
            assertEquals(name, result.problem?.path)
            assertTrue(FolderNames.valid(FolderNames.portable(name)))
        }
        assertEquals(Status.FAILED, vault.create(".axonory/a.md", "").status)
        assertEquals("Что дальше-.md", FolderNames.portable("Что дальше?.md"))
        assertEquals("a---", FolderNames.portable("a. ."))
    }

    @Test fun privateVaultMovesIntoAFolderWithItsIds() {
        val private = WorkingTest.Disk()
        val old = WorkingVault(private).also { it.initialize(null) }
        val kept = old.create("Вопрос?.md", "a").document!!.version!!.noteId
        val gone = old.create("gone.md", "b").document!!.version!!.noteId
        private.files.remove("$gone.md")
        val before = private.files.toMap()
        val target = WorkingTest.Disk(visible = true)
        val next = WorkingVault(target)
        val result = next.initializeFrom(old)
        assertEquals(Status.OK, result.status)
        assertEquals(listOf("gone.md"), result.skipped.map { it.path })
        assertEquals(listOf("Вопрос?.md"), result.renamed.map { it.path })
        assertEquals(1, result.renamed.size)
        assertEquals(kept, next.read("Вопрос-.md").document!!.version!!.noteId)
        assertEquals("a", target.files["/Вопрос-.md"])
        assertEquals(before, private.files)
        assertNotEquals(old.identity, next.identity)
    }
}
