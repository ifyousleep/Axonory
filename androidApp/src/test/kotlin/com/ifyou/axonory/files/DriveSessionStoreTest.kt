package com.ifyou.axonory.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DriveSessionStoreTest {
    @get:Rule val folder = TemporaryFolder()

    private val file by lazy { folder.root.resolve("drive-session") }
    private val store by lazy { DriveSessionStore(file) }

    @Test fun holdsOnlyTheAccountId() {
        assertNull(store.load())
        assertTrue(store.save("0123-Ab_9"))
        assertEquals("0123-Ab_9", DriveSessionStore(file).load())
        assertEquals("0123-Ab_9", file.readText())
        assertEquals(listOf("drive-session"), folder.root.list()?.toList())
    }

    @Test fun clearingForgetsTheAccount() {
        store.save("first")
        assertTrue(store.clear())
        assertFalse(file.exists())
        assertNull(store.load())
        assertTrue(store.clear())
    }

    @Test fun aDamagedFileRestoresNothing() {
        for (text in listOf("", "first\nsecond", "person@example.com", "a".repeat(129))) {
            file.writeText(text)
            assertNull(store.load())
        }
        assertFalse(store.save("person@example.com"))
    }

    @Test fun reportsWhatItCouldNotWriteOrRemove() {
        // A folder that is not empty in place of the file can be neither replaced, emptied nor deleted.
        file.mkdir()
        file.resolve("inside").writeText("x")
        assertFalse(store.save("first"))
        assertFalse(store.clear())
        assertNull(store.load())
    }
}
