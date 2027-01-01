package com.ifyou.axonory.contract

import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.notes.OpenNotice
import com.ifyou.axonory.presentation.Attempt
import com.ifyou.axonory.presentation.Then
import com.ifyou.axonory.storage.FileValue
import com.ifyou.axonory.storage.ImportSource
import com.ifyou.axonory.storage.Note
import com.ifyou.axonory.storage.WorkingFiles
import com.ifyou.axonory.storage.WorkingVault
import com.ifyou.axonory.vault.Item
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.views.BoardResult
import com.ifyou.axonory.window.Arrival
import com.ifyou.axonory.window.Browser
import com.ifyou.axonory.window.Desk
import com.ifyou.axonory.window.Door
import com.ifyou.axonory.window.Found
import com.ifyou.axonory.window.Go
import com.ifyou.axonory.window.Idle
import com.ifyou.axonory.window.Pick
import com.ifyou.axonory.window.Place
import com.ifyou.axonory.window.Route
import com.ifyou.axonory.window.WindowIntent
import com.ifyou.axonory.window.WindowStore
import kotlin.random.Random

/** The writer of an app with its open note and the shared store of the window, put together as in the app itself.
 * Only the threads are run by hand, so whatever may happen between two steps can be put there. */
interface WriterBench {
    val window: WindowStore
    val desk: Desk

    /** The draft could not be written, and the user is told so. */
    val stuck: Boolean
    fun type(text: String)
    fun save()

    /** The choice in a conflict: a copy with the text of the user, or the file as it is. */
    fun settle(mine: Boolean)

    /** Back to the saved text. */
    fun discard()

    /** The queue does everything that it was given. The main thread has not heard of it yet. */
    fun work()

    /** The main thread takes what has come from the queue. */
    fun show()

    /** The process is told to end. Later it is gone, whatever the main thread still had to do. */
    fun quit()
}

private fun then(cause: Throwable? = null, show: () -> Unit) = Then(cause, show)

/** What an app promises about its queue. The queues of Android and macOS are written apart, and this is what makes them one.
 * Sync will write through them, too. */
object WriterContract {
    /** Open gives a new window without a vault. Throws at the first promise that is not kept. */
    @Throws(IllegalStateException::class)
    fun verify(open: () -> WriterBench) {
        for ((name, scenario) in scenarios) Run(open(), name).scenario()
        // Private vaults take edits from outside with less trust than a folder of the user.
        for (seed in 1..SEEDS) Run(open(), "seed $seed", visible = seed % 2 == 0).chance(Random(seed))
    }

    private const val SEEDS = 300

