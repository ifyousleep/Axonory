package com.ifyou.axonory.files

import com.ifyou.axonory.Stage1StateLoadStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AndroidStage1StateStoreTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun savesOverwritesLoadsAndClearsAtomically() {
        val target = folder.root.resolve("nested/stage1-drive-state.json")
        val store = AndroidStage1StateStore(target)
        val initial = store.load()
        assertEquals(Stage1StateLoadStatus.ABSENT, initial.status)
        assertNull(initial.serialized)

        val first = """{"v":1,"entries":[{"provider":"p","account":"a","vault":"stage1test","incarnation":"plain"}]}"""
        assertTrue(store.save(first))
        val loadedFirst = store.load()
        assertEquals(Stage1StateLoadStatus.LOADED, loadedFirst.status)
        assertEquals(first, loadedFirst.serialized)
        assertTrue(target.isFile)
        assertFalse(target.resolveSibling("${target.name}.tmp").exists())

        val second = """{"v":1,"entries":[]}"""
        assertTrue(store.save(second))
        val loadedSecond = store.load()
        assertEquals(Stage1StateLoadStatus.LOADED, loadedSecond.status)
        assertEquals(second, loadedSecond.serialized)

        store.clear()
        val cleared = store.load()
        assertEquals(Stage1StateLoadStatus.ABSENT, cleared.status)
        assertNull(cleared.serialized)
        assertFalse(target.exists())
    }

    @Test fun reportsFailureWhenTargetIsDirectoryOrParentIsFile() {
        val dirTarget = folder.newFolder("stage1-dir")
        val dirStore = AndroidStage1StateStore(dirTarget)
        assertEquals(Stage1StateLoadStatus.FAILED, dirStore.load().status)
        assertFalse(dirStore.save("""{"v":1,"entries":[]}"""))
        assertFalse(dirTarget.resolveSibling("${dirTarget.name}.tmp").exists())

        val parentFile = folder.newFile("blocking-file")
        val blockedStore = AndroidStage1StateStore(parentFile.resolve("stage1-drive-state.json"))
        assertFalse(blockedStore.save("""{"v":1,"entries":[]}"""))
    }
}
