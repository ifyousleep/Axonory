package com.ifyou.axonory.storage

import com.ifyou.axonory.notes.SaveReply
import com.ifyou.axonory.vault.Item
import com.ifyou.axonory.vault.Status
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.uuid.Uuid

class WorkingTest {
    internal class Disk(override val visible: Boolean = false, override val identity: String = Uuid.random().toString()) : WorkingFiles {
        override fun mkdir(path: String) = Status.OK
        val files = mutableMapOf<String, String>()
        var fail: (String) -> Boolean = { false }

        /** Another program gets in between the steps of the vault, right before the write of this file. */
        var intrude: (String, String?) -> Unit = { _, _ -> }
        override fun digest(text: String) = text.hashCode().toString()
        override fun fetch(name: String) = FileValue(files[name])
        override fun put(name: String, expected: String?, value: String?): Status {
            intrude(name, value)
            if (files[name] != expected) return Status.CONFLICT
            if (fail(name)) return Status.ACCESS
            if (value == null) files.remove(name) else files[name] = value
            return Status.OK
        }
    }

    private val disk = Disk()
    private val vault = WorkingVault(disk)
    private val prefix = "\uFEFF---\r\nunknown: [я, 🌱] # keep  \r\n---\r\n[[Сад]]  \r\n"
    private val doc = run {
        assertEquals(Status.OK, vault.initialize(null).status)
        vault.create("a.md", prefix).document!!
    }
    private val id = doc.version!!.noteId

    @Test fun savesMoveAndIsolation() {
        var current = doc
        repeat(3) {
            val result = current.save(doc.body + it)
            assertTrue(result.success)
            assertNotEquals(current.version!!.revision, result.document.version!!.revision)
            current = result.document
            assertEquals(id, current.version!!.noteId)
            assertEquals(prefix + it, disk.files["$id.md"])
            assertEquals(1, disk.files.keys.count { it.endsWith(".md") })
        }
        assertFalse(doc.save("stale").success)
        assertEquals(Status.CONFLICT, vault.rename(doc.version!!, "b.md").status)
        val moved = vault.rename(current.version!!, "b.md").document!!
        assertEquals(id, moved.version!!.noteId)
        assertNotEquals(id, vault.create("a.md", "other").document!!.version!!.noteId)
        assertEquals(Status.CONFLICT, vault.rename(moved.version!!, "A.md").status)
        assertEquals(Status.FAILED, vault.rename(moved.version!!, "../x.md").status)
        val other = WorkingVault(Disk())
        other.initialize(null)
        assertEquals(Status.CONFLICT, other.rename(moved.version!!, "c.md").status)
    }

    @Test fun listShowsWhatNotesCallThemselves() = listOf(false, true).forEach { visible ->
        val disk = Disk(visible)
        val vault = WorkingVault(disk)
        vault.initialize(object : ImportSource {
            override fun legacy(path: String) = FileValue(null)
            override fun childrenAt(folder: String) = if (folder == "") listOf(Item("Лес", true)) else emptyList()
            override fun load(path: String, binary: Boolean) = ""
        })
        val id = "Inbox-0f8fad5b-d9cb-469f-a165-70867728950e.md"
        vault.create("я.md", "---\ntitle: 'Арка'\n---\nтекст")
        vault.create("б.md", "")
        vault.create(id, "\n")
        vault.create("в.md", "---\nx: |\n---\nбез свойств")
        val lost = vault.create("г.md", "Вода").document!!.version!!
        disk.files.remove(if (visible) "/г.md" else "${lost.noteId}.md")
        assertEquals(
            listOf("Лес" to null, "я.md" to "Арка", "б.md" to "б", "в.md" to "без свойств", "г.md" to "г", id to null),
            vault.list("").items.map { it.name to it.heading },
        )
        assertEquals(listOf("Лес"), vault.folders())
    }

    @Test fun interruptedBeforeReplace() {
        disk.fail = { it.endsWith(".md") }
        assertEquals(Status.ACCESS, doc.save("retry").status)
        assertEquals(prefix, disk.files["$id.md"])
        disk.fail = { false }
        val retry = WorkingVault(disk).read("a.md").document!!
        assertEquals("retry", retry.initial)
        assertEquals(doc.version, retry.version)
        assertTrue(retry.save("retry").success)
    }