    private val scenarios: Map<String, Run.() -> Unit> = mapOf(
        "the draft goes before the step" to {
            bench.type("правка")
            var seen: String? = null
            step { seen = draft() }
            check(desk.busy) { "the step has begun" }
            rest()
            same("правка", seen, "the draft that the step has found")
            same("правка", desk.text(), "the text")
        },
        "only the newest text is written" to {
            for (text in listOf("п", "по", "поход")) bench.type(text)
            files.drafts = 0
            rest()
            same("поход", draft(), "the draft")
            same(1, files.drafts, "drafts written")
        },
        "a draft that cannot be written stops the step" to {
            files.refuses = { it.endsWith(".draft") }
            bench.type("правка")
            var failed = 0
            var ran = 0
            desk.step(Attempt.CHANGE, {
                ran++
                then {}
            }) { failed++ }
            rest()
            same(listOf(0, 1), listOf(ran, failed), "steps and refusals")
            check(bench.stuck) { "the user has to know" }
            same("правка", desk.text(), "the text")
            files.refuses = { false }
            step { ran++ }
            rest()
            same(1, ran, "the next step")
            check(!bench.stuck) { "the draft is written by now" }
            same("правка", draft(), "the draft")
        },
        "a second step is not taken" to {
            val ran = mutableListOf<Int>()
            step { ran += 1 }
            step { ran += 2 }
            bench.save()
            rest()
            step { ran += 3 }
            rest()
            same(listOf(1, 3), ran, "steps")
        },
        "a failed step leaves the window ready" to {
            bench.type("правка")
            val heard = mutableListOf<String>()
            desk.step(Attempt.CHANGE, { then(IllegalStateException("broken")) { heard += "shown" } }) { heard += "failed" }
            rest()
            same(listOf("failed"), heard, "the end of the step")
            check(!desk.busy && desk.message.isNotEmpty()) { "a reason and a free writer" }
            step { heard += "next" }
            rest()
            same("next", heard.last(), "the next step")
            same("правка", draft(), "the draft")
        },
        "typing during a save" to {
            bench.type("сохранить")
            bench.save()
            check(desk.busy) { "the save has begun" }
            bench.type("сохранить и дописать")
            rest()
            same("сохранить", file(), "the file")
            same("сохранить и дописать", desk.text(), "the text")
            same("сохранить и дописать", draft(), "the draft")
            check(desk.document?.conflict == false) { "no conflict with the own save" }
            bench.save()
            rest()
            same("сохранить и дописать", file(), "the second save")
            same(null, draft(), "the draft of a saved text")
        },
        "typing between a save and its end" to {
            bench.type("сохранить")
            bench.save()
            bench.work()
            bench.type("после записи")
            rest()
            same(listOf("сохранить", "после записи", "после записи"), listOf(file(), draft(), desk.text()), "file, draft and text")
            check(desk.document?.conflict == false) { "no conflict with the own save" }
        },
        "a crash during a save keeps edits typed before disk write" to {
            bench.type("сохранить")
            bench.save()
            bench.type("черновик B")
            bench.type("черновик C")
            files.drafts = 0
            bench.work()
            same(3, files.drafts, "drafts written")
            same("сохранить", file(), "the file")
            same("черновик C", draft(), "the draft")
            val reopened = checkNotNull(files.copy().read(NOTE).document)
            same("сохранить", reopened.body, "reopened body")
            same("черновик C", reopened.initial, "reopened draft")
            check(reopened.hasDraft && !reopened.conflict && reopened.notice == OpenNotice.DRAFT_RESTORED) {
                "reopened draft state: hasDraft=${reopened.hasDraft}, conflict=${reopened.conflict}, notice=${reopened.notice}"
            }
        },
        "a crash during a save keeps edits typed after disk write" to {
            bench.type("сохранить")
            bench.save()
            bench.work()
            files.drafts = 0
            bench.type("после записи B")
            bench.type("после записи C")
            bench.work()
            same(1, files.drafts, "drafts written")
            same("сохранить", file(), "the file")
            same("после записи C", draft(), "the draft")
            val reopened = checkNotNull(files.copy().read(NOTE).document)
            same("сохранить", reopened.body, "reopened body")
            same("после записи C", reopened.initial, "reopened draft")
            check(reopened.hasDraft && !reopened.conflict && reopened.notice == OpenNotice.DRAFT_RESTORED) {
                "reopened draft state: hasDraft=${reopened.hasDraft}, conflict=${reopened.conflict}, notice=${reopened.notice}"
            }
        },
        "a draft failure during a save does not claim saved" to {
            bench.type("сохранить")
            bench.save()
            bench.work()
            files.refuses = { it.endsWith(".draft") }
            bench.type("не записать")
            rest()
            same("сохранить", file(), "the file")
            same("не записать", desk.text(), "the text")
            same(null, draft(), "the draft")
            check(bench.stuck && desk.locked) { "user must see draft failure and lock" }
            files.refuses = { false }
            bench.type("теперь записано")
            rest()
            check(!bench.stuck) { "draft failure should clear after recovery" }
            same("сохранить", file(), "the file")
            same("теперь записано", draft(), "the draft")
        },
        "typing during a save and switching notes saves the newest text" to {
            bench.type("сохранить")
            bench.save()
            bench.type("перед переключением")
            rest()
            same(listOf("сохранить", "перед переключением"), listOf(file(), draft()), "file and draft")
            open(OTHER)
            rest()
            same(listOf("перед переключением", null), listOf(file(), draft()), "file and draft that were left")
            open(NOTE)
            rest()
            same("перед переключением", desk.text(), "the text")
            check(desk.document?.conflict == false) { "no conflict with the own save" }
        },
        "the process ends during a save" to {
            bench.type("сохранить")
            bench.save()
            bench.type("сохранить и дописать")
            bench.quit()
            same("сохранить", file(), "the file")
            same("сохранить и дописать", draft(), "the draft")
        },
        "the process ends right after typing" to {
            bench.type("последнее")
            bench.quit()
            same(listOf("альфа", "последнее"), listOf(file(), draft()), "file and draft")
        },
        "a save that fails keeps the text" to {
            bench.type("правка")
            rest()
            files.refuses = { !it.endsWith(".draft") }
            bench.save()
            rest()
            same(listOf("альфа", "правка", "правка"), listOf(file(), draft(), desk.text()), "file, draft and text")
            files.refuses = { false }
            bench.type("правка ещё")
            bench.save()
            rest()
            same("правка ещё", file(), "the next save")
            same(null, draft(), "the draft of a saved text")
        },
        "a save dates the note" to {
            same("альфа", whole(), "a note of another program")
            bench.type("правка")
            bench.save()
            rest()
            check(DATED.matches(whole().orEmpty())) { "the date of the edit: ${whole()}" }
            same(listOf("правка", "правка"), listOf(desk.text(), desk.document?.body), "the editor does not show it")
        },
        "a save that stops is repeated with its time" to {
            bench.type("правка")
            files.refuses = { it == name(NOTE) }
            bench.save()
            rest()
            same("альфа", whole(), "the file")
            val kept = checkNotNull(files.names.entries.single { it.key.endsWith(".draft") }.value)
            files.refuses = { false }
            bench.save()
            rest()
            same("правка", file(), "the file of the next try")
            check(whole().orEmpty() in kept) { "the very text of the first try: ${whole()} is not in $kept" }
            same(null, draft(), "the draft of a saved text")
        },
        "a save that is written but not confirmed" to {
            bench.type("правка")
            rest()
            // The draft takes the dated text before the save and cannot go after it.
            val note = name(NOTE)
            files.refuses = { it.endsWith(".draft") && files.names[note] != "альфа" }
            bench.save()
            rest()
            same("правка", file(), "the file")
            agree()
        },
        "an edit from outside before the save" to {
            bench.type("моё")
            rest()
            outside("чужое")
            bench.save()
            rest()
            conflict("моё", "чужое")
        },
        "an edit from outside while the save waits" to {
            bench.type("моё")
            bench.save()
            outside("чужое")
            bench.type("моё и ещё")
            rest()
            conflict("моё и ещё", "чужое")
        },
        "an edit from outside while the draft waits" to {
            bench.type("моё")
            outside("чужое")
            rest()
            bench.save()
            rest()
            conflict("моё", "чужое")
        },
        "a conflict keeps both texts" to {
            disputed()
            bench.settle(mine = true)
            rest()
            same("чужое", file(), "the file")
            check(desk.document?.conflict == false && desk.document?.id?.path != NOTE) { "a copy is open" }
            same("моё", desk.text(), "the text")
            same("моё", file(checkNotNull(desk.document).id.path), "the copy")
            same(null, draft(), "the draft of the original")
            bench.type("моё дальше")
            bench.save()
            rest()
            same(listOf("чужое", "моё дальше"), listOf(file(), file(checkNotNull(desk.document).id.path)), "the original and the copy")
        },
        "a conflict gives way to the file" to {
            disputed()
            bench.settle(mine = false)
            rest()
            same(listOf("чужое", "чужое", null), listOf(file(), desk.text(), draft()), "file, text and draft")
            check(desk.document?.conflict == false && !desk.locked) { "nothing is left to settle" }
            bench.type("дальше")
            bench.save()
            rest()
            same("дальше", file(), "the next save")
        },
        "discarded text" to {
            bench.type("правка")
            rest()
            bench.discard()
            bench.type("поздно")
            rest()
            // A busy window may refuse a text, but it never brings the discarded one back.
            check(desk.text() == "альфа" || desk.text() == "поздно") { "the text: ${desk.text()}" }
            if (desk.text() == "альфа") same(null, draft(), "the draft")
            same("альфа", file(), "the file")
            check(!desk.busy && desk.document?.conflict == false) { "a free writer" }
            bench.type("дальше")
            bench.save()
            rest()
            same(listOf("дальше", null), listOf(file(), draft()), "the next save")
        },
        "discarded text that was never written" to {
            files.refuses = { it.endsWith(".draft") }
            bench.type("правка")
            rest()
            check(bench.stuck) { "the user has to know" }
            bench.discard()
            rest()
            same(listOf("альфа", "альфа", null), listOf(desk.text(), file(), draft()), "text, file and draft")
            check(!bench.stuck && !desk.locked) { "nothing is left to write" }
        },
        "a draft that cannot be discarded" to {
            bench.type("правка")
            rest()
            files.refuses = { it.endsWith(".draft") }
            bench.discard()
            rest()
            same(listOf("правка", "правка", "альфа"), listOf(desk.text(), draft(), file()), "text, draft and file")
            files.refuses = { false }
            bench.discard()
            rest()
            same(listOf("альфа", null), listOf(desk.text(), draft()), "text and draft")
        },
        "an edit from outside before the text is discarded" to {
            bench.type("моё")
            rest()
            outside("чужое")
            bench.discard()
            rest()
            conflict("моё", "чужое")
        },
        "the process ends while the text is discarded" to {
            bench.type("правка")
            bench.discard()
            bench.quit()
            same("альфа", file(), "the file")
            same(null, draft(), "the draft")
        },
        "another edit from outside while the choice waits" to {
            disputed()
            bench.settle(mine = false)
            outside("ещё одно")
            rest()
            same("ещё одно", file(), "the file")
            check(desk.text() == "ещё одно" || desk.document?.conflict == true) { "the window knows of the newest edit: ${desk.text()}" }
        },
        "the process ends while the choice waits" to {
            disputed()
            bench.settle(mine = true)
            bench.quit()
            same("чужое", file(), "the file")
            check("моё" in texts()) { "the text of the user is in a note or a draft: ${texts()}" }
        },
        "the file is gone behind unsaved text" to {
            bench.type("моё")
            rest()
            files.names.remove(name(NOTE))
            bench.save()
            rest()
            check(desk.document?.missing == true && desk.document?.conflict == true) { "the user is asked" }
            same("моё", desk.text(), "the text")
            bench.settle(mine = true)
            rest()
            check("моё" in texts()) { "the text is a note again: ${texts()}" }
        },
        "a check behind the open text" to {
            bench.type("набираю")
            outside("чужая бета", OTHER)
            window.accept(WindowIntent.Look(returned = true))
            bench.work()
            bench.type("набираю дальше")
            rest()
            same("набираю дальше", desk.text(), "the text")
            same("набираю дальше", draft(), "the draft")
            check(!desk.busy) { "nobody waits for a check" }
            agree()
        },
        "a check finds the open file changed" to {
            bench.type("моё")
            rest()
            outside("чужое")
            window.accept(WindowIntent.Look(returned = true))
            rest()
            same(listOf("чужое", "моё", "моё"), listOf(file(), desk.text(), draft()), "file, text and draft")
            bench.save()
            rest()
            conflict("моё", "чужое")
        },
        "reading again behind unsaved text" to {
            bench.type("моё")
            outside("чужое")
            window.accept(WindowIntent.Reload)
            rest()
            conflict("моё", "чужое")
        },
        "reading again without unsaved text" to {
            outside("чужое")
            window.accept(WindowIntent.Reload)
            rest()
            same(listOf("чужое", false), listOf(desk.text(), desk.locked), "text and lock")
            agree()
        },
        "another note with unsaved text behind" to {
            bench.type("моё")
            open(OTHER)
            rest()
            same(listOf("бета", "моё", null), listOf(desk.text(), file(), draft()), "the text, and file and draft that were left")
            agree()
            open(NOTE)
            rest()
            same(listOf("моё", false), listOf(desk.text(), desk.locked), "the text that came back")
        },
        "another note when the file behind has changed" to {
            bench.type("моё")
            outside("чужое")
            open(OTHER)
            rest()
            same(listOf("бета", "чужое", "моё"), listOf(desk.text(), file(), draft()), "the text, and file and draft that were left")
            open(NOTE)
            rest()
            conflict("моё", "чужое")
        },
        "another note when the file behind cannot be written" to {
            bench.type("моё")
            files.refuses = { it == name(NOTE) }
            open(OTHER)
            rest()
            same(listOf("бета", "альфа", "моё"), listOf(desk.text(), file(), draft()), "the text, and file and draft that were left")
            files.refuses = { false }
            open(NOTE)
            rest()
            same("моё", desk.text(), "the text that came back")
            open(OTHER)
            rest()
            same(listOf("моё", null), listOf(file(), draft()), "file and draft after the next try")
        },
        "a way that leads nowhere" to {
            bench.type("моё")
            open("нет.md")
            rest()
            same(listOf("моё", "моё", null), listOf(desk.text(), file(), draft()), "text, file and draft")
            check(!desk.locked && !desk.busy && desk.message.isNotEmpty()) { "a reason, and nothing left to save" }
            agree()
            bench.type("моё дальше")
            bench.save()
            rest()
            same(listOf("моё дальше", null), listOf(file(), draft()), "file and draft of the next save")
        },
        "another vault with unsaved text behind" to {
            bench.type("моё")
            val before = files
            enter(Files("00000000-0000-4000-8000-00000000000b", visible = true))
            rest()
            same(listOf("моё", null), listOf(file(files = before), draft(files = before)), "file and draft in the last vault")
            same(null, draft(), "a draft in the new vault")
            check(window.state.vault?.key == files.identity) { "the new vault is open" }
        },
        "idle reading makes way for a step" to {
            val idle = Reading()
            desk.whenIdle(idle)
            step { idle.log += "step" }
            bench.work()
            same(listOf("begun", "stopped", "step"), idle.log, "the order")
            rest()
            same(listOf("begun", "stopped", "step", "begun", "read", "shown"), idle.log, "the whole order")
        },
        "idle reading makes way for a draft" to {
            val idle = Reading()
            desk.whenIdle(idle)
            bench.type("правка")
            rest()
            same("правка", draft(), "the draft")
            same(listOf("begun", "stopped", "begun", "read", "shown"), idle.log, "the order")
        },
        "a step makes the idle result old" to {
            val idle = Reading()
            desk.whenIdle(idle)
            bench.work()
            step { idle.log += "step" }
            rest()
            same(listOf("begun", "read", "step", "begun", "read", "shown"), idle.log, "the order")
        },
        "only the newest idle work is shown" to {
            val old = Reading()
            val next = Reading()
            desk.whenIdle(old)
            bench.work()
            desk.whenIdle(next)
            rest()
            check("shown" !in old.log && next.log.last() == "shown" && next.log.count { it == "shown" } == 1) { "${old.log} ${next.log}" }
            val dropped = Reading()
            desk.whenIdle(dropped)
            bench.work()
            desk.whenIdle(null)
            rest()
            check("shown" !in dropped.log) { "${dropped.log}" }
        },
        "reading aside takes nothing from the user" to {
            val log = mutableListOf<String>()
            desk.aside { then { log += "shown" } }
            check(!desk.busy) { "nobody waits" }
            bench.type("правка")
            desk.aside { then(IllegalStateException("broken")) { log += "broken" } }
            step { log += "step" }
            rest()
            same(listOf("step", "shown"), log.sortedDescending(), "what has come")
            same("правка", draft(), "the draft")
        },
        "a step beside the text" to {
            bench.type("правка")
            var ran = 0
            desk.beside(Attempt.CAPTURE, {
                ran++
                then {}
            }) {}
            check(desk.busy) { "the step has begun" }
            rest()
            same(listOf(1, "правка", "правка"), listOf(ran, desk.text(), draft()), "steps, text and draft")
        },
        "the next choice of a busy window" to {
            val log = mutableListOf<Int>()
            desk.next { log += 0 }
            step {}
            for (i in 1..3) desk.next { log += i }
            rest()
            // Android drops them, a Mac keeps the last one. Neither carries out an old choice.
            check(log == listOf(0) || log == listOf(0, 3)) { "$log" }
        },
        "a closed window" to {
            val idle = Reading()
            bench.type("правка")
            desk.whenIdle(idle)
            window.close()
            rest()
            same("правка", draft(), "the draft")
            check("shown" !in idle.log) { "${idle.log}" }
        },
        "keep coalesces and survives window close" to {
            val ran = mutableListOf<Int>()
            desk.keep {
                ran += 1
                then {}
            }
            desk.keep {
                ran += 2
                then {}
            }
            desk.keep {
                ran += 3
                then {}
            }
            window.close()
            bench.quit()
            check(ran == listOf(3) || ran == listOf(1, 3)) { "expected latest keep to run, got $ran" }
            check(3 in ran) { "the latest keep was lost: $ran" }
        },
    )

