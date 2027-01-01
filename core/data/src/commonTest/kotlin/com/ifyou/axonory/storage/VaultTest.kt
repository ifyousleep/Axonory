package com.ifyou.axonory.storage

import com.ifyou.axonory.notes.SaveReply
import com.ifyou.axonory.vault.DocumentId
import com.ifyou.axonory.vault.Item
import com.ifyou.axonory.vault.Paths
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VaultTest {
    private val december = "Projects/Axonory/2026/12/backlog.md"
    private val year = "Projects/Axonory/2026/backlog.md"
    private val prefix = "\uFEFF---\r\nunknown: [я, 🌱] # keep  \r\n---\r\n"

    private class Store(override val identity: String) : Vault {
        val drafts = mutableMapOf<String, String>()
        var result = SaveResult.SAVED
        var writable = true
        var copy: String? = "local.md"
        var written: String? = null

        override fun persist(id: DocumentId, data: String?): Boolean {
            assertEquals(identity, id.vault)
            if (!writable) return false
            if (data == null) drafts.remove(id.path) else drafts[id.path] = data
            return true
        }

        override fun replace(id: DocumentId, base: Note, text: String): SaveResult {
            assertNotNull(drafts[id.path])
            if (result == SaveResult.SAVED) written = text
            return result
        }

        override fun createCopy(id: DocumentId, text: String, conflict: Boolean): String? {
            assertEquals(result == SaveResult.CONFLICT, conflict)
            written = text
            return copy
        }

        fun open(path: String, text: String?) = StoredDocument.open(this, Paths.document(identity, path)!!, text, drafts[path])!!
    }

    @Test fun aTextThatNoDraftCanHoldIsRefusedAndTheLastDraftStays() {
        val store = Store("a")
        val doc = store.open("a.md", "base")
        assertTrue(doc.checkpoint("typed"))
        val kept = store.drafts.toMap()
        for (text in listOf("x\uD83C", "x".repeat(CheckpointCodec.LIMIT))) {
            assertFalse(doc.checkpoint(text))
            assertEquals(SaveReply.DRAFT_FAILED, doc.save(text).reply)
            assertEquals(kept, store.drafts.toMap())
        }
    }

    @Test fun pathsRejectTraversalAndAmbiguity() {
        for (path in listOf(
            "", "/a.md", "a//b.md", "x/../a.md", "./a.md", "a\\b.md",
            "x\u0000.md", "a\n.md", "x.md/", "x.md.draft", "x".repeat(120) + ".md",
        )) {
            assertNull(Paths.document("A", path), path)
        }
        val id = Paths.document("A", "папка/🌱.MD")!!
        assertEquals(id.name, Paths.fromDraft(id.draftName))
        assertNull(Paths.fromDraft("../a.md.draft"))
        val item = Item("a.md", false)
        assertNull(Paths.listing(listOf(item, item), emptyList()))
        assertNull(Paths.listing(listOf(item), listOf("A.md")))
        assertTrue(Paths.listing(emptyList(), listOf("a.md"))!!.single().hasDraft)
    }

    @Test fun pendingEditStaysBoundToOriginalVaultAndFolder() {
        val a = Store("A")
        val b = Store("B")
        val first = a.open(december, "Dec")
        val other = b.open(december, "Other")
        val annual = a.open(year, "Year")
        assertEquals(3, listOf(first, other, annual).map { it.id.directoryKey }.distinct().size)
        assertNull(StoredDocument.open(b, first.id, "text", null))
        assertTrue(first.checkpoint("local"))
        assertEquals("local", a.open(december, null).initial)
        assertEquals("Other", b.open(december, "Other").initial)
        assertEquals("Year", a.open(year, "Year").initial)
        assertTrue(first.save("local").success)
        assertNull(b.written)
        assertTrue(a.drafts.isEmpty())
    }

    @Test fun noPublishWithoutDraftAndRetryKeepsBytes() {
        val store = Store("A")
        val doc = store.open(december, prefix + "Old\r\n")
        val edit = "[[Сад]]  \n[link](../a)\n"
        store.writable = false
        assertFalse(doc.save(edit).success)
        assertNull(store.written)
        store.writable = true
        store.result = SaveResult.FAILED
        assertFalse(doc.save(edit).success)
        val restored = store.open(december, prefix + "Old\r\n")
        assertEquals(edit, restored.initial)
        store.result = SaveResult.SAVED
        assertTrue(restored.save(edit).success)
        assertContentEquals(
            (prefix + "[[Сад]]  \r\n[link](../a)\r\n").encodeToByteArray(),
            store.written!!.encodeToByteArray(),
        )
        assertTrue(store.drafts.isEmpty())
    }

    @Test fun invalidCopyDoesNotClearRecovery() {
        for (mode in listOf(SaveResult.COPY_ONLY, SaveResult.CONFLICT)) {
            val store = Store("A")
            store.result = mode
            val doc = store.open(december, prefix + "Old")
            for (name in listOf(null, "backlog.md", "Backlog.md", "../malicious.md")) {
                store.copy = name
                assertFalse(doc.save("edited").success)
                assertEquals("edited", store.open(december, "external").initial)
            }
            store.copy = "copy.md"
            val result = doc.save("edited")
            assertTrue(result.success)
            assertEquals(doc.id.folder, result.document.id.folder)
            assertEquals("copy.md", result.document.id.name)
            assertEquals(prefix + "edited", store.written)
            assertTrue(store.drafts.isEmpty())
        }
    }

    @Test fun damagedCheckpointCannotBeOverwrittenByOpening() {
        val store = Store("A")
        store.drafts[year] = "damaged"
        assertNull(StoredDocument.open(store, Paths.document("A", year)!!, "valid", store.drafts[year]))
        assertEquals("damaged", store.drafts[year])
    }
}