    @Test fun interruptedAfterReplace() {
        disk.fail = { it == "log" && disk.files["$id.md"] == prefix + "!" }
        assertFalse(doc.save(doc.body + "!").success)
        assertNotNull(disk.files["$id.draft"])
        disk.fail = { false }
        repeat(2) {
            val restored = WorkingVault(disk).read("a.md").document!!
            assertEquals(doc.body + "!", restored.initial)
            assertNotEquals(doc.version, restored.version)
            assertEquals(prefix, disk.files["$id.0"])
            assertNull(disk.files["$id.draft"])
        }
    }

    @Test fun ambiguousRecoveryAndCorruptIndexFailClosed() {
        disk.fail = { it.endsWith(".md") }
        doc.save("edit")
        disk.fail = { false }
        disk.files["$id.md"] = "external"
        val snapshot = disk.files.toMap()
        assertEquals(Status.CONFLICT, vault.read("a.md").status)
        assertEquals(snapshot, disk.files)
        disk.files["log"] = "SBV3"
        assertEquals(Status.FAILED, vault.list("").status)
    }

    @Test fun deletionAndConcurrentDraft() {
        val other = vault.read("a.md").document!!
        assertTrue(doc.checkpoint("mine"))
        assertFalse(other.checkpoint("theirs"))
        assertFalse(other.checkpoint(doc.body))
        disk.files.remove("$id.md")
        assertEquals(Status.CONFLICT, doc.save("mine").status)
        assertEquals("mine", vault.read("a.md").document!!.initial)
        assertNull(disk.files["$id.md"])
    }

    @Test fun createRecoversOneId() {
        disk.fail = { it == "log" && disk.files.keys.count { key -> key.endsWith(".md") } == 2 }
        assertFalse(vault.create("b.md", "data").status == Status.OK)
        disk.fail = { false }
        val reopened = WorkingVault(disk)
        assertEquals("data", reopened.read("b.md").document!!.body)
        assertEquals(Status.CONFLICT, reopened.create("b.md", "data").status)
        assertEquals(2, disk.files.keys.count { it.endsWith(".md") })
    }

    @Test fun sameSessionRetryAfterPublication() {
        disk.fail = { it == "log" && disk.files["$id.md"] == prefix + "!" }
        val edit = doc.body + "!"
        assertFalse(doc.save(edit).success)
        disk.fail = { false }
        assertTrue(doc.checkpoint(edit))
        assertTrue(doc.save(edit).success)
        assertNull(disk.files["$id.draft"])
    }

    @Test fun importKeepsScopedLegacyDraftSeparateFromSource() {
        var original = prefix
        val source = object : ImportSource {
            override fun childrenAt(folder: String) = listOf(Item("same.md", false))
            override fun load(path: String, binary: Boolean) = original
            override fun legacy(path: String) = FileValue(Note(prefix).checkpoint("legacy"))
        }
        val copy = WorkingVault(Disk())
        assertEquals(Status.OK, copy.initialize(source).status)
        assertEquals("legacy", copy.read("same.md").document!!.initial)
        original = "external"
        val other = Disk()
        assertEquals(Status.CONFLICT, WorkingVault(other).initialize(source).status)
        assertNull(other.files["index"])
    }

    @Test fun exportSkipsOnlyTheDamagedNote() {
        vault.create("b.md", "B")
        vault.create("c.md", "C")
        disk.files["$id.md"] = "external"
        val written = mutableListOf<String>()
        val target = object : ExportTarget {
            override fun add(path: String, binary: Boolean, data: String?): Status {
                if (path in written) return Status.CONFLICT
                written += path
                return Status.OK
            }
        }
        val result = vault.exportTo(target)
        assertEquals(Status.OK, result.status)
        assertEquals(listOf("b.md", "c.md"), written)
        assertEquals("a.md", result.skipped.single().path)
        assertTrue(result.skipped.any { it.path.endsWith("a.md") })
        val repeated = vault.exportTo(target)
        assertEquals(Status.CONFLICT, repeated.status)
        assertEquals("b.md", repeated.problem?.path)
    }

    @Test fun discardedDraftLeavesTheSavedRevision() {
        assertTrue(doc.checkpoint("mine"))
        assertEquals(setOf(id), vault.store.drafts())
        val open = WorkingVault(disk).read("a.md").document!!
        val saved = open.discard()
        assertEquals(SaveReply.DISCARDED, saved.reply)
        assertTrue(saved.success)
        assertEquals(doc.body, saved.document.initial)
        assertEquals(doc.version, saved.document.version)
        assertFalse(saved.document.hasDraft)
        assertEquals(prefix, disk.files["$id.md"])
        assertNull(disk.files["$id.draft"])
        assertEquals(emptySet(), vault.store.drafts())
        assertTrue(saved.document.save("next").success)
    }

