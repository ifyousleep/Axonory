package com.ifyou.axonory

import com.ifyou.axonory.contract.SyntheticDrive
import com.ifyou.axonory.contract.SyntheticFault
import com.ifyou.axonory.crypto.RecoveryKey
import com.ifyou.axonory.crypto.SyncPrimitives
import com.ifyou.axonory.crypto.TinkPrimitives
import com.ifyou.axonory.drive.DriveAccessTokenSource
import com.ifyou.axonory.drive.DriveWait
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val STORE = "ax1.stage2test."

class Stage2DriveCoordinatorTest {
    private val drive = SyntheticDrive("ax1.")
    private val primitives = TinkPrimitives()
    private val cloud get() = drive.filesFor("alice")
    private val incarnations get() = cloud.filter { it.name.startsWith(STORE) }.map { it.name.split('.')[2] }.toSet()

    /** What hardware would keep encrypted. Here it only has to come back. */
    private class Cache : SyncKeyCache {
        var bytes: ByteArray? = null
        var locked = false
        var refuses = false
        override fun load() = when {
            locked -> SyncKeyCacheLoad(SyncKeyCacheState.LOCKED)
            else -> bytes?.let { SyncKeyCacheLoad(SyncKeyCacheState.PRESENT, it.copyOf()) } ?: SyncKeyCacheLoad(SyncKeyCacheState.ABSENT)
        }

        override fun save(bytes: ByteArray): Boolean {
            if (refuses) return false
            this.bytes = bytes.copyOf()
            return true
        }

        override fun clear() {
            bytes = null
        }
    }

    private inner class Device(
        val platform: String,
        val cache: Cache? = null,
        val token: String = "alice",
        private val library: SyncPrimitives = primitives,
    ) {
        val owner = ManualStage1Owner()
        val state = FailingStage1StateStore()
        val account = if (token == "bob") "perm-2" else "perm-1"
        val access = Stage2Access.through(drive, "client", account, DriveAccessTokenSource { token }, DriveWait { _, _ -> })
        lateinit var ring: SyncKeyRing
        lateinit var coordinator: Stage2DriveCoordinator

        init {
            restart()
        }

        /** The memory of the process is gone. The cache and the saved ciphertext are not. */
        fun restart() {
            ring = SyncKeyRing(library, cache)
            coordinator = Stage2DriveCoordinator(owner, state, ring)
        }

        fun run(start: Stage2DriveCoordinator.((String) -> Unit) -> Unit): String {
            val results = mutableListOf<String>()
            coordinator.start { results += it }
            owner.drain()
            assertFalse(coordinator.busy)
            return results.single()
        }

        fun create(key: String) = run { createStore(access, key, it) }
        fun unlock(key: String) = run { unlock(access, key, it) }
        fun change(key: String) = run { changeRecoveryKey(access, key, it) }
        fun replace(key: String) = run { replaceKeys(access, key, it) }
        fun leave(at: Long) = run { leaveNote(access, platform, at, it) }
        fun read() = run { readOtherNote(access, platform, it) }
        fun delete() = run { deleteStore(access, it) }
    }

    private fun key() = RecoveryKey.generate(primitives).reveal()
    private fun android() = Device("android", Cache())
    private fun mac() = Device("macos")

    @Test fun oneRecoveryKeyOpensTheStoreOnBothDevices() {
        val android = android()
        val mac = mac()
        assertEquals("no_store", android.leave(1))
        assertEquals("no_store", mac.unlock(key()))
        val key = assertNotNull(android.coordinator.nextRecoveryKey(Stage2KeyUse.CREATE))
        assertEquals("key_ready:cached", android.create(key))
        assertEquals("none", android.read())
        assertEquals("sealed_left:android:100", android.leave(100))
        assertEquals("key_needed", mac.read())
        assertEquals("key_ready:memory", mac.unlock(key.lowercase().replace("-", " ")))
        assertEquals("sealed_read:android:100", mac.read())
        assertEquals("sealed_left:macos:200", mac.leave(200))
        assertEquals("sealed_read:macos:200", android.read())

        mac.restart()
        assertEquals("key_needed", mac.leave(300))
        android.restart()
        assertEquals("sealed_read:macos:200", android.read())
        assertEquals(3, cloud.size)
        assertEquals("sealed_deleted:3", mac.delete())
        assertEquals("no_store", android.read())
    }

