package com.ifyou.axonory.storage

import com.ifyou.axonory.vault.Status
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VaultSessionTest {
    private val disk = WorkingTest.Disk(visible = true)
    private val root = "folder/${disk.identity}"
    private val held = mutableSetOf<String>()
    private val locks = object : VaultLocks {
        override fun acquire(key: String): VaultLock? {
            if (!held.add(key)) return null
            return object : VaultLock {
                override fun unlock() {
                    check(held.remove(key))
                }
            }
        }
    }

    private fun VaultSession.open(files: WorkingTest.Disk = disk, path: String = root): WorkingVault {
        assertTrue(prepare(files.identity, path))
        val vault = vaultOn(files)
        bind(vault)
        if (files.files.isEmpty()) assertEquals(Status.OK, vault.initialize(null).status)
        accept()
        return vault
    }

    @Test fun secondWindowIsRefusedDuringPublishWhileAnotherVaultCanCommit() {
        val first = VaultSession(locks)
        val second = VaultSession(locks)
        val vault = first.open()
        val a = vault.seed("a.md", "old").document!!
        val concurrent = vault.read("a.md").document!!
        val b = vault.seed("b.md", "two").document!!
        val other = WorkingTest.Disk()
        var interrupted = false
        disk.intrude = { name, _ ->
            if (name == "/a.md") {
                interrupted = true
                assertFalse(second.prepare(disk.identity, root))
                assertFalse(second.prepare(disk.identity, "$root/copy"))
                assertFalse(second.prepare(other.identity, root))
                val independent = second.open(other, "$root/other")
                assertTrue(independent.seed("a.md", "independent").document!!.save("saved").success)
                assertEquals("saved", independent.read("a.md").document!!.initial)
            }
        }
        val saved = a.save("new")
        assertTrue(interrupted && saved.success)
        assertEquals(Status.CONFLICT, vault.rename(a.version!!, "c.md").status)
        assertFalse(concurrent.save("stale").success)
        assertEquals("stale", vault.read("a.md").document!!.initial)
        assertEquals(edited("new"), disk.files["/a.md"])
        val otherSave = b.save("second")
        assertTrue(otherSave.success)
        assertEquals(saved.document.version, vault.read("a.md").document!!.version)
        assertEquals(edited("second"), disk.files["/b.md"])
        val version = otherSave.document.version!!
        assertEquals(Status.OK, vault.delete(version).status)
        val before = disk.files.toMap()
        assertEquals(Status.OK, vault.delete(version).status)
        assertEquals(before, disk.files)
        first.close()
        second.close()
        assertTrue(held.isEmpty())
    }

    @Test fun failedSwitchAndExternalEditPreserveBothTexts() {
        val first = VaultSession(locks)
        val second = VaultSession(locks)
        val vault = first.open()
        val doc = vault.seed("a.md", "old").document!!
        assertTrue(doc.checkpoint("mine"))
        val next = WorkingTest.Disk()
        assertTrue(first.prepare(next.identity, "$root/new"))
        assertFalse(second.prepare(disk.identity, root))
        assertFalse(second.prepare(next.identity, "$root/new"))
        first.cancel()
        disk.files["/a.md"] = "external"
        assertFalse(doc.save("mine").success)
        first.open(next, "$root/new")
        val before = disk.files.toMap()
        assertFalse(doc.checkpoint("late"))
        assertFalse(doc.save("late").success)
        assertEquals(before, disk.files)
        val reopened = second.open().read("a.md").document!!
        assertTrue(reopened.conflict)
        assertEquals(doc.version!!.noteId, reopened.version!!.noteId)
        assertEquals("mine", reopened.initial)
        assertEquals("external", disk.files["/a.md"])
        first.close()
        second.close()
        assertFalse(second.prepare(disk.identity, root))
        assertTrue(held.isEmpty())
    }

    @Test fun stopAfterPublicationSettlesOnceOnHandoff() {
        val first = VaultSession(locks)
        val doc = first.open().seed("a.md", "before").document!!
        val id = doc.version!!.noteId
        disk.fail = { it == "log" && disk.files["/a.md"] == edited("after") }
        assertFalse(doc.save("after").success)
        assertNotNull(disk.files["$id.draft"])
        first.close()
        disk.fail = { false }
        val second = VaultSession(locks)
        val restored = second.open().read("a.md").document!!
        assertEquals("after", restored.initial)
        assertEquals(id, restored.version!!.noteId)
        assertNotEquals(doc.version, restored.version)
        assertEquals("before", disk.files["$id.0"])
        assertNull(disk.files["$id.draft"])
        assertEquals(restored.version, second.open(path = "$root/moved").read("a.md").document!!.version)
        second.close()
        assertTrue(held.isEmpty())
    }

    @Test fun nativeRefusalReleasesPartialReservation() {
        val owner = VaultSession(locks)
        held.add("root/$root")
        assertFalse(owner.prepare(disk.identity, root))
        assertEquals(setOf("root/$root"), held)
        held.clear()
        owner.open()
        owner.close()
        owner.close()
        assertTrue(held.isEmpty())
    }
}
