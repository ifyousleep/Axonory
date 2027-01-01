package com.ifyou.axonory.contract

import com.ifyou.axonory.knowledge.LinkIndex
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.search.SearchQuery
import com.ifyou.axonory.storage.WorkingVault
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.views.Backlog
import com.ifyou.axonory.views.BoardController
import com.ifyou.axonory.views.BoardResult
import com.ifyou.axonory.views.SavedView
import com.ifyou.axonory.views.ViewRows
import com.ifyou.axonory.views.ViewSort
import com.ifyou.axonory.workflow.ChangePriority
import com.ifyou.axonory.workflow.ChangeStatus
import com.ifyou.axonory.workflow.Classification
import com.ifyou.axonory.workflow.CreateTask
import com.ifyou.axonory.workflow.Delete
import com.ifyou.axonory.workflow.Purge
import com.ifyou.axonory.workflow.Restore
import com.ifyou.axonory.workflow.Triage
import com.ifyou.axonory.workflow.Workspace
import kotlin.time.DurationUnit
import kotlin.time.TimeSource

/** What a person waits for, timed on the files of a platform. Open gives the vault again as after a restart.
 * The vault is changed, so it must be an invented one, see LargeVault. Heap tells the bytes in use after a collection. */
class VaultBenchmark(private val rounds: Int = 5, private val heap: (() -> Long)? = null, private val open: () -> WorkingVault) {
    private val times = mutableMapOf<String, MutableList<Double>>()

    private fun <T> time(step: String, action: () -> T): T {
        val start = TimeSource.Monotonic.markNow()
        val result = action()
        times.getOrPut(step) { mutableListOf() } += start.elapsedNow().toDouble(DurationUnit.MILLISECONDS)
        return result
    }

    private fun BoardResult.ok(): Backlog {
        check(confirmed) { "$reply $status $problem $refusal" }
        return checkNotNull(board)
    }

    /** Links and a saved view, both worked out from the same notes. */
    private fun knowledge(vault: WorkingVault, noteId: String, round: Int) {
        val work = Workspace(vault.store)
        check(work.rebuild() == Status.OK)
        val old = checkNotNull(work.index?.get(noteId)).path
        repeat(3) { check(vault.create("Ссылка $round-$it.md", "[[$old]] [там](/${old.replace(" ", "%20")})\n").status == Status.OK) }
        check(work.rebuild() == Status.OK)
        val index = checkNotNull(work.index)
        time("links of the whole vault") {
            check(LinkIndex(index, checkNotNull(vault.store.attachments())).backlinks(noteId).size >= 3)
        }
        val view = SavedView(
            mapOf("type" to setOf("task"), "status" to setOf("open", "blocked")),
            listOf(ViewSort("priority"), ViewSort("title", true)),
            "project",
        )
        time("a page of a saved view") { check(ViewRows(index, view).page(0, 100).isNotEmpty()) }
        val plan =
            checkNotNull(time("plan a rename with links") { work.plan(checkNotNull(index.get(noteId)).version, "Имя $round.md") }.plan)
        val done = time("rename with links") { work.execute(plan) }
        check(done.status == Status.OK && plan.links.size >= 3)
        check(time("take the rename back") { work.execute(checkNotNull(done.undo)) }.status == Status.OK)
    }

    private fun erase(board: BoardController, version: Version) {
        check(board.remove(null, Delete(version)).done)
        val deleted = checkNotNull(board.trash().items).first { it.version.noteId == version.noteId }
        time("erase a task") { check(board.remove(null, Purge(deleted.version)).done) }
    }

    /** The lists come from another copy on the device, so the search index is read for the first search and not before. */
    private fun searchAfterRestart(): String {
        var size = ""
        repeat(rounds) {
            val board = BoardController(open().store)
            board.glance(null).ok()
            val before = heap?.invoke()
            time("first search after a restart") { check(board.search(SearchQuery("лес река")).hits.isNotEmpty()) }
            if (before != null) size = "\nsearch index in memory: ${(heap.invoke() - before) / 1_000_000} MB"
            check(board.search(SearchQuery("лес")).hits.isNotEmpty())
        }
        return size
    }