    @Test fun discardNeverSettlesAConflict() {
        for (external in listOf("external", null)) {
            val doc = vault.read("a.md").document!!
            assertTrue(doc.checkpoint("mine"))
            if (external == null) disk.files.remove("$id.md") else disk.files["$id.md"] = external
            // Once from a session that does not know of the edit yet, once from one that does.
            for (open in listOf(doc, vault.read("a.md").document!!)) {
                val refused = open.discard()
                assertEquals(SaveReply.CONFLICT, refused.reply)
                assertFalse(refused.success)
                assertTrue(open.conflict)
                assertEquals(external == null, open.missing)
                assertEquals("mine", vault.read("a.md").document!!.initial)
            }
            disk.files["$id.md"] = prefix
            disk.files.remove("$id.draft")
        }
    }

    /** The file was still the same when the vault looked at it, and another program wrote before the draft was gone. */
    @Test fun editWhileTheDraftIsDiscardedKeepsBothTexts() = listOf(false, true).forEach { visible ->
        for (external in listOf("external", null)) {
            val disk = Disk(visible)
            val vault = WorkingVault(disk)
            assertEquals(Status.OK, vault.initialize(null).status)
            val doc = vault.create("a.md", prefix).document!!
            val draft = "${doc.version!!.noteId}.draft"
            val file = if (visible) "/a.md" else "${doc.version!!.noteId}.md"
            assertTrue(doc.checkpoint("mine"))
            disk.intrude = { name, value ->
                if (name == draft && value == null) {
                    if (external == null) disk.files.remove(file) else disk.files[file] = external
                }
            }
            val refused = doc.discard()
            disk.intrude = { _, _ -> }
            assertEquals(SaveReply.CONFLICT, refused.reply)
            assertFalse(refused.success)
            assertTrue(refused.document.conflict)
            assertEquals(external == null, refused.document.missing)
            assertTrue(refused.document.hasDraft)
            assertEquals(external, disk.files[file])
            val again = vault.read("a.md").document!!
            assertTrue(again.conflict)
            assertEquals("mine", again.initial)
        }
    }

    /** The same edit, and then the disk takes no more writes: the draft cannot be put back, but it has not gone either. */
    @Test fun refusedRestoreKeepsTheDiscardedDraft() = listOf(false, true).forEach { visible ->
        val disk = Disk(visible)
        val vault = WorkingVault(disk)
        assertEquals(Status.OK, vault.initialize(null).status)
        val doc = vault.create("a.md", prefix).document!!
        val id = doc.version!!.noteId
        val file = if (visible) "/a.md" else "$id.md"
        assertTrue(doc.checkpoint("mine"))
        disk.intrude = { name, value ->
            if (name == "$id.draft" && value == null) {
                disk.files[file] = "external"
                disk.fail = { disk.files["$id.draft"] == null }
            }
        }
        val refused = doc.discard()
        assertEquals(SaveReply.CONFLICT, refused.reply)
        assertTrue(refused.document.hasDraft)
        disk.intrude = { _, _ -> }
        disk.fail = { false }
        assertNull(disk.files["$id.draft"])
        val again = WorkingVault(disk).read("a.md").document!!
        assertTrue(again.conflict)
        assertEquals("mine", again.initial)
        assertEquals("external", disk.files[file])
        assertEquals(setOf(id), WorkingVault(disk).store.drafts())
        // The text goes on as any draft, and nothing of it is left once it is settled.
        assertTrue(again.checkpoint("mine too"))
        assertEquals("mine too", WorkingVault(disk).read("a.md").document!!.initial)
        assertTrue(WorkingVault(disk).read("a.md").document!!.acceptDisk().success)
        assertTrue(disk.files.keys.none { it.endsWith(".draft") })
    }