    /** Idle reading that tells what was done with it. */
    private class Reading : Idle {
        val log = mutableListOf<String>()
        override fun prepare() {
            log += "begun"
        }
        override fun read(go: Go): Then? {
            log += if (go.on()) "read" else "stopped"
            return if (log.last() == "read") then { log += "shown" } else null
        }
    }

    private val DATED = Regex("---\nupdated: '[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z'\n---\nправка")
    private const val NOTE = "a.md"
    private const val OTHER = "b.md"

    private object Notes : ImportSource {
        private val texts = mapOf(NOTE to "альфа", OTHER to "бета", "Дом.md" to "---\ntype: project\nproject: Дом\n---\n")
        override fun childrenAt(folder: String) = texts.keys.map { Item(it, false) }
        override fun load(path: String, binary: Boolean) = texts.getValue(path)
    }

    /** A vault in a folder of the user, unless it is a private one. */
    private class Files(
        override val identity: String,
        override val visible: Boolean,
        val names: MutableMap<String, String> = mutableMapOf(),
    ) : WorkingFiles {
        var refuses: (String) -> Boolean = { false }
        var drafts = 0

        /** The last attempt to write a draft was refused. */
        var unwritten = false
        override fun mkdir(path: String) = Status.OK
        override fun digest(text: String) = text.hashCode().toString()
        override fun fetch(name: String) = FileValue(names[name])
        override fun put(name: String, expected: String?, value: String?): Status {
            val refused = refuses(name)
            if (name.endsWith(".draft")) unwritten = refused
            if (refused) return Status.ACCESS
            if (names[name] != expected) return Status.CONFLICT
            if (name.endsWith(".draft")) drafts++
            if (value == null) names.remove(name) else names[name] = value
            return Status.OK
        }

        /** What another start of the app would find. Looking changes nothing here. */
        fun copy() = WorkingVault(Files(identity, visible, names.toMutableMap()))
    }

