package com.ifyou.axonory.storage

import com.ifyou.axonory.vault.Status
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/** The registry is two files: all rows, and what has changed since they were written. */
class RegistryTest {
    private val disk = WorkingTest.Disk(visible = true)
    private val vault = WorkingVault(disk).also { assertEquals(Status.OK, it.initialize(null).status) }
    private fun number(name: String) = disk.files[name]!!.lines()[1].split('\t')[3].toInt()
    private fun WorkingVault.paths() = buildSet { assertEquals(Status.OK, scan { add(it.path) }.status) }
    private fun fill(count: Int) = repeat(count) { assertEquals(Status.OK, vault.create("$it.md", "$it").status) }

    @Test fun aStepWritesOnlyTheLogUntilItHasGrown() {
        val index = disk.files["index"]
        fill(200)
        assertEquals(index, disk.files["index"])
        assertEquals(1, number("index"))
        fill1("200.md")
        assertEquals(2 to 2, number("index") to number("log"))
        assertEquals(3, disk.files["log"]!!.lines().size)
        assertEquals(201, WorkingVault(disk).paths().size)
    }
    private fun fill1(path: String) = assertEquals(Status.OK, vault.create(path, path).status)

    /** Stop before each of the writes of a step that also renews the index. */
    @Test fun stopWhileTheIndexIsRenewedLosesNothing() {
        fill(200)
        val before = disk.files.toMap()
        for (stop in 0..5) {
            val copy = WorkingTest.Disk(visible = true, identity = disk.identity).also { it.files.putAll(before) }
            var writes = 0
            copy.fail = { writes++ >= stop }
            val status = WorkingVault(copy).create("last.md", "last").status
            // Intent, text and confirmation. The two after them are the new index and its empty log.
            assertEquals(if (stop >= 3) Status.OK else Status.ACCESS, status, "step $stop")
            copy.fail = { false }
            val again = WorkingVault(copy)
            assertEquals(if (stop >= 2) 201 else 200, again.paths().size, "step $stop")
            // An index without its log must not swallow the next steps.
            assertEquals(Status.OK, again.create("next.md", "next").status)
            assertTrue("next.md" in WorkingVault(copy).paths(), "step $stop")
        }
    }

    @Test fun theSameSessionGoesOnAfterAFailedRenewal() {
        for (stop in 3..4) {
            var writes = 0
            fill(if (stop == 3) 200 else 0)
            disk.fail = { writes++ >= stop }
            fill1("last $stop.md")
            disk.fail = { false }
            fill1("next $stop.md")
            assertEquals(vault.paths(), WorkingVault(disk).paths())
            assertTrue("last $stop.md" in vault.paths())
        }
    }

    @Test fun aFolderThatWasCopiedInPartIsRefused() {
        fill(3)
        val old = disk.files.toMap()
        fun refused(step: String, change: MutableMap<String, String>.() -> Unit) {
            val copy = WorkingTest.Disk(visible = true, identity = disk.identity).also {
                it.files.putAll(disk.files)
                it.files.change()
            }
            val before = copy.files.toMap()
            assertEquals(Status.FAILED, WorkingVault(copy).list("").status, step)
            assertEquals(before, copy.files, step)
        }
        refused("no log") { remove("log") }
        refused("cut log") { put("log", getValue("log").dropLast(3)) }
        refused("foreign index") { put("index", getValue("index").replace("folder", "private")) }
        repeat(200) { fill1("x$it.md") }
        assertEquals(2, number("log"))
        refused("the index is late") { put("index", old.getValue("index")) }
        repeat(201) { fill1("y$it.md") }
        assertEquals(3, number("log"))
        refused("the log is much too old") { put("log", old.getValue("log")) }
    }

    @Test fun aRowThatIsGoneStaysGone() {
        fill(1)
        repeat(201) { fill1("x$it.md") }
        disk.files.remove("/0.md")
        val doc = vault.read("0.md").document!!
        assertTrue(doc.missing && doc.acceptDisk().removed)
        assertFalse("0.md" in WorkingVault(disk).list("").items.map { it.name })
        fill1("0.md")
        assertTrue("0.md" in WorkingVault(disk).paths())
    }

    @Test fun repeatedInPlaceUpdatesDoNotRetainParentSnapshots() {
        val files = WorkingTest.Disk(visible = true)
        val registry = Registry(files, VISIBLE)
        val id = uuid()
        val initial = Entry(id, uuid(), "md", files.digest("v0"), "-", "note.md")
        var current = Index(listOf(initial))
        registry.create(current)
        repeat(260) { step ->
            val updated = initial.copy(revision = uuid(), hash = files.digest("v${step + 1}"))
            current = current.replace(updated)
            registry.write(current)
            assertNull(current.parentStamp)
            assertNull(current.replacedEntry)
        }
        val reopened = Registry(files, VISIBLE).read {}
        assertEquals(current.entries, reopened.entries)
    }
}