    @Test fun theCloudAndTheStateFileHoldOnlyCiphertext() {
        val android = android()
        val key = key()
        android.create(key)
        drive.fault = { if (it.method == "POST") SyntheticFault.LOST_REQUEST else null }
        assertNotEquals("sealed_left:android:100", android.leave(100))
        val state = assertNotNull(android.state.stored)
        drive.fault = null
        android.leave(100)
        val keyBytes = assertNotNull(android.cache?.bytes)
        val vaultKey = keyBytes.copyOfRange(keyBytes.size - 2 - 38 - 32, keyBytes.size - 2 - 38)
        for (file in cloud) {
            assertTrue(file.name.startsWith(STORE))
            assertEquals("AXS1", file.bytes.decodeToString(0, 4))
            val text = file.bytes.decodeToString()
            for (secret in listOf("synthetic", "STAGE1", "platform", key, key.replace("-", ""))) assertFalse(secret in text + file.name)
            assertFalse(file.bytes.toList().windowed(16).any { it == vaultKey.toList().take(16) })
        }
        for (secret in listOf("synthetic", "73796e746865746963", key, vaultKey.toHexString())) assertFalse(secret in state)
    }

    @Test fun refusesOtherKeys() {
        val android = android()
        val key = key()
        android.create(key)
        val mac = mac()
        val typo = key.dropLast(1) + if (key.last() == '0') '1' else '0'
        val before = drive.requests
        assertEquals("key_typo", mac.unlock(typo))
        assertEquals("key_typo", mac.unlock("correct horse battery staple"))
        assertEquals(before, drive.requests)
        assertEquals("key_refused", mac.unlock(key()))
        assertEquals("key_needed", mac.leave(1))
        assertEquals("key_exists", mac.create(key()))
        assertEquals("key_needed", mac.change(key()))
        assertEquals("key_needed", mac.replace(key()))
        assertEquals(
            "signed_out",
            Stage2DriveCoordinator(mac.owner, mac.state, mac.ring).run {
                var r = ""
                leaveNote(signedOut(), "macos", 1) {
                    r =
                        it
                }
                r
            },
        )
        assertEquals(1, cloud.size)
        // Creating once more with the key of the store only opens it.
        assertEquals("key_ready:memory", mac.create(key))
    }

    private fun signedOut() = Stage2Access.through(drive, "client", "", DriveAccessTokenSource { "alice" }, DriveWait { _, _ -> })

    @Test fun aNewKeyStaysTheSameUntilItIsUsed() {
        val android = android()
        val create = android.ring.nextRecoveryKey(Stage2KeyUse.CREATE)
        assertEquals(create, android.ring.nextRecoveryKey(Stage2KeyUse.CREATE))
        assertNotEquals(create, android.ring.nextRecoveryKey(Stage2KeyUse.CHANGE))
        android.create(assertNotNull(create))
        assertNotEquals(create, android.ring.nextRecoveryKey(Stage2KeyUse.CREATE))
        val change = android.ring.nextRecoveryKey(Stage2KeyUse.CHANGE)
        android.ring.forget()
        assertNotEquals(change, android.ring.nextRecoveryKey(Stage2KeyUse.CHANGE))
    }

    @Test fun accountsNeverMix() {
        val key = key()
        val alice = android()
        alice.create(key)
        val bob = Device("macos", Cache(), token = "bob")
        assertEquals("no_store", bob.unlock(key))
        assertEquals("key_ready:cached", bob.create(key()))
        assertEquals("key_refused", bob.unlock(key))
        // One ring, another account: neither its memory nor its cache may serve it.
        val coordinator = Stage2DriveCoordinator(alice.owner, alice.state, bob.ring)
        var result = ""
        coordinator.readOtherNote(alice.access, "macos") { result = it }
        alice.owner.drain()
        assertEquals("key_needed", result)
    }