    /** The process ends after any of the writes, or the disk refuses all that come after it. */
    @Test fun interruptedDiscardBringsTheTextBack() {
        for (external in listOf(false, true)) {
            for (steps in 0..6) {
                val disk = Disk(visible = true)
                val vault = WorkingVault(disk)
                assertEquals(Status.OK, vault.initialize(null).status)
                val doc = vault.create("a.md", prefix).document!!
                assertTrue(doc.checkpoint("mine"))
                var left = steps
                disk.fail = { left-- <= 0 }
                disk.intrude = { name, value -> if (external && name.endsWith(".draft") && value == null) disk.files["/a.md"] = "external" }
                val outcome = doc.discard()
                disk.fail = { false }
                disk.intrude = { _, _ -> }
                val again = WorkingVault(disk).read("a.md").document!!
                val name = "external $external, steps $steps: ${outcome.reply}"
                assertEquals(!external && steps >= 3, outcome.success, name)
                assertEquals(if (outcome.success) doc.body else "mine", again.initial, name)
                assertEquals(!outcome.success, again.hasDraft, name)
                assertEquals(disk.files["/a.md"] == "external", again.conflict, name)
            }
        }
    }

    /** A spare copy that could not be removed must not come back after the newer text was saved. */
    @Test fun leftoverOfADiscardIsNotRestored() {
        assertTrue(doc.checkpoint("mine"))
        disk.files["$id.spare.draft"] = disk.files.getValue("$id.draft")
        val open = WorkingVault(disk).read("a.md").document!!
        assertTrue(open.checkpoint("newer"))
        assertTrue(open.save("newer").success)
        val again = WorkingVault(disk).read("a.md").document!!
        assertEquals("newer", again.initial)
        assertFalse(again.hasDraft)
        assertTrue(disk.files.keys.none { it.endsWith(".draft") })
    }

    /** Leaving the editor writes the draft and then the file. The draft must outlive an edit that comes in between. */
    @Test fun editWhileTheTextIsSavedKeepsBothTexts() {
        for (step in listOf(".0", "log", "/a.md")) {
            val disk = Disk(visible = true)
            val vault = WorkingVault(disk)
            assertEquals(Status.OK, vault.initialize(null).status)
            val doc = vault.create("a.md", prefix).document!!
            assertTrue(doc.checkpoint("mine"))
            var met = false
            disk.intrude = { name, _ ->
                if (name.endsWith(step) && !met) {
                    met = true
                    disk.files["/a.md"] = "external"
                }
            }
            assertFalse(doc.save("mine").success, step)
            assertTrue(met, step)
            assertEquals("external", disk.files["/a.md"], step)
            val again = vault.read("a.md").document!!
            assertTrue(again.conflict, step)
            assertEquals("mine", again.initial, step)
        }
    }

    @Test fun discardThatCannotBeWrittenKeepsTheDraft() {
        assertTrue(doc.checkpoint("mine"))
        disk.fail = { it.endsWith(".draft") }
        assertEquals(SaveReply.NOT_DISCARDED, doc.discard().reply)
        disk.fail = { false }
        assertEquals("mine", vault.read("a.md").document!!.initial)
        assertTrue(doc.discard().success)
        assertNull(disk.files["$id.draft"])
    }

    /** The save was published although it was never confirmed, so its text is the saved one. */
    @Test fun discardAfterAnUnconfirmedSave() {
        disk.fail = { it == "log" && disk.files["$id.md"] == prefix + "!" }
        assertFalse(doc.save(doc.body + "!").success)
        disk.fail = { false }
        val result = doc.discard()
        assertEquals(prefix + "!", disk.files["$id.md"])
        assertTrue(result.success)
        assertEquals(doc.body, result.document.initial)
        assertTrue(result.document.body.endsWith("!"))
        assertNull(disk.files["$id.draft"])
    }

    @Test fun conflictKeepsDraftUntilOneVersionIsChosen() {
        assertTrue(doc.checkpoint("mine"))
        disk.files["$id.md"] = "external"
        val open = vault.read("a.md").document!!
        assertTrue(open.conflict)
        assertEquals("mine", open.initial)
        assertEquals(Status.CONFLICT, open.save("mine").status)
        assertTrue(open.checkpoint(open.body))
        assertNotNull(disk.files["$id.draft"])
        assertEquals(doc.body, vault.read("a.md").document!!.initial)
        val accepted = vault.read("a.md").document!!.acceptDisk()
        assertTrue(accepted.success)
        assertEquals("external", accepted.document.body)
        assertEquals(id, accepted.document.version!!.noteId)
        assertFalse(accepted.document.conflict)
        assertNull(disk.files["$id.draft"])
        assertTrue(accepted.document.save("next").success)
    }

