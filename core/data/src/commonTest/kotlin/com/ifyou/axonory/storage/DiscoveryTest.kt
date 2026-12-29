package com.ifyou.axonory.storage

import com.ifyou.axonory.vault.Item
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.views.BoardController
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.time.measureTimedValue

class DiscoveryTest {
    private val disk = WorkingTest.Disk(visible = true)
    private val files = disk.files
    private val listed = mutableListOf<String>()
    private val read = mutableListOf<String>()
    private val source = object : WorkingFiles by disk, FolderSurvey {
        override fun children(folder: String): List<Item> {
            listed += folder
            val entries = files.keys.filter { it.startsWith('/') }.map { it.drop(1) }.filter { Paths.parent(it) == folder }
            val dirs = if (folder.isEmpty()) listOf(Item("known", true), Item("unknown", true)) else emptyList()
            return dirs + entries.map { Item(it.substringAfterLast('/'), false, unsupported = it == "link.md") }
        }
        override fun inspect(name: String): FileValue {
            if (name.startsWith('/')) read += name
            check(name != "/bad.md")
            return disk.fetch(name)
        }
    }
    private val vault = WorkingVault(source).also {
        it.initialize(object : ImportSource {
            override fun legacy(path: String) = FileValue(null)
            override fun childrenAt(folder: String) = if (folder.isEmpty()) listOf(Item("known", true)) else emptyList()
            override fun load(path: String, binary: Boolean) = error(path)
        })
    }

    @Test fun explicitDecisionRechecksBytesAndDoesNotGuessMoves() {
        val old = vault.create("old.md", "same").document!!.version!!
        files["/known/moved.MD"] = files.remove("/old.md")!!
        files["/edit.md"] = "first"
        files["/lost.md"] = "first"
        val before = files.toMap()
        val offer = vault.discover { true }!!
        assertEquals(3, offer.count)
        assertEquals(before, files)
        files["/edit.md"] = "second"
        files.remove("/lost.md")
        files["/late.md"] = "same"
        assertEquals(2, offer.accept().skipped.size)
        val again = WorkingVault(source)
        val moved = again.read("known/moved.MD").document!!.version!!
        assertNotEquals(old.noteId, moved.noteId)
        assertEquals("second", files["/edit.md"])
        assertNull(files["/lost.md"])
        assertEquals(2, again.discover { true }!!.count)
        assertEquals(Status.OK, offer.accept().status)
        assertEquals(moved, again.read("known/moved.MD").document!!.version)
        assertEquals(2, again.contents()!!.notes)
    }

    @Test fun conflictWordsInTitlesAreNotConflictCopies() {
        val notes = setOf("Conflict resolution.md", "Конфликт интересов.md")
        val copies = listOf(
            "report.sync-conflict-20261229-123456.md",
            "report (conflict 0123abcd).md",
            "conflict-0123abcd.md",
            "report (Alex's conflicted copy 2026-12-29).md",
            "report (конфликтующая копия 2026-12-29).md",
        )
        (notes + copies).forEach { files["/$it"] = "text" }
        val offer = vault.discover { true }
        assertEquals(notes.size, offer?.count)
        assertEquals(notes.map { "/$it" }.toSet(), read.toSet())
        assertEquals(Status.OK, checkNotNull(offer).accept().status)
        assertEquals(notes, vault.list("").items.filterNot { it.directory }.map { it.name }.toSet())
    }

    @Test fun exclusionsCancellationAndLateCollisions() {
        val names = listOf(
            ".dot.md", "~x.md", "sync-conflict-1.md", "x.tmp.md", "a.txt", "a?.md", "bad.md", "link.md",
            "A.md", "a.md", "é.md", "e\u0301.md", "unknown/x.md", "ok.md",
        )
        names.forEach { files["/$it"] = "x" }
        files["/large.md"] = "x".repeat(4 * 1024 * 1024 + 1)
        val before = files.toMap()
        assertNull(vault.discover { false })
        val offer = vault.discover { true }!!
        assertEquals(1, offer.count)
        assertEquals(listOf("", "known"), listed)
        assertEquals(setOf("/bad.md", "/ok.md", "/large.md"), read.toSet())
        assertEquals(before, files)
        files["/OK.md"] = "y"
        assertEquals(1, offer.accept().skipped.size)
        assertEquals(0, vault.contents()!!.notes)
    }

    @Test fun noNestedVaultOrClaimAfterAnotherWriter() {
        files["/known/.axonory"] = ""
        files["/known/foreign.md"] = "foreign"
        files["/mine.md"] = "new"
        val offered = vault.discover { true }!!
        assertEquals(1, offered.count)
        assertEquals(listOf("/mine.md"), read)
        val other = WorkingVault(source)
        assertEquals(Status.OK, other.discover { true }!!.accept().status)
        val before = files.toMap()
        assertEquals(Status.OK, offered.accept().status)
        assertEquals(before, files)
        assertNull(vault.discover { true })
    }

    @Test fun corruptRegistryBlocksAcceptanceAndNeverTriggersRepair() {
        files["/new.md"] = "x"
        val offer = vault.discover { true }!!
        files[VaultFolder.LOG] = "damaged"
        val before = files.toMap()
        assertNull(vault.discover { true })
        assertEquals(Status.FAILED, offer.accept().status)
        assertEquals(before, files)
    }

    @Test fun failureRetryAndExistingViews() {
        val board = BoardController(vault.store)
        board.show("Garden", null)
        files["/task.md"] = "---\ntype: task\ntitle: Water\nproject: Garden\nstatus: open\n---\n"
        files["/project.md"] = "---\ntype: project\nproject: Garden\n---\n"
        files["/note.md"] = "---\ntype: note\nproject: Garden\n---\n# Notes\n"
        val original = files.filterKeys { it.startsWith('/') }
        val offer = vault.discover { true }!!
        disk.fail = { true }
        assertEquals(Status.ACCESS, offer.accept().status)
        disk.fail = { false }
        assertEquals(Status.OK, WorkingVault(source).discover { true }!!.accept().status)
        assertNull(vault.discover { true })
        val shown = board.glance("Garden").board!!
        assertEquals("project.md", shown.projectNotes.single().path)
        assertEquals("task.md", shown.openTasks.single().note.path)
        assertEquals(1, shown.filedCount)
        assertEquals(4, vault.list("").items.size)
        assertEquals(original, files.filterKeys { it.startsWith('/') })
    }

    @Test fun scale() {
        repeat(10000) { files["/old-$it.md"] = "# $it" }
        assertEquals(Status.OK, vault.discover { true }!!.accept().status)
        repeat(1201) { files["/new-$it.md"] = "# $it" }
        read.clear()
        listed.clear()
        val (offer, elapsed) = measureTimedValue { vault.discover { true }!! }
        assertEquals(1201, offer.count)
        assertEquals(1201, read.size)
        assertEquals(2, listed.size)
        val (result, accepted) = measureTimedValue { offer.accept() }
        assertEquals(Status.OK, result.status)
        read.clear()
        val (empty, repeated) = measureTimedValue { vault.discover { true } }
        assertNull(empty)
        assertEquals(0, read.size)
        println("Discovery 10000 + 1201: $elapsed, accept $accepted, unchanged $repeated")
    }
}