    @Test fun aLostReplyNeverMakesASecondObject() {
        val android = android()
        val key = key()
        drive.loseNextPostAndRead = true
        assertEquals("TRANSIENT", android.create(key))
        assertTrue(android.coordinator.hasPendingPublication("perm-1"))
        android.restart()
        assertEquals("key_ready:cached", android.create(key))
        assertEquals(1, cloud.size)

        drive.loseNextPostAndRead = true
        assertEquals("TRANSIENT", android.leave(100))
        val sealed = cloud.last().bytes
        val ids = drive.generateIdCalls
        android.restart()
        assertEquals("sealed_left:android:100", android.leave(999))
        assertEquals(ids, drive.generateIdCalls)
        assertEquals(2, cloud.size)
        assertTrue(sealed.contentEquals(cloud.last().bytes))
        assertFalse(android.coordinator.hasPendingPublication("perm-1"))
    }

    @Test fun aLaggingListDoesNotMakeASecondStore() {
        drive.hideListing = true
        val android = android()
        val key = key()
        assertEquals("key_ready:cached", android.create(key))
        drive.hideListing = false
        assertEquals(1, cloud.size)
        assertEquals("key_ready:memory", mac().unlock(key))
    }

    @Test fun nothingIsUploadedBeforeItIsSaved() {
        val android = android()
        android.state.failSave = true
        assertEquals("storage_failed", android.create(key()))
        assertEquals(0, drive.uploads)
        android.state.failSave = false
        val key = key()
        android.create(key)

        // The upload is confirmed, and only then the state cannot be saved. The retry must find the same object.
        drive.onPostBeforeCommit = { android.state.failSave = true }
        assertEquals("storage_failed", android.leave(100))
        assertTrue(android.coordinator.hasPendingPublication("perm-1"))
        android.state.failSave = false
        assertEquals("sealed_left:android:100", android.leave(200))
        assertEquals(2, cloud.size)
    }

    @Test fun aDamagedStateFileStops() {
        val android = android()
        android.create(key())
        val entry = """{"provider":"p","account":"perm-1","vault":"stage2test","incarnation":"i"}"""
        for (bad in listOf("{", """{"v":2,"entries":[]}""", """{"v":1,"entries":[$entry]}""", """{"v":1,"entries":[{}]}""")) {
            android.state.stored = bad
            android.restart()
            assertEquals("corrupted_state", android.leave(1))
            assertEquals(bad, android.state.stored)
        }
    }

    @Test fun aChangedRecoveryKeyKeepsTheNotesAndLocksTheOldKeyOut() {
        val android = android()
        val mac = mac()
        val old = key()
        val new = key()
        android.create(old)
        mac.unlock(old)
        android.leave(100)
        val note = cloud.last().bytes
        assertEquals("key_changed", android.change(new))
        assertEquals(2, cloud.size)
        assertTrue(cloud.any { it.bytes.contentEquals(note) })
        assertEquals("sealed_left:android:200", android.leave(200))
        assertEquals("key_needed", mac.read())
        assertEquals("key_refused", mac.unlock(old))
        assertEquals("key_ready:memory", mac.unlock(new))
        assertEquals("sealed_read:android:200", mac.read())
    }

