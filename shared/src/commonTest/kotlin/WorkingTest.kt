package com.ifyou.axonory.vault

import kotlin.test.*
import kotlin.uuid.Uuid

class WorkingTest {
    internal class Disk : WorkingFiles {
        override val identity = Uuid.random().toString()
        val files = mutableMapOf<String, String>()
        var fail: (String) -> Boolean = { false }
        override fun digest(text: String) = text.hashCode().toString()
        override fun fetch(name: String) = FileValue(files[name])
        override fun put(name: String, expected: String?, value: String?): Status {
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
        disk.fail = { it == "index" && disk.files["$id.md"] == prefix + "!" }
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
        disk.files["index"] = "SBV2"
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
        disk.fail = { it == "index" && disk.files.keys.count { key -> key.endsWith(".md") } == 2 }
        assertFalse(vault.create("b.md", "data").status == Status.OK)
        disk.fail = { false }
        val reopened = WorkingVault(disk)
        assertEquals("data", reopened.read("b.md").document!!.body)
        assertEquals(Status.CONFLICT, reopened.create("b.md", "data").status)
        assertEquals(2, disk.files.keys.count { it.endsWith(".md") })
    }

    @Test fun sameSessionRetryAfterPublication() {
        disk.fail = { it == "index" && disk.files["$id.md"] == prefix + "!" }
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
}
