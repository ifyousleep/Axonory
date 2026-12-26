package com.ifyou.axonory.storage

import com.ifyou.axonory.contract.LargeVault
import com.ifyou.axonory.vault.Item
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.views.Backlog
import com.ifyou.axonory.views.BoardController
import com.ifyou.axonory.views.BoardReply
import com.ifyou.axonory.workflow.Delete
import com.ifyou.axonory.workflow.Restore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/** How much of a large vault one step touches. Counts do not depend on the machine, unlike times. */
class ScaleTest {
    /** Has stamps, as real folders do, and counts what is read. */
    internal class Stamped(val disk: WorkingTest.Disk) :
        WorkingFiles by disk,
        StampedFiles {
        private val changes = mutableMapOf<String, Int>()
        var copy: String? = null
        var notes = 0
        var writes = 0

        override fun fetch(name: String): FileValue {
            if (name.startsWith("/") || name.endsWith(".trash")) notes++
            return disk.fetch(name)
        }
        override fun put(name: String, expected: String?, value: String?) = disk.put(name, expected, value).also {
            touch(name)
            writes++
        }
        fun touch(name: String) {
            changes[name] = (changes[name] ?: 0) + 1
        }
        fun edit(name: String, text: String?) {
            if (text == null) disk.files.remove(name) else disk.files[name] = text
            touch(name)
        }
        override fun stamps(names: List<String>) =
            names.filter { it in disk.files }.associateWith { "${changes[it]}:${disk.files[it]!!.length}" }
        override fun drafts() = disk.files.keys.filter { it.endsWith(".draft") }
        override fun recall() = copy
        override fun remember(data: String) {
            copy = data
        }
        fun <T> reads(action: () -> T): Pair<T, Int> {
            notes = 0
            return action() to notes
        }
    }

    private val size = 600
    private val disk = WorkingTest.Disk(visible = true).also { it.files.putAll(LargeVault(size).files(it.identity, it::digest)) }
    private val files = Stamped(disk)
    private val vault = WorkingVault(files)
    private val board = BoardController(vault.store)

    /** Everything that a scan finds. Without stamps every file is read. */
    private fun notes(from: WorkingFiles) = buildMap {
        val scan = WorkingVault(from).store.scan { put(it.version.noteId, it) }
        assertEquals(Status.OK, scan.status)
        put("skipped", scan.skipped.map { it.toString() })
    }
    private fun reference() = notes(object : WorkingFiles by disk {})

    @Test fun onlyChangedNotesAreRead() {
        val (first, all) = files.reads { board.show(null, null).board!! }
        assertEquals(size, all)
        val name = first.project!!
        fun unread(step: String, limit: Int, action: () -> Unit) = files.reads(action).let { (_, count) ->
            assertTrue(count <= limit, "$step reads $count notes")
        }
        unread("showing again", 0) { board.show(name, null) }
        unread("a glance", 0) { board.glance(name) }
        unread("a folder", 0) { assertTrue(vault.list("Архив").items.size > 50) }
        val path = first.filed(null).last().notes.last().path
        unread("saving", 6) { vault.read(path).document!!.let { assertTrue(it.save(it.body + "x").success) } }
        unread("a capture", 4) { assertTrue(board.show(name, board.capture("мысль")).confirmed) }
        val task = board.glance(name).board!!.openTasks.first().change
        val beforeClose = files.writes
        unread("closing", 6) { assertTrue(board.show(name, task).confirmed) }
        assertTrue(files.writes - beforeClose <= 6, "closing wrote ${files.writes - beforeClose} files")
        val done = board.glance(name).board!!.note(task.expected.noteId)!!.version
        unread("deleting", 4) { assertTrue(board.remove(name, Delete(done)).done) }
        // The notes that were written above are read once more, because their new stamps are not known yet.
        unread("an outside edit", 4) {
            files.edit("/$path", "---\ntype: note\ntitle: Снаружи\n---\n")
            assertEquals("Снаружи", board.show(name, null).board!!.loose.single { it.path == path }.title)
        }
        // After a restart the copy on the device replaces the reading.
        unread("a restart", 10) { assertTrue(BoardController(WorkingVault(files).store).show(null, null).confirmed) }
    }