    /** One line for each step: median and the 95th percentile, in milliseconds. With less than 20 rounds that is the slowest. */
    fun run(): String {
        repeat(rounds) { round ->
            val vault = time("open", open)
            val board = BoardController(vault.store)
            if (round > 0) time("first lists after a restart") { board.glance(null).ok() }
            val first = time(if (round == 0) "reading everything" else "first check after a restart") { board.show(null, null).ok() }
            val name = checkNotNull(first.project)
            time("another project") { board.glance(first.projects.last()).ok() }
            time("check for outside edits") { check(board.check(name) { _, _ -> true } == null) }
            // The first write may wait for something that the later ones already know, so it is timed alone.
            val doubled = checkNotNull(vault.read(first.loose.last().path).document)
            time("first save") { check(doubled.save(doubled.body + "\nправка").success) }
            time("folders of the tree") { check(!vault.folders().isNullOrEmpty()) }
            time("root folder") { check(vault.list("").items.isNotEmpty()) }
            time("large folder") { check(vault.list("Архив").items.isNotEmpty()) }

            val note = first.filed(null).last().notes.last()
            val doc = time("open a note") { checkNotNull(vault.read(note.path).document) }
            time("write a draft") { check(doc.checkpoint(doc.body + "\nчерновик $round")) }
            time("save a note") { check(doc.save(doc.body + "\nправка $round").success) }
            time("lists after a save") { board.glance(name).ok() }

            val captured = time("capture a thought") { board.show(name, board.capture("Мысль $round")).ok() }
            val thought = captured.inbox.first { it.text == "Мысль $round" }.expected
            val target = checkNotNull(captured.destination)
            time("sort out a thought") {
                board.show(name, Triage(thought, target, Classification.TASK, "Из мысли", Priority.HIGH)).ok()
            }
            val created =
                CreateTask(checkNotNull(Paths.document(vault.identity, "Новая ${thought.noteId}.md")), target, "Новая", Priority.LOW)
            val card = checkNotNull(time("create a task") { board.show(name, created).ok() }.note(created.noteId))
            val raised =
                checkNotNull(
                    time("change priority") {
                        board.show(name, ChangePriority(card.version, Priority.HIGH)).ok()
                    }.note(created.noteId),
                )
            val done =
                checkNotNull(
                    time("close a task") {
                        board.show(name, ChangeStatus(raised.version, TaskStatus.DONE)).ok()
                    }.note(created.noteId),
                )
            val afterRapid = time("rapid priority + close") {
                val reopened = checkNotNull(board.show(name, ChangeStatus(done.version, TaskStatus.OPEN)).ok().note(created.noteId))
                val reprioritized =
                    checkNotNull(board.show(name, ChangePriority(reopened.version, Priority.MEDIUM)).ok().note(created.noteId))
                checkNotNull(board.show(name, ChangeStatus(reprioritized.version, TaskStatus.DONE)).ok().note(created.noteId))
            }
            time("delete a task") { check(board.remove(name, Delete(afterRapid.version)).done) }
            val trashed = checkNotNull(time("open the trash") { board.trash() }.items).first { it.version.noteId == created.noteId }
            time("restore a task") { check(board.remove(name, Restore(trashed.version)).done) }
            time("search by title") { check(board.search(SearchQuery("Новая")).hits.isNotEmpty()) }
            time("search by body") { check(board.search(SearchQuery("лес река")).hits.isNotEmpty()) }
            erase(board, checkNotNull(vault.read("Новая ${thought.noteId}.md").document?.version))
            knowledge(vault, note.version.noteId, round)
        }
        val index = searchAfterRestart()
        return times.entries.joinToString("\n") { (step, all) ->
            val sorted = all.sorted()
            fun Double.shown() = ((this * 10).toLong() / 10.0).toString().padStart(9)
            step.padEnd(28) + sorted[(sorted.size - 1) / 2].shown() + sorted[(sorted.size * 95 + 99) / 100 - 1].shown()
        } + index
    }
}
