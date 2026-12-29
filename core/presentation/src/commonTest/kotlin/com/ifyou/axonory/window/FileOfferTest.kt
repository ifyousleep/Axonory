package com.ifyou.axonory.window

import com.ifyou.axonory.contract.Disk
import com.ifyou.axonory.contract.TestWindow
import com.ifyou.axonory.storage.FolderSurvey
import com.ifyou.axonory.storage.WorkingFiles
import com.ifyou.axonory.storage.WorkingVault
import com.ifyou.axonory.vault.Item
import com.ifyou.axonory.views.BoardResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FileOfferTest {
    @Test fun startupDeclineReturnAndStaleClicks() {
        val disk = Disk()
        var scans = 0
        val files = object : WorkingFiles by disk, FolderSurvey {
            override val visible = true
            override fun inspect(name: String) = disk.fetch(name)
            override fun children(folder: String): List<Item> {
                scans++
                return disk.files.keys.filter { it.startsWith('/') }.map { Item(it.drop(1), false) }
            }
        }
        val vault = WorkingVault(files)
        vault.initialize(null)
        disk.files["/external.md"] = "# New"
        val before = disk.files.toMap()
        val window = TestWindow(false)
        val browser = object : Browser {
            override val notes = vault
            override val key = vault.identity
            override val label = "test"
            override val portable = true
        }
        val door = object : Door {
            override fun open() = Found(Arrival(browser, vault.store, Place(Route.Folder("")), emptyList(), emptySet(), false, null))
            override fun leaving() = Unit
            override fun entered(arrival: Arrival?, lists: BoardResult?) = Unit
            override fun failed() = error("enter")
        }
        window.send(WindowIntent.Enter(door))
        val first = window.state.offer!!
        assertEquals(1, first.count)
        window.send(WindowIntent.DecideFiles(first, false))
        window.send(WindowIntent.Look(false))
        assertEquals(1, scans)
        assertNull(window.state.offer)
        assertEquals(before, disk.files)
        window.send(WindowIntent.Look(true))
        val second = window.state.offer!!
        window.send(WindowIntent.DecideFiles(first, true))
        assertEquals(before, disk.files)
        window.send(WindowIntent.DecideFiles(second, true))
        assertEquals("external.md", window.state.files.items!!.single().name)
        assertNull(window.state.offer)
        assertEquals(3, scans)

        window.go(Route.Folder(""), Pick.Note("external.md"))
        val document = window.desk.document!!
        window.desk.draft = "unsaved"
        disk.files["/another.md"] = "# Another"
        window.send(WindowIntent.Look(true))
        window.send(WindowIntent.DecideFiles(window.state.offer!!, true))
        assertEquals(2, window.state.files.items!!.size)
        assertEquals(document, window.desk.document)
        assertEquals("unsaved", window.desk.draft)
    }
}