    @Test fun aGlanceKnowsEverythingTheAppHasDone() {
        val first = board.show(null, null).board!!
        val name = first.project!!
        fun same(step: String) {
            fun Backlog.all() = (openTasks + doneTasks).map { it.note } to filed(null).flatMap { it.notes } + loose + projectNotes
            assertEquals(board.show(name, null).board!!.all(), board.glance(name).board!!.all(), step)
        }
        fun check(step: String) {
            val glance = board.glance(name).board!!
            val found = buildMap { vault.store.scan { put(it.version.noteId, it) } }
            assertEquals(found, found.mapValues { glance.note(it.key) }, step)
            assertEquals(found.size, glance.taskCount + glance.noteCount + glance.projectNotes.size, step)
            same(step)
        }
        val note = vault.read(first.filed(null).last().notes.last().path).document!!.save("---\nнет").document
        check("saved text")
        val moved = vault.rename(note.version!!, "Другое место.md").document!!
        check("moved")
        vault.create("Новая.md", "---\ntype: note\nproject: '$name'\n---\n")
        check("created")
        assertEquals(Status.OK, vault.delete(moved.version!!).status)
        check("deleted")
        val trashed = board.trash().items!!.single().version
        assertTrue(board.remove(name, Restore(trashed)).done)
        check("restored")
    }

    @Test fun lostDamagedOrForeignCopyGivesTheSameNotes() {
        notes(files)
        val good = files.copy!!
        files.edit("/Архив/новое.md", "неизвестный файл")
        val paths = disk.files.keys.filter { it.startsWith("/Архив/") && it != "/Архив/новое.md" }.sorted()
        files.edit(
            paths[0],
            "---\ntype: task\ntitle: 'Правка: снаружи'\nproject: Сад\nstatus: open\nlist: [а, б]\nmap:\n  a: b\n---\n[[Лес|x]]",
        )
        files.edit(paths[1], null)
        files.edit(paths[2], "---\nx: |\n---\nнечитаемые свойства")
        for ((step, copy) in listOf(
            "good" to good,
            "none" to null,
            "empty" to "",
            "cut" to good.dropLast(5),
            "damaged" to good.replaceFirst("task", "note"),
            "foreign" to good.replace(disk.identity, "0f8fad5b-d9cb-469f-a165-70867728950e"),
        )) {
            files.copy = copy
            val found = notes(files)
            assertEquals(reference(), found, step)
            assertEquals(found, notes(files), "$step, once more")
        }
    }

    /** A clock may be coarse, and programs may restore the date of a file. The lists are then late, the text is still safe. */
    @Test fun unchangedStampNeverLeadsToALostEdit() {
        val shown = board.show(null, null).board!!
        val task = shown.openTasks.first().change
        val name = "/" + task.expected.address.path
        val edited = disk.files[name]!!.replace("\n---\n", "\n---\r")
        disk.files[name] = edited
        assertFalse(board.show(shown.project, task).confirmed)
        assertEquals(edited, disk.files[name])
        assertNotEquals(Status.OK, vault.delete(task.expected).status)
        assertEquals(edited, disk.files[name])
    }

    @Test fun stoppedReadingShowsNothingAndGoesOnLater() {
        assertTrue(board.glance(null).pending)
        val seen = mutableListOf<Int>()
        fun part(from: BoardController) = from.check(null) { done, total ->
            assertEquals(size, total)
            seen += done
            done < 256
        }
        val stopped = part(board)!!
        assertTrue(stopped.pending && stopped.board == null)
        assertEquals(0, seen.first())
        assertEquals(264, seen.last())
        assertTrue(board.glance(null).pending)
        // A thought does not wait for the others.
        val thought = board.show(null, board.capture("мысль"))
        assertTrue(thought.confirmed && thought.captured && thought.board == null)

        val next = BoardController(WorkingVault(files).store)
        assertTrue(next.glance(null).pending)
        val (result, count) = files.reads { next.check(null) { _, _ -> true }!! }
        assertEquals("мысль", result.board!!.inbox.last { it.text == "мысль" }.text)
        assertEquals(size + 1 - 264, count)
        assertEquals(reference(), notes(files))
    }

