package com.ifyou.axonory.files

import com.ifyou.axonory.storage.Note
import com.ifyou.axonory.storage.SaveResult
import com.ifyou.axonory.vault.DocumentId
import com.ifyou.axonory.vault.Item
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StorageTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun deletedDemoNoteRecoversPrivateDraftToCopy() {
        val root = folder.newFolder("demo")
        val drafts = folder.newFolder("drafts")
        val demo = Demo(root, drafts)
        root.resolve("old.md").writeText("old")
        demo.open("old.md").id.let { assertTrue(demo.persist(it, Note("old").checkpoint(it, "local"))) }
        assertTrue(root.resolve("old.md").delete())
        val unrelated = root.resolve("other.md.draft").apply { writeText("untouched") }
        assertTrue(demo.list("").single().hasDraft)
        assertEquals("untouched", unrelated.readText())
        val reopened = Demo(root, drafts).open("old.md")
        assertEquals("local", reopened.initial)
        val saved = reopened.save(reopened.initial)
        assertTrue(saved.success)
        assertEquals("local", root.resolve(saved.document.id.name).readText())
        assertFalse(root.resolve("old.md").exists())
        assertFalse(demo.checkpoint(reopened.id).exists())
    }

    @Test fun threeFilesHaveIndependentPrivateCheckpoints() {
        val drafts = folder.newFolder()
        fun store(key: String) = object : Storage(drafts, key) {
            override val label = key
            override fun entries(folder: String) = listOf(Item("backlog.md", false))
            override fun read(id: DocumentId) = "base"
            override fun replace(id: DocumentId, base: Note, text: String) = SaveResult.FAILED
            override fun createCopy(id: DocumentId, text: String, conflict: Boolean) = null
        }
        val path = "2026/12/backlog.md"
        val a = store("A")
        val b = store("B")
        assertFalse(a.open(path).save("local").success)
        assertEquals("local", store("A").open(path).initial)
        assertEquals("base", b.open(path).initial)
        assertEquals("base", a.open("2026/backlog.md").initial)
        assertTrue(runCatching { b.checkpoint(a.open(path).id) }.isFailure)
        assertTrue(runCatching { a.open("../backlog.md") }.isFailure)
    }
}
