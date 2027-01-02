package com.ifyou.axonory.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DriveSessionStoreTest {
    @get:Rule val folder = TemporaryFolder()

    private val file by lazy { folder.newFolder("session").resolve("drive-session") }
    private val marker by lazy { folder.newFolder("marker").resolve("drive-signed-out") }
    private val store by lazy { DriveSessionStore(file, marker) }
    private val nothing = DriveSaved()

    /** A folder that is not empty can be neither replaced, emptied nor deleted. */
    private fun block(target: File) {
        target.mkdir()
        target.resolve("inside").writeText("x")
    }

    @Test fun holdsOnlyTheTwoIds() {
        assertEquals(nothing, store.load())
        for (saved in listOf(DriveSaved("0123-Ab_9"), DriveSaved(request = "r-1"), DriveSaved("0123-Ab_9", "r-1"))) {
            assertTrue(store.save(saved))
            assertEquals(saved, DriveSessionStore(file, marker).load())
        }
        assertEquals("0123-Ab_9\nr-1", file.readText())
        assertEquals(listOf("drive-session"), file.parentFile?.list()?.toList())
        assertFalse(marker.exists())
    }

    @Test fun clearingForgetsEverything() {
        store.save(DriveSaved("first", "r-1"))
        assertTrue(store.clear())
        assertFalse(file.exists())
        assertEquals(nothing, store.load())
        assertTrue(store.clear())
        store.save(DriveSaved("first"))
        assertTrue(store.save(nothing))
        assertFalse(file.exists())
    }

    @Test fun aDamagedFileRestoresNothing() {
        for (text in listOf("", "first", "first\nr-1\nmore", "person@example.com\n", "a".repeat(129) + "\n")) {
            file.writeText(text)
            assertEquals(nothing, store.load())
        }
        assertFalse(store.save(DriveSaved("person@example.com")))
    }

    @Test fun theMarkerStandsInForAFileThatCannotBeRemoved() {
        block(file)
        assertFalse(store.save(DriveSaved("first")))
        assertTrue(store.clear())
        assertTrue(marker.exists())

        // The old account is readable again, as after a passing disk error. The sign-out still counts.
        file.deleteRecursively()
        file.writeText("first\n")
        assertEquals(nothing, DriveSessionStore(file, marker).load())
        assertFalse("the removal is repeated", file.exists())
        assertFalse(marker.exists())
    }

    @Test fun onlyANewAccountTakesTheMarkerAway() {
        block(file)
        store.clear()
        file.deleteRecursively()
        assertTrue(store.save(DriveSaved("second")))
        assertFalse(marker.exists())
        assertEquals(DriveSaved("second"), store.load())
    }

    @Test fun aMarkerThatStaysKeepsEverythingSignedOut() {
        block(marker)
        assertFalse(store.save(DriveSaved("first")))
        assertEquals(nothing, store.load())
    }

    @Test fun aSignOutThatNothingCanRecordIsNotConfirmed() {
        block(file)
        val blocked = DriveSessionStore(file, folder.newFile("not-a-folder").resolve("drive-signed-out"))
        assertFalse(blocked.clear())
    }
}