    @Test fun listsAreShownAtOnceAfterARestartAndCheckedLater() {
        val name = board.show(null, null).board!!.project!!
        val thought = board.capture("после чтения")
        assertTrue(board.show(name, thought).confirmed)
        val next = BoardController(WorkingVault(files).store)
        val (first, count) = files.reads { next.glance(name).board!! }
        assertTrue(count <= 1, "$count")
        assertNotNull(first.note(thought.noteId))
        assertEquals(size + 1, first.taskCount + first.noteCount + first.projectNotes.size)
        assertNull(next.check(name) { _, _ -> true })

        val path = first.filed(null).last().notes.last().path
        files.edit("/$path", "---\ntype: note\ntitle: Снаружи\n---\n")
        assertEquals("Снаружи", next.check(name) { _, _ -> true }!!.board!!.loose.single { it.path == path }.title)
        assertNull(next.check(name) { _, _ -> true })
        // A check that makes way leaves the lists as they are.
        files.edit("/$path", "---\ntype: note\ntitle: Ещё раз\n---\n")
        assertTrue(next.check(name) { _, _ -> false }!!.pending)
        assertEquals("Снаружи", next.glance(name).board!!.loose.single { it.path == path }.title)
        assertEquals("Ещё раз", next.check(name) { _, _ -> true }!!.board!!.loose.single { it.path == path }.title)
    }

    /** Nobody may look at the files for a long time, and the next start should still be quick. */
    @Test fun changesOfTheAppReachTheCopyWithoutACheck() {
        val first = board.show(null, null).board!!
        repeat(140) { assertTrue(board.show(null, board.capture("мысль $it")).confirmed) }
        val next = BoardController(WorkingVault(files).store)
        val (shown, count) = files.reads { next.glance(null).board!! }
        assertTrue(count <= 64, "$count")
        assertEquals(first.inbox.size + 140, shown.inbox.size)
    }

    /** A file that needs the user must not cost every start a look at all the others. */
    @Test fun oneOddFileDoesNotDelayTheFirstLists() {
        val first = board.show(null, null).board!!
        val (gone, drafted) = first.filed(null).last().notes.takeLast(2).map { it.path }
        assertTrue(vault.read(drafted).document!!.checkpoint("черновик"))
        files.edit("/$drafted", "---\ntype: note\ntitle: Снаружи\n---\n")
        files.edit("/$gone", null)
        val checked = board.check(null) { _, _ -> true }!!.board!!
        // The revision is the old one because of the draft, and the title is new.
        assertEquals("Снаружи", checked.loose.single { it.path == drafted }.title)
        assertNull(board.check(null) { _, _ -> true })

        // The copy on the device still knows the lost note, or it was made after the loss.
        for (again in listOf(false, true)) {
            if (again) {
                files.copy = null
                notes(files)
            }
            val next = BoardController(WorkingVault(files).store)
            val (shown, count) = files.reads { next.glance(null) }
            assertTrue(shown.confirmed && count <= 2, "${shown.reply} $count")
            val later = next.check(null) { _, _ -> true }
            if (again) assertNull(later)
            val board = later?.board ?: shown.board!!
            assertEquals(listOf(gone), board.unread.map { it.path })
            assertEquals(checked.loose, board.loose)
        }
        // Without the draft the edit gets a revision of its own, which takes a scan.
        disk.files.keys.removeAll { it.endsWith(".draft") }
        assertTrue(BoardController(WorkingVault(files).store).glance(null).pending)
    }

    @Test fun refusedThoughtDoesNotReadTheWholeVault() {
        disk.fail = { it.startsWith("/Inbox-") }
        val (refused, count) = files.reads { board.show(null, board.capture("мысль")) }
        assertFalse(refused.confirmed || refused.captured)
        assertTrue(count < 10, "$count")
        assertTrue(board.glance(null).pending)
    }

    /** A file that is damaged or in conflict must not look like a reading without an end. */
    @Test fun failedCheckIsNotTakenForAStoppedOne() {
        board.show(null, null)
        disk.files["log"] = "?"
        val failed = board.check(null) { _, _ -> true }!!
        assertEquals(BoardReply.UNREAD, failed.reply)
    }

    @Test fun registryOfAVeryLargeVaultIsAccepted() {
        val folder = List(6) { "д".repeat(60) }
        val large = WorkingTest.Disk(visible = true)
        val source = object : ImportSource {
            override fun legacy(path: String) = FileValue(null)
            override fun childrenAt(folder: String): List<Item> = folder.count { it == '/' }.let { depth ->
                when {
                    folder.isEmpty() -> listOf(Item("д".repeat(60), true))
                    depth < 5 -> listOf(Item("д".repeat(60), true))
                    else -> List(6000) { Item("$it.md", false) }
                }
            }
            override fun load(path: String, binary: Boolean) = ""
        }
        assertEquals(Status.OK, WorkingVault(large).initialize(source).status)
        assertTrue(large.files["index"]!!.encodeToByteArray().size > 4 * 1024 * 1024)
        assertEquals(Status.OK, WorkingVault(large).create(folder.joinToString("/") + "/ещё.md", "").status)
    }
}