    @Test fun theOldWrapGoesOnlyAfterTheNewOneIsThere() {
        val android = android()
        val old = key()
        val new = key()
        android.create(old)
        android.leave(100)
        drive.fault = { if (it.method == "POST") SyntheticFault.LOST_REQUEST else null }
        assertNotEquals("key_changed", android.change(new))
        drive.fault = null
        assertEquals("key_ready:memory", mac().unlock(old))
        // The change never happened. Its wrap must not go out with the next note.
        assertEquals("sealed_left:android:200", android.leave(200))
        assertEquals("key_refused", mac().unlock(new))

        drive.fault = { if (it.method == "DELETE") SyntheticFault.LOST_REQUEST else null }
        assertEquals("old_key_left", android.change(new))
        drive.fault = null
        assertEquals(4, cloud.size)
        assertEquals("key_refused", mac().unlock(old))
        assertEquals("key_ready:memory", mac().unlock(new))
        assertEquals(3, cloud.size)
    }

    @Test fun twoChangesAtOnceStopBothUntilTheKeysAreReplaced() {
        val android = android()
        val mac = mac()
        val first = key()
        android.create(first)
        android.leave(100)
        mac.unlock(first)
        val one = key()
        val two = key()
        // The Mac has read the store before Android's change arrives.
        drive.onPostBeforeCommit = { assertEquals("key_changed", android.change(one)) }
        assertEquals("key_needed", mac.change(two))
        for (key in listOf(first, one, two)) assertEquals("key_refused", mac().unlock(key))
        assertEquals("key_needed", android.leave(200))
        // The device still has the vault key, so nothing is lost.
        val repaired = key()
        assertEquals("rotated:1", android.replace(repaired))
        assertEquals("key_ready:memory", mac.unlock(repaired))
        assertEquals("sealed_read:android:100", mac.read())
    }

    @Test fun replacedKeysLeaveNothingUnderTheOldOnes() {
        val android = android()
        val mac = mac()
        val old = key()
        val new = key()
        android.create(old)
        mac.unlock(old)
        android.leave(100)
        mac.leave(200)
        val before = incarnations.single()
        val oldFiles = cloud.map { it.id }
        assertEquals("rotated:2", android.replace(new))
        assertNotEquals(before, incarnations.single())
        assertTrue(cloud.none { it.id in oldFiles })
        assertEquals(3, cloud.size)
        assertEquals("sealed_read:macos:200", android.read())
        assertEquals("key_needed", mac.read())
        assertEquals("key_refused", mac.unlock(old))
        assertEquals("key_ready:memory", mac.unlock(new))
        assertEquals("sealed_read:android:100", mac.read())
        assertEquals("key_in_use", android.replace(new))
    }

    /** Cuts the connection at every request in turn, before and after it takes effect, and then goes on with the same key. */
    private fun interrupted(
        prepare: (Device, String) -> Unit,
        operation: (Device, String) -> String,
        finished: (String) -> Boolean,
        verify: (old: String, new: String) -> Unit,
    ) {
        for (fault in SyntheticFault.entries) {
            for (restarts in listOf(false, true)) {
                var at = 0
                while (true) {
                    cloud.clear()
                    val device = android()
                    val old = key()
                    val new = key()
                    prepare(device, old)
                    var left = at++
                    drive.fault = { if (left-- <= 0) fault else null }
                    val first = operation(device, new)
                    val cut = left < 0
                    drive.fault = null
                    // Whatever happened, one of the two keys opens the notes that are there.
                    if (cloud.isNotEmpty() && cut) {
                        val opened = listOf(old, new).map { mac().unlock(it) }
                        assertTrue(opened.any { it.startsWith("key_ready") || it == "several_stores" }, "$fault at $at: $opened")
                    }
                    if (restarts) device.restart()
                    val result = if (finished(first)) first else operation(device, new)
                    assertTrue(finished(result) || result == "key_in_use", "$fault at $at: $first, then $result")
                    verify(old, new)
                    if (!cut) break
                    check(at < 500)
                }
                assertTrue(at > 5)
            }
        }
    }

    @Test fun creationSurvivesAnyInterruption() = interrupted(
        prepare = { _, _ -> },
        operation = { device, new -> device.create(new) },
        finished = { it.startsWith("key_ready") },
        verify = { _, new ->
            assertEquals(1, cloud.size)
            assertEquals("key_ready:memory", mac().unlock(new))
        },
    )