    private class Shelf(files: Files) : Browser {
        val vault = WorkingVault(files)
        override val key = files.identity
        override val label = "contract"
        override val notes = vault
        override val portable = true
    }

    private class Run(val bench: WriterBench, private val name: String, private val visible: Boolean = true) {
        val window = bench.window
        val desk = bench.desk
        var files = Files("00000000-0000-4000-8000-00000000000a", visible)
            private set

        init {
            enter(files)
            rest()
            open(NOTE)
            rest()
            same("альфа", desk.text(), "the open note")
        }

        fun check(right: Boolean, message: () -> String) {
            if (!right) error("$name: ${message()}")
        }
        fun same(expected: Any?, found: Any?, what: String) = check(expected == found) { "$what: expected $expected, found $found" }

        fun rest() = repeat(8) {
            bench.work()
            bench.show()
        }
        fun step(work: () -> Unit) = desk.step(Attempt.CHANGE, {
            work()
            then {}
        }) {}

        fun enter(next: Files) {
            files = next
            val shelf = Shelf(next)
            if (next.names.isEmpty()) same(Status.OK, shelf.vault.initialize(Notes).status, "a new vault")
            window.accept(
                WindowIntent.Enter(object : Door {
                    override fun open() = Found(
                        Arrival(shelf, shelf.vault.store, Place(Route.Folder("")), emptyList(), emptySet(), whole = false, greeting = null),
                    )
                    override fun leaving() = Unit
                    override fun entered(arrival: Arrival?, lists: BoardResult?) = Unit
                    override fun failed() = error("$name: the vault does not open")
                }),
            )
        }
        fun open(path: String) = window.accept(WindowIntent.Go(Place(Route.Folder(""), Pick.Note(path)), null))

