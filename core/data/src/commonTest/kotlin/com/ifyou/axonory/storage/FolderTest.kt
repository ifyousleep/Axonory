package com.ifyou.axonory.storage

import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.vault.FolderNames
import com.ifyou.axonory.vault.Item
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Reason
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.views.BoardController
import com.ifyou.axonory.views.BoardReply
import com.ifyou.axonory.workflow.CreateProject
import com.ifyou.axonory.workflow.CreateTask
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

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
        assertEquals(setOf("index", "log", "/a.md", "$id.0"), disk.files.keys)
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
        fun ids(from: WorkingVault) = buildMap { from.scan { put(it.version, it) } }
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
        for (index in listOf(null, "", "a\nb", "a\nSBV3\tfolder\tb\t1", private.files["index"])) assertNull(VaultFolder.identity(index))
        disk.files["log"] = disk.files.getValue("log").replace("a.md", "b.md")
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
        vault.scan { assertEquals("outside", it.lead) }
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
        vault.scan { }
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
        val refused = board.show("Сад", stale)
        assertEquals(BoardReply.REFUSED, refused.reply)
        // The lists stay in sight and already know the edit.
        assertNotEquals(stale, refused.board!!.openTasks.single().change)
        val fresh = board.show("Сад", null).board!!.openTasks.single().change
        assertEquals(1, board.show("Сад", fresh).board!!.doneTasks.size)
        assertContains(disk.files.getValue("/Полив.md"), "строка")
        assertContains(disk.files.getValue("/Полив.md"), "status: done")
    }

    @Test fun refusedCommandTellsTheReasonAndKeepsTheLists() {
        val board = BoardController(vault.store)
        val created = board.show(null, CreateProject(Paths.document(vault.identity, "a.md")!!, "Сад"))
        assertFalse(created.confirmed)
        assertEquals("a.md" to Reason.PATH_TAKEN, created.refusal?.let { it.path to it.reason })
        assertNotNull(created.board)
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
                val result = again.scan { texts[it.path] = it.lead!! }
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
            WorkingVault(copy).scan { texts += it.lead!! }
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
        assertEquals(
            Status.OK,
            again.scan {
                assertEquals(doc.version, it.version)
                texts += it.lead!!
            }.status,
        )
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

    @Test fun namesThatBecomeTheSameAreCopiedApart() {
        val private = WorkingTest.Disk()
        val old = WorkingVault(private)
        val long = "д".repeat(58)
        assertEquals(
            Status.OK,
            old.initialize(object : ImportSource {
                override fun legacy(path: String) = FileValue(null)
                override fun childrenAt(folder: String) = when (folder) {
                    "" -> listOf(
                        Item("a?.md", false), Item("a:.md", false), Item("a-.md", false), Item(" .md", false),
                        Item("Дом?", true), Item("Дом:", true), Item("$long?.md", false), Item("$long:.md", false), Item("b.md ", false),
                    )

                    else -> listOf(Item("c.md", false))
                }
                override fun load(path: String, binary: Boolean) = path
            }).status,
        )
        val target = WorkingTest.Disk(visible = true)
        val next = WorkingVault(target)
        val result = next.initializeFrom(old)
        assertEquals(Status.OK, result.status, "${result.problem}")
        assertTrue(result.skipped.isEmpty())
        fun file(path: String) = target.files["/$path"]
        // The name that was fine from the start is kept.
        assertEquals("a-.md", file("a-.md"))
        assertEquals(setOf("a?.md", "a:.md"), setOf(file("a- 2.md"), file("a- 3.md")))
        assertEquals(" .md", file("-.md"))
        assertEquals("b.md ", file("b.md-"))
        assertEquals(setOf("Дом?/c.md", "Дом:/c.md"), setOf(file("Дом-/c.md"), file("Дом- 2/c.md")))
        assertEquals(2, target.files.keys.count { it.startsWith("/д") })
        var notes = 0
        assertEquals(Status.OK, WorkingVault(target).scan { notes++ }.status)
        assertEquals(8, notes)
    }

    /** The name was free a moment ago. The file of somebody else stays theirs. */
    @Test fun fileThatTakesTheNameFirstDoesNotBecomeTheNote() {
        val racing = object : WorkingFiles by disk {
            override fun put(name: String, expected: String?, value: String?): Status {
                if (name == "/b.md") disk.files[name] = "foreign"
                return disk.put(name, expected, value)
            }
        }
        val result = WorkingVault(racing).create("b.md", "mine")
        assertEquals(Status.CONFLICT to Reason.FILE_EXISTS, result.status to result.problem?.reason)
        assertEquals(listOf("a.md"), WorkingVault(disk).list("").items.map { it.name })
        assertEquals("foreign", disk.files["/b.md"])
    }

    @Test fun lostPreviousVersionDoesNotBlockTheVault() {
        disk.fail = { it == "log" && disk.files["/a.md"] == "text 2" }
        assertFalse(doc.save("text 2").success)
        disk.fail = { false }
        disk.files.remove("$id.0")
        val again = WorkingVault(disk)
        assertEquals(1, again.list("").items.size)
        val open = again.read("a.md").document!!
        assertEquals("text 2", open.initial)
        assertNull(again.previous(open.version!!).text)
        assertTrue(open.save("text 3").success)
    }

    @Test fun interruptedStepStaysReadableInAFolderThatCannotBeWritten() {
        disk.fail = { it == "log" && disk.files["/a.md"] == "text 2" }
        assertFalse(doc.save("text 2").success)
        disk.fail = { true }
        val before = disk.files.toMap()
        val again = WorkingVault(disk)
        assertEquals(listOf("a.md"), again.list("").items.map { it.name })
        var text: String? = null
        assertEquals(Status.OK, again.scan { text = it.lead }.status)
        assertEquals("text 2", text)
        assertEquals(before, disk.files)
        assertNotEquals(Status.OK, again.create("b.md", "").status)
        disk.fail = { false }
        assertEquals("text 2", WorkingVault(disk).read("a.md").document!!.initial)
    }

    @Test fun choiceOfTheDiskIsFinishedAfterTheDraftCouldNotBeRemoved() = listOf(false, true).forEach { missing ->
        val disk = WorkingTest.Disk(visible = true)
        val vault = WorkingVault(disk).also { it.initialize(null) }
        val doc = vault.create("a.md", "text").document!!
        assertTrue(doc.checkpoint("mine"))
        if (missing) disk.files.remove("/a.md") else disk.files["/a.md"] = "outside"
        val open = vault.read("a.md").document!!
        disk.fail = { it.endsWith(".draft") }
        assertFalse(open.acceptDisk().success)
        disk.fail = { false }
        val outcome = open.acceptDisk()
        assertTrue(outcome.success)
        assertEquals(missing, outcome.removed)
        if (!missing) assertEquals("outside", outcome.document.initial)
        assertTrue(disk.files.keys.none { it.endsWith(".draft") })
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

    @Test fun visibleImportRejectsNonPortableServiceFolderNfcCollisionsAndOversizedNotes() {
        fun source(children: Map<String, List<Item>>, contents: Map<String, String>) = object : ImportSource {
            override fun legacy(path: String) = FileValue(null)
            override fun childrenAt(folder: String) = children[folder].orEmpty()
            override fun load(path: String, binary: Boolean) = contents.getValue(path)
        }

        val badName = WorkingVault(WorkingTest.Disk(visible = true)).initialize(
            source(mapOf("" to listOf(Item("a:b.md", false))), mapOf("a:b.md" to "x")),
        )
        assertEquals(Reason.NOT_PORTABLE, badName.problem?.reason)

        val serviceDir = WorkingVault(WorkingTest.Disk(visible = true)).initialize(
            source(mapOf("" to listOf(Item(VaultFolder.SERVICE, true))), emptyMap()),
        )
        assertEquals(Reason.NOT_PORTABLE, serviceDir.problem?.reason)

        val nfcTwin = WorkingVault(WorkingTest.Disk(visible = true)).initialize(
            source(
                mapOf("" to listOf(Item("Caf\u00e9.md", false), Item("Cafe\u0301.md", false))),
                mapOf("Caf\u00e9.md" to "1", "Cafe\u0301.md" to "2"),
            ),
        )
        assertEquals(Reason.CASE_COLLISION, nfcTwin.problem?.reason)

        val oversized = WorkingVault(WorkingTest.Disk(visible = true)).initialize(
            source(mapOf("" to listOf(Item("huge.md", false))), mapOf("huge.md" to "a".repeat(NOTE_LIMIT + 1))),
        )
        assertEquals(Reason.BAD_TEXT, oversized.problem?.reason)
    }

    @Test fun listAllMatchesListAndSharesOneRegistryRead() {
        val nestedDisk = WorkingTest.Disk(visible = true)
        val stamped = ScaleTest.Stamped(nestedDisk)
        val counted = object : WorkingFiles by stamped, StampedFiles by stamped {
            var reads = 0
            var scans = 0
            var blocked = false
            override fun fetch(name: String): FileValue {
                if (name == VaultFolder.LOG) reads++
                return stamped.fetch(name)
            }
            override fun drafts(): List<String> {
                scans++
                return stamped.drafts()
            }
            override fun stamps(names: List<String>): Map<String, String> {
                if (blocked && names.any { it.startsWith("/Forest/Stream/") }) error("provider access")
                return stamped.stamps(names)
            }
        }
        val nested = WorkingVault(counted)
        assertEquals(
            Status.OK,
            nested.initialize(object : ImportSource {
                override fun legacy(path: String) = FileValue(null)
                override fun childrenAt(folder: String) = when (folder) {
                    "" -> listOf(Item("root.md", false), Item("Forest", true))
                    "Forest" -> listOf(Item("plan.md", false), Item("Stream", true))
                    "Forest/Stream" -> listOf(Item("water.md", false))
                    else -> emptyList()
                }
                override fun load(path: String, binary: Boolean) = "body $path"
            }).status,
        )
        assertEquals(emptyMap(), nested.listAll(emptyList()))
        val plan = checkNotNull(nested.read("Forest/plan.md").document)
        assertTrue(plan.checkpoint("draft plan"))
        counted.reads = 0
        counted.scans = 0
        val wanted = listOf("", "Forest", "Forest/Stream", "Forest", "Missing", "../bad")
        val batch = nested.listAll(wanted)
        assertEquals(1, counted.reads)
        assertEquals(1, counted.scans)
        assertTrue(batch.getValue("Forest").items.single { it.name == "plan.md" }.hasDraft)
        assertEquals(setOf("", "Forest", "Forest/Stream", "Missing", "../bad"), batch.keys)
        counted.reads = 0
        counted.scans = 0
        for (path in listOf("", "Forest", "Forest/Stream")) {
            val expected = nested.list(path)
            val actual = batch.getValue(path)
            assertEquals(expected.status, actual.status, path)
            assertEquals(expected.items, actual.items, path)
        }
        assertEquals(3, counted.reads)
        assertEquals(3, counted.scans)
        counted.blocked = true
        val partial = nested.listAll(wanted)
        assertEquals(batch.getValue("").items, partial.getValue("").items)
        assertEquals(batch.getValue("Forest").items, partial.getValue("Forest").items)
        assertEquals(Status.OK, partial.getValue("").status)
        assertEquals(Status.OK, partial.getValue("Forest").status)
        assertEquals(Status.FAILED, partial.getValue("Forest/Stream").status)
        assertEquals(Status.CONFLICT, partial.getValue("Missing").status)
        assertEquals(Status.FAILED, partial.getValue("../bad").status)
        counted.blocked = false
        assertEquals(Status.CONFLICT, batch.getValue("Missing").status)
        assertEquals(Status.FAILED, batch.getValue("../bad").status)
        // Corrupt registry propagates failure for every requested folder.
        nestedDisk.files["index"] = "broken"
        val failed = WorkingVault(nestedDisk).listAll(listOf("", "Forest"))
        assertEquals(Status.FAILED, failed.getValue("").status)
        assertEquals(Status.FAILED, failed.getValue("Forest").status)
    }
}