    @Test fun conflictWithoutDraftOpensTheDiskText() {
        disk.files["$id.md"] = "external"
        val before = disk.files.toMap()
        val open = vault.read("a.md").document!!
        assertTrue(open.conflict)
        assertEquals("external", open.initial)
        assertTrue(open.checkpoint(open.initial))
        assertEquals(before, disk.files)
        assertEquals(Status.CONFLICT, open.save("edit").status)
        assertEquals("external", disk.files["$id.md"])
    }

    @Test fun ownVersionCanBeKeptAsCopy() {
        disk.files["$id.md"] = "external"
        val copy = vault.read("a.md").document!!.saveCopy("mine")
        assertTrue(copy.success)
        assertEquals("mine", copy.document.body)
        assertNotEquals(id, copy.document.version!!.noteId)
        val original = vault.read("a.md").document!!
        assertEquals("external", original.body)
        assertFalse(original.conflict)
        assertNull(disk.files["$id.draft"])
    }

    @Test fun deletedNoteCanBeDropped() {
        disk.files.remove("$id.md")
        val result = vault.read("a.md").document!!.acceptDisk()
        assertTrue(result.success && result.removed)
        assertTrue(vault.list("").items.isEmpty())
        assertEquals(Status.OK, vault.create("a.md", "new").status)
    }

    @Test fun typingContinuesAfterUnconfirmedSave() {
        disk.fail = { it == "log" && disk.files["$id.md"] == prefix + "!" }
        val edit = doc.body + "!"
        assertFalse(doc.save(edit).success)
        assertFalse(doc.checkpoint(edit + "?"))
        disk.fail = { false }
        assertTrue(doc.checkpoint(edit + "?"))
        assertEquals(edit, doc.body)
        val restored = WorkingVault(disk).read("a.md").document!!
        assertFalse(restored.conflict)
        assertEquals(edit + "?", restored.initial)
        val saved = doc.save(edit + "?")
        assertTrue(saved.success)
        assertEquals(prefix + "!?", disk.files["$id.md"])
        assertEquals(prefix + "!", vault.previous(saved.document.version!!).text)
    }

    @Test fun revertingAfterUnconfirmedSaveIsClean() {
        disk.fail = { it == "log" && disk.files["$id.md"] == prefix + "!" }
        val edit = doc.body + "!"
        assertFalse(doc.save(edit).success)
        disk.fail = { false }
        assertTrue(doc.checkpoint(edit + "?"))
        assertTrue(doc.checkpoint(edit))
        assertNull(disk.files["$id.draft"])
        assertEquals(SaveReply.UNCHANGED, doc.save(edit).reply)
    }

    @Test fun rejectedSaveRevealsTheConflictInTheOpenSession() {
        disk.files["$id.md"] = "external"
        assertFalse(doc.conflict)
        val outcome = doc.save("mine")
        assertEquals(Status.CONFLICT, outcome.status)
        assertTrue(doc.conflict && !doc.missing && doc.hasDraft && outcome.drafted)
        // Going back to the registered text keeps the draft, no other copy of it is left.
        assertTrue(doc.checkpoint(doc.body))
        assertNotNull(disk.files["$id.draft"])
        val copy = doc.saveCopy("mine").document
        assertEquals(prefix.removeSuffix("[[Сад]]  \r\n") + "mine", disk.files["${copy.version!!.noteId}.md"])
        assertEquals("external", vault.read("a.md").document!!.initial)
    }

    @Test fun sameTextDuringAConflictIsNotReportedAsSaved() {
        disk.files["$id.md"] = "external"
        assertEquals(SaveReply.CONFLICT, vault.read("a.md").document!!.save("external").reply)
        assertEquals(SaveReply.CONFLICT, doc.save("mine").reply)
        assertEquals(SaveReply.CONFLICT, doc.save(doc.body).reply)
    }

    @Test fun hugeTextStaysInTheDraft() {
        val before = disk.files["$id.md"]
        val huge = "ё".repeat(NOTE_LIMIT / 2)
        val outcome = doc.save(huge)
        assertEquals(SaveReply.TOO_LARGE, outcome.reply)
        assertTrue(!outcome.success && outcome.drafted && doc.hasDraft && !doc.conflict)
        assertEquals(before, disk.files["$id.md"])
        assertTrue(doc.save("меньше").success)
    }

    @Test fun deletedFileIsReportedAndItsTextSurvivesAsCopy() {
        disk.files.remove("$id.md")
        assertEquals(Status.CONFLICT, doc.save("mine").status)
        assertTrue(doc.conflict && doc.missing)
        assertTrue(vault.read("a.md").document!!.missing)
        val copy = doc.saveCopy("mine")
        assertEquals(SaveReply.COPIED_REMOVED, copy.reply)
        assertEquals(listOf(copy.document.id.name), vault.list("").items.map { it.name })
        assertFalse(copy.document.missing)
    }