        private fun rows() = files.copy().list("").items.filter { !it.directory }.map { it.name }
        private fun id(path: String) = checkNotNull(files.copy().read(path).document?.version).noteId
        fun name(path: String) = if (visible) "/$path" else id(path) + ".md"
        fun outside(text: String, path: String = NOTE) {
            files.names[name(path)] = text
        }

        /** The committed file, whatever the app knows about it. The line with the time of its last edit is not a text of anybody. */
        fun file(path: String = NOTE, files: Files = this.files) = whole(path, files)?.let { Note(it).body }
        fun whole(path: String = NOTE, files: Files = this.files) = files.names[name(path)]
        fun draft(path: String = NOTE, files: Files = this.files) =
            checkNotNull(files.copy().read(path).document).takeIf { it.hasDraft }?.initial

        /** Every text of the vault: notes and drafts. */
        fun texts() = rows().flatMap { listOf(file(it), draft(it)) }.filterNotNull()

        fun conflict(mine: String, theirs: String) {
            same(theirs, file(), "the file of the other program")
            same(mine, desk.text(), "the text of the user")
            same(mine, draft(), "the draft")
            check(desk.document?.conflict == true && desk.locked && !desk.busy) { "the user is asked" }
        }
        fun disputed() {
            bench.type("моё")
            rest()
            outside("чужое")
            bench.save()
            rest()
            conflict("моё", "чужое")
        }