    @Test fun aNoteSurvivesAnyInterruption() = interrupted(
        prepare = { device, old -> device.create(old) },
        operation = { device, _ -> device.leave(100) },
        finished = { it == "sealed_left:android:100" },
        verify = { old, _ ->
            assertEquals(2, cloud.size)
            assertEquals("sealed_read:android:100", mac().also { it.unlock(old) }.read())
        },
    )

    @Test fun aChangeSurvivesAnyInterruption() = interrupted(
        prepare = { device, old ->
            device.create(old)
            device.leave(100)
        },
        operation = { device, new -> device.change(new) },
        finished = { it == "key_changed" || it == "old_key_left" },
        verify = { old, new ->
            assertEquals("key_refused", mac().unlock(old))
            assertEquals("sealed_read:android:100", mac().also { assertEquals("key_ready:memory", it.unlock(new)) }.read())
            assertEquals(2, cloud.size)
        },
    )

    @Test fun aReplacementSurvivesAnyInterruption() = interrupted(
        prepare = { device, old ->
            device.create(old)
            device.leave(100)
            device.leave(200)
        },
        operation = { device, new -> device.replace(new) },
        finished = { it == "rotated:2" },
        verify = { old, new ->
            assertEquals("key_refused", mac().unlock(old))
            assertEquals("sealed_read:android:200", mac().also { assertEquals("key_ready:memory", it.unlock(new)) }.read())
            assertEquals(3, cloud.size)
            assertEquals(1, incarnations.size)
        },
    )

    @Test fun anUnsentNoteGoesAlongWithReplacedKeys() {
        val android = android()
        android.create(key())
        drive.fault = { if (it.method == "POST") SyntheticFault.LOST_REQUEST else null }
        android.leave(100)
        drive.fault = null
        val new = key()
        assertEquals("rotated:1", android.replace(new))
        assertEquals("sealed_read:android:100", mac().also { it.unlock(new) }.read())
    }

    @Test fun anUnsentNoteOfAReplacedStoreIsReportedOnce() {
        val android = android()
        val mac = mac()
        val old = key()
        val new = key()
        android.create(old)
        mac.unlock(old)
        drive.fault = { if (it.method == "POST") SyntheticFault.LOST_REQUEST else null }
        mac.leave(100)
        drive.fault = null
        android.replace(new)
        mac.unlock(new)
        assertEquals("pending_stale", mac.leave(200))
        assertEquals("sealed_left:macos:200", mac.leave(200))
        assertEquals(1, incarnations.size)
    }

    @Test fun aNoteThatArrivesDuringTheReplacementIsNotLost() {
        val android = android()
        val mac = mac()
        val old = key()
        val new = key()
        android.create(old)
        mac.unlock(old)
        android.leave(100)
        var uploads = 0
        drive.fault = { request ->
            // The second upload of the replacement is the copy of the note.
            if (request.method == "POST" && ++uploads == 1) assertEquals("sealed_left:macos:300", mac.leave(300))
            null
        }
        assertEquals("rotated:2", android.replace(new))
        drive.fault = null
        assertEquals("sealed_read:macos:300", android.read())
    }

