package com.ifyou.axonory.files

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
        assertNull(store.load())

        val first = """{"v":1,"entries":[{"provider":"p","account":"a","vault":"stage1test","incarnation":"plain"}]}"""
        store.save(first)
        assertEquals(first, store.load())
        assertTrue(target.isFile)
        assertFalse(target.resolveSibling("${target.name}.tmp").exists())

        val second = """{"v":1,"entries":[]}"""
        store.save(second)
        assertEquals(second, store.load())

        store.clear()
        assertNull(store.load())
        assertFalse(target.exists())
    }
}