    @Test fun blockedVaultIsNotReportedAsAnExternalEdit() {
        disk.fail = { it == "log" && disk.files["$id.md"] == prefix + "!" }
        assertFalse(doc.save(doc.body + "!").success)
        disk.files["$id.md"] = "external"
        assertEquals(Status.CONFLICT, doc.save(doc.body + "!").status)
        assertFalse(doc.conflict)
        assertNotNull(disk.files["$id.draft"])
    }

    @Test fun outcomeTellsWhetherTheTextIsStored() {
        disk.fail = { it.endsWith(".draft") }
        assertFalse(doc.save("lost").drafted)
        assertFalse(doc.hasDraft)
        disk.fail = { it.endsWith(".md") }
        assertTrue(doc.save("kept").drafted)
        assertFalse(doc.conflict)
    }

    @Test fun rejectedPathsNameTheReason() {
        assertEquals("a.md", vault.create("A.md", "").problem?.path)
        assertEquals("Нет", vault.create("Нет/b.md", "").problem?.path)
        assertEquals("Нет", vault.rename(doc.version!!, "Нет/a.md").problem?.path)
        assertEquals(doc.version, vault.read("a.md").document!!.version)
    }

    @Test fun externallyChangedNoteIsNotMoved() {
        disk.files["$id.md"] = "external"
        val moved = vault.rename(doc.version!!, "b.md")
        assertEquals(Status.CONFLICT, moved.status)
        assertEquals("a.md", moved.problem?.path)
        val open = vault.read("a.md").document!!
        assertTrue(open.conflict && !open.missing)
        assertEquals("external", open.body)
    }

    @Test fun headerStaysEditable() {
        val typed = vault.create("task.md", "").document!!.save("---\nstatus: opne\n---\nText").document
        assertTrue(typed.source)
        assertEquals("---\nstatus: opne\n---\nText", typed.initial)
        assertTrue(typed.save(typed.body.replace("opne", "open")).success)
        assertEquals("Text", vault.read("task.md").document!!.body)
        val source = vault.readSource("task.md").document!!
        assertEquals("---\nstatus: open\n---\nText", source.body)
        assertTrue(source.checkpoint(source.body + "!"))
        assertTrue(vault.read("task.md").document!!.source)
        val whole = vault.readSource("a.md").document!!
        assertTrue(whole.save(whole.body.replace("keep", "kept")).success)
        assertEquals(prefix.replace("keep", "kept"), disk.files["$id.md"])
    }

    @Test fun visuallyEqualNamesAreRejected() {
        assertEquals(Status.OK, vault.create("Мой ёж.md".decomposed(), "").status)
        assertEquals(Status.CONFLICT, vault.create("Мой ёж.md", "").status)
        assertEquals(Status.CONFLICT, vault.rename(doc.version!!, "МОЙ ЁЖ.md").status)
        val twin = vault.read("Мой ёж.md".decomposed()).document!!
        assertEquals(Status.OK, vault.rename(twin.version!!, "Мой ёж.md").status)
    }

    @Test fun importNamesTheProblemAndSkipsAttachments() {
        fun source(vararg items: Item, load: (String) -> String) = object : ImportSource {
            override fun childrenAt(folder: String) = items.toList()
            override fun load(path: String, binary: Boolean) = load(path)
            override fun legacy(path: String) = FileValue(null)
        }
        val copy = WorkingVault(Disk())
        val result = copy.initialize(
            source(
                Item("a.md", false),
                Item("big.png", false),
                Item("link", false, unsupported = true),
            ) { if (it == "big.png") error("large") else "A" },
        )
        assertEquals(Status.OK, result.status)
        assertEquals(listOf("big.png", "link"), result.skipped.map { it.path })
        assertEquals("A", copy.read("a.md").document!!.body)
        for (name in listOf("bad.md", "ж".repeat(61) + ".md", "a\\b.md")) {
            val failed = WorkingVault(Disk()).initialize(source(Item(name, false)) { error("bad") })
            assertEquals(Status.FAILED, failed.status)
            assertEquals(name, failed.problem?.path)
        }
    }
}

// Enough for the letters used in tests, common Kotlin has no normalizer.
internal fun String.decomposed() = replace("й", "и\u0306").replace("ё", "е\u0308")