    @Test fun twoStoresStopUntilOneDeviceJoinsThem() {
        val android = android()
        val mac = mac()
        val one = key()
        val two = key()
        drive.onPostBeforeCommit = { assertEquals("key_ready:memory", mac.create(two)) }
        assertEquals("several_stores", android.create(one))
        assertEquals("several_stores", mac.leave(1))
        assertEquals("key_refused", mac().unlock(key()))
        assertEquals("several_stores", android.unlock(one))
        // Only one of the two keys is not enough to throw anything away.
        assertEquals("several_stores", android.replace(key()))
        assertEquals("several_stores", android.unlock(two))
        val joined = key()
        assertEquals("rotated:0", android.replace(joined))
        assertEquals("key_ready:memory", mac.unlock(joined))
        assertEquals("sealed_left:macos:5", mac.leave(5))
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

    @Test fun theCacheAsksOnlyWhenItHasTo() {
        val cache = Cache()
        val android = Device("android", cache)
        val key = key()
        android.create(key)
        android.restart()
        cache.locked = true
        assertEquals("device_locked", android.leave(1))
        cache.locked = false
        assertEquals("sealed_left:android:1", android.leave(1))

        cache.bytes = ByteArray(10)
        android.restart()
        assertEquals("key_needed", android.leave(2))
        cache.refuses = true
        assertEquals("key_ready:memory", android.unlock(key))
        assertNull(cache.bytes)
        assertEquals("sealed_left:android:2", android.leave(2))
        android.restart()
        assertEquals("key_needed", android.leave(3))
    }

    @Test fun signOutForgetsEvenInTheMiddle() {
        val cache = Cache()
        val android = Device("android", cache)
        val key = key()
        android.create(key)
        android.ring.forget()
        assertNull(cache.bytes)
        assertEquals("key_needed", android.leave(1))

        // The key has just been read back from the cloud, and the person signs out before it is kept.
        val results = mutableListOf<String>()
        drive.fault = {
            android.ring.forget()
            null
        }
        android.coordinator.unlock(android.access, key) { results += it }
        android.owner.drain()
        drive.fault = null
        assertEquals(listOf("signed_out"), results)
        assertNull(cache.bytes)
        assertEquals("key_needed", android.leave(1))
    }

    @Test fun aKeyThatIsBeingSavedDuringSignOutIsRemoved() {
        lateinit var ring: SyncKeyRing
        val cache = object : SyncKeyCache {
            var bytes: ByteArray? = null
            override fun load() = SyncKeyCacheLoad(SyncKeyCacheState.ABSENT)
            override fun save(bytes: ByteArray): Boolean {
                ring.forget()
                this.bytes = bytes.copyOf()
                return true
            }

            override fun clear() {
                bytes = null
            }
        }
        ring = SyncKeyRing(primitives, cache)
        val android = Device("android")
        val coordinator = Stage2DriveCoordinator(android.owner, android.state, ring)
        var result = ""
        coordinator.createStore(android.access, key()) { result = it }
        android.owner.drain()
        assertEquals("signed_out", result)
        assertNull(cache.bytes)
    }

    @Test fun deletesOnlyItsOwnObjects() {
        drive.seed("x1", "ax1p.stage2test.plain.note", byteArrayOf(1), "alice")
        drive.seed("x2", "ax1.stage1test.plain.note", byteArrayOf(2), "alice")
        drive.seed("x3", "ax1.stage2tests.i.note", byteArrayOf(3), "alice")
        drive.forbiddenIds += listOf("x1", "x2", "x3")
        val android = android()
        android.create(key())
        android.leave(1)
        assertEquals("sealed_deleted:2", android.delete())
        assertEquals(listOf("x1", "x2", "x3"), cloud.map { it.id })
        assertNull(android.cache?.bytes)
        assertEquals("no_store", android.leave(1))
        assertEquals("key_ready:cached", android.create(key()))
    }

    @Test fun expiredAccessAndABrokenLibraryAreNamed() {
        val android = android()
        val key = key()
        android.create(key)
        drive.expiredTokens += "alice"
        assertEquals("authorization", android.leave(1))
        drive.expiredTokens.clear()
        val broken = Device(
            "android",
            library = object : SyncPrimitives by primitives {
                override fun randomBytes(size: Int): ByteArray? = null
                override fun seal(key: ByteArray, plain: ByteArray, associated: ByteArray): ByteArray? = null
            },
        )
        assertNull(broken.coordinator.nextRecoveryKey(Stage2KeyUse.CREATE))
        assertEquals("key_ready:memory", broken.unlock(key))
        assertEquals("crypto_failed", broken.leave(1))
        assertEquals(1, cloud.size)
    }
}
