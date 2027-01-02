package com.ifyou.axonory

import com.ifyou.axonory.contract.SyntheticDrive
import com.ifyou.axonory.contract.SyntheticFault
import com.ifyou.axonory.crypto.RecoveryKey
import com.ifyou.axonory.crypto.VaultKey
import com.ifyou.axonory.crypto.WrappedKeys
import com.ifyou.axonory.drive.encodeStage1TestNote
import kotlin.test.Test
import kotlin.test.assertEquals

/** Objects that were changed, swapped or sealed by somebody else. */
class Stage2IntegrityTest : Stage2Bench() {
    /** A copy counts only when everything in it is the same, not when its ID is. */
    @Test fun nothingOldIsDeletedForACopyThatDiffers() {
        val note = encodeStage1TestNote("macos", 100)
        for ((parents, plain) in listOf(
            listOf("p0") to encodeStage1TestNote("macos", 999),
            listOf("p1") to note,
            emptyList<String>() to note,
        )) {
            cloud.clear()
            val android = android()
            val old = key()
            val new = key()
            android.create(old)
            val before = incarnations.single()
            plant(old, before, "p", listOf("p0"), note)
            drive.fault = { if (it.method == "DELETE") SyntheticFault.LOST_REQUEST else null }
            assertEquals("TRANSIENT", android.replace(new))
            drive.fault = null
            val target = (incarnations - before).single()
            plant(new, target, "p", parents, plain)
            val files = cloud.map { it.id }
            assertEquals("note_conflict", android.replace(new))
            assertEquals(files, cloud.map { it.id })

            // Without the true copy the other one alone is not enough either.
            val copy = cloud.single { incarnationOf(it) == target && "o_planted" !in it.name && !WrappedKeys.looksWrapped(it.bytes) }
            cloud -= copy
            val left = cloud.map { it.id }
            assertEquals("note_conflict", android.replace(new))
            assertEquals(left, cloud.map { it.id })
        }
    }

    @Test fun twoStoresWithOneIdAndDifferentNotesAreNotJoined() {
        val android = android()
        val mac = mac()
        val one = key()
        val two = key()
        drive.onPostBeforeCommit = { mac.create(two) }
        assertEquals("several_stores", android.create(one))
        for (each in listOf(one, two)) assertEquals("several_stores", android.unlock(each))
        val (first, second) = incarnations.partition { runCatching { vaultKey(one, it) }.isSuccess }.let {
            it.first.single() to
                it.second.single()
        }
        plant(one, first, "p", emptyList(), encodeStage1TestNote("macos", 1))
        plant(two, second, "p", emptyList(), encodeStage1TestNote("macos", 2))
        val files = cloud.map { it.id }
        assertEquals("note_conflict", android.replace(key()))
        assertEquals(files, cloud.map { it.id })
    }

    /** The same name and generation, but another wrapped key: a device that holds the vault key must notice. */
    @Test fun aChangedWrapUnderAKnownNameStopsADeviceWithAKey() {
        val android = android()
        val recovery = key()
        android.create(recovery)
        android.leave(100)
        val wrap = cloud[0]
        val incarnation = incarnationOf(wrap)
        val forged = cipher.wrap(
            VaultKey.generate(primitives),
            checkNotNull(RecoveryKey.parse(recovery)),
            "stage2test",
            incarnation,
            objectIdOf(wrap),
            1,
        )
        val damaged = wrap.bytes.copyOf().also { it[it.size - 1] = (it.last().toInt() xor 1).toByte() }
        for (bytes in listOf(forged, damaged)) {
            for (restarts in listOf(false, true)) {
                cloud[0] = SyntheticDrive.Stored(wrap.id, wrap.name, bytes)
                if (restarts) android.restart()
                assertEquals("store_damaged", android.leave(200))
                assertEquals("store_damaged", android.read())
                assertEquals("store_damaged", android.change(key()))
                assertEquals(2, cloud.size)
                cloud[0] = wrap
                assertEquals("none", android.read())
            }
        }
        // The notes are still under the key that this device holds. It keeps that key, so it can repair the store.
        cloud[0] = SyntheticDrive.Stored(wrap.id, wrap.name, forged)
        assertEquals("key_conflict", android.unlock(recovery))
        val new = key()
        assertEquals("rotated:1", android.replace(new))
        assertEquals("sealed_read:android:100", mac().also { it.unlock(new) }.read())
    }

    @Test fun damageIsNeverSkipped() {
        val android = android()
        val key = key()
        android.create(key)
        android.leave(100)
        android.leave(200)
        val note = cloud[1]
        for (index in listOf(0, 5, 6, 20, note.bytes.size / 2, note.bytes.size - 1)) {
            note.bytes[index] = (note.bytes[index].toInt() xor 1).toByte()
            val before = cloud.map { it.id }
            val mac = mac().also { it.unlock(key) }
            if (index != 0) assertEquals("corrupted_object", mac.read(), "byte $index") else assertEquals("key_needed", mac.read())
            assertEquals("corrupted_object", android.replace(key()), "byte $index")
            assertEquals(before, cloud.map { it.id })
            note.bytes[index] = (note.bytes[index].toInt() xor 1).toByte()
        }
        // One sealed object under the name of another is not that object.
        val first = cloud[1]
        val second = cloud[2]
        cloud[2] = SyntheticDrive.Stored(second.id, second.name, first.bytes)
        assertEquals("corrupted_object", mac().also { it.unlock(key) }.read())
        cloud[2] = second
        assertEquals("sealed_read:android:200", mac().also { it.unlock(key) }.read())

        val wrap = cloud.removeAt(0)
        assertEquals("store_damaged", android.leave(1))
        assertEquals("store_damaged", mac().unlock(key))
        cloud += SyntheticDrive.Stored(wrap.id, wrap.name, wrap.bytes.copyOf(50))
        assertEquals("corrupted_object", android.leave(1))
        assertEquals("corrupted_object", mac().unlock(key))
    }

    @Test fun anOldGenerationDoesNotComeBack() {
        val android = android()
        val old = key()
        android.create(old)
        val wrap = cloud.single()
        android.change(key())
        cloud += wrap
        assertEquals("key_refused", mac().unlock(old))
        assertEquals("sealed_left:android:1", android.leave(1))
        cloud.removeAll { it.id != wrap.id }
        assertEquals("store_damaged", android.leave(2))
    }
}