        /** The lists show the vault as a new start would. */
        fun agree(after: String = "", unreadable: Boolean = false) {
            fun KnowledgeNote.facts() = listOf(path, lead, properties)
            val fresh = mutableMapOf<String, List<Any?>>()
            val status = files.copy().store.scan { fresh[it.version.noteId] = it.facts() }.status
            if (status != Status.OK && unreadable) return
            same(Status.OK, status, "a new start$after")
            val known = fresh.keys.associateWith { window.state.board?.note(it)?.facts() }
            same(fresh, known, "the lists$after")
        }

        /** Whatever comes in whatever order, neither the text of the user nor an edit from outside is lost. */
        fun chance(random: Random) {
            /** The newest text of the user that must be somewhere. */
            var mine: String? = null

            /** The newest edit from outside that the window has not shown yet. Nothing may be written over it. */
            var theirs: String? = null
            var asked = 0
            var ran = 0
            var failed = 0
            val log = mutableListOf<String>()
            fun look() {
                val document = desk.document
                if (document?.id?.path == NOTE && !document.conflict && document.body == theirs) theirs = null
            }
            fun prove() {
                theirs?.let { check(file() == it) { "an edit from outside is lost: $it became ${file()} after $log" } }
                mine?.let {
                    check(desk.text() == it || it in texts()) { "a text is lost: $it is not in ${desk.text()} and ${texts()} after $log" }
                }
            }
            for (i in 1..40) {
                when (random.nextInt(17)) {
                    in 0..2 -> if (desk.document != null) {
                        val text = "моё $i"
                        bench.type(text)
                        // A busy window may refuse a text, but it never takes a part of it.
                        if (desk.text() == text) mine = text
                        log += if (mine == text) "typed $i" else "refused $i"
                    }

                    3, 4 -> {
                        bench.save()
                        log += "save"
                    }

                    5 -> {
                        if (file() == mine) mine = null // it was saved, and the other program has seen it
                        theirs = "чужое $i"
                        outside("чужое $i")
                        log += "outside $i"
                    }

                    6 -> {
                        window.accept(WindowIntent.Look(returned = true))
                        log += "look"
                    }

                    7 -> {
                        window.accept(WindowIntent.Reload)
                        log += "reload"
                    }

                    8 -> {
                        if (!desk.busy) asked++
                        desk.step(Attempt.CHANGE, {
                            ran++
                            then {}
                        }) { failed++ }
                        log += "step"
                    }

                    9 -> if (desk.document?.conflict == true && !desk.busy) {
                        val copies = random.nextBoolean()
                        if (!copies) mine = null
                        bench.settle(copies)
                        log += "settle $copies"
                    }

                    10 -> {
                        open(if (random.nextInt(3) == 0) OTHER else NOTE)
                        log += "open"
                    }

                    11 -> {
                        bench.work()
                        log += "work"
                    }

                    12 -> {
                        bench.work()
                        bench.show()
                        log += "show"
                    }

                    13 -> {
                        // The disk is full, or only drafts cannot be written, until it is well again.
                        val drafts = random.nextBoolean()
                        val well = random.nextBoolean()
                        files.refuses = { !well && (!drafts || it.endsWith(".draft")) }
                        log += if (well) {
                            "well"
                        } else if (drafts) {
                            "no drafts"
                        } else {
                            "full"
                        }
                    }

                    14 -> if (desk.document?.id?.path == NOTE && desk.document?.conflict == false && !desk.busy) {
                        mine = null
                        bench.discard()
                        log += "discard"
                    }

                    else -> {
                        rest()
                        log += "rest"
                    }
                }
                look()
                prove()
            }
            files.refuses = { false }
            if (random.nextInt(3) == 0) {
                // Without the disk nothing can be promised. A Mac also tries again before it lets the process go.
                val warned = bench.stuck || files.unwritten
                bench.quit()
                theirs?.let { same(it, file(), "the edit from outside after the end and $log") }
                if (!warned) mine?.let { check(it in texts()) { "a text is lost with the process: $it is not in ${texts()} after $log" } }
                return
            }
            rest()
            look()
            prove()
            same(asked, ran + failed, "steps after $log")
            check(!desk.busy) { "the writer is free after $log" }
            if (desk.document?.conflict == true) {
                bench.settle(mine = true)
                rest()
                look()
                prove()
                check(desk.document?.conflict == false) { "the conflict is settled after $log" }
            }
            window.accept(WindowIntent.Look(returned = true))
            rest()
            agree(" after $log", unreadable = !visible)
        }
    }
}
