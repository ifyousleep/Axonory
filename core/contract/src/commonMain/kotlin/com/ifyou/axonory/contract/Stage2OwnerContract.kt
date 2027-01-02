package com.ifyou.axonory.contract

import com.ifyou.axonory.InMemoryStage1StateStore
import com.ifyou.axonory.Stage1StateStore
import com.ifyou.axonory.Stage2Access
import com.ifyou.axonory.Stage2DriveCoordinator
import com.ifyou.axonory.Stage2KeyUse
import com.ifyou.axonory.SyncKeyRing
import com.ifyou.axonory.crypto.SyncPrimitives
import com.ifyou.axonory.drive.DriveAccessTokenSource
import com.ifyou.axonory.drive.DriveWait

/**
 * The encrypted synthetic exchange through the real writer and the real library of a platform. Two windows with a writer
 * each stand for two devices, and nothing of it may touch the open vault.
 */
object Stage2OwnerContract {
    @Throws(IllegalStateException::class)
    fun verify(primitives: SyncPrimitives, open: () -> Stage1OwnerBench) {
        for ((name, scenario) in scenarios) Scene(name, primitives, open).scenario()
    }

    private val scenarios: Map<String, Scene.() -> Unit> = mapOf(
        "a note goes both ways with one recovery key" to {
            val key = checkNotNull(android.coordinator.nextRecoveryKey(Stage2KeyUse.CREATE))
            android.run.bench.type("правка")
            android.expect("key_ready:memory") { createStore(access, key, it) }
            android.run.same("правка", android.run.draft(), "draft goes first")
            android.expect("sealed_left:android:100") { leaveNote(access, "android", 100, it) }
            mac.expect("key_needed") { readOtherNote(access, "macos", it) }
            mac.expect("key_ready:memory") { unlock(access, key, it) }
            mac.expect("sealed_read:android:100") { readOtherNote(access, "macos", it) }
            mac.expect("sealed_left:macos:200") { leaveNote(access, "macos", 200, it) }
            android.expect("sealed_read:macos:200") { readOtherNote(access, "android", it) }
            android.run.same("альфа", android.run.file(), "the real note stays as it was")
            for (file in drive.filesFor("alice")) {
                val text = file.name + file.bytes.decodeToString()
                android.run.check(file.name.startsWith("ax1.stage2test.") && "synthetic" !in text && key !in text) { "readable cloud" }
            }
        },
        "a failed draft stops an encrypted upload" to {
            android.run.files.refuses = { it.endsWith(".draft") }
            android.run.bench.type("правка")
            android.expect("draft_failed") { createStore(access, newKey(), it) }
            android.run.same(0, drive.requests, "requests")
        },
        "the writer is free while the network runs" to {
            val results = mutableListOf<String>()
            android.coordinator.createStore(access, newKey()) { results += it }
            android.run.bench.work()
            android.run.bench.show()
            android.run.check(!android.run.desk.busy && android.coordinator.busy && results.isEmpty()) { "detached" }
            android.run.bench.type("правка")
            android.coordinator.deleteStore(access) { results += it }
            android.run.settle()
            android.run.same(listOf("busy", "key_ready:memory"), results, "results")
            android.run.same("правка", android.run.draft(), "typing goes on")
        },
        "a lost reply goes on with the same ciphertext after a restart" to {
            val key = newKey()
            android.expect("key_ready:memory") { createStore(access, key, it) }
            drive.loseNextPostAndRead = true
            android.expect("TRANSIENT") { leaveNote(access, "android", 100, it) }
            val sealed = drive.filesFor("alice").last().bytes
            val restarted = Device(android.store)
            restarted.expect("key_needed") { leaveNote(access, "android", 999, it) }
            restarted.expect("key_ready:memory") { unlock(access, key, it) }
            restarted.expect("sealed_left:android:100") { leaveNote(access, "android", 999, it) }
            restarted.run.same(2, drive.filesFor("alice").size, "objects")
            restarted.run.check(drive.filesFor("alice").last().bytes.contentEquals(sealed)) { "other bytes" }
        },
        "a changed and a replaced key lock the old ones out" to {
            val first = newKey()
            android.expect("key_ready:memory") { createStore(access, first, it) }
            android.expect("sealed_left:android:100") { leaveNote(access, "android", 100, it) }
            val second = newKey()
            android.expect("key_changed") { changeRecoveryKey(access, second, it) }
            mac.expect("key_refused") { unlock(access, first, it) }
            mac.expect("key_ready:memory") { unlock(access, second, it) }
            val third = newKey()
            mac.expect("rotated:1") { replaceKeys(access, third, it) }
            android.expect("key_needed") { leaveNote(access, "android", 200, it) }
            android.expect("key_refused") { unlock(access, second, it) }
            android.expect("key_ready:memory") { unlock(access, third, it) }
            mac.expect("sealed_read:android:100") { readOtherNote(access, "macos", it) }
        },
        "a sign-out forgets the key" to {
            android.expect("key_ready:memory") { createStore(access, newKey(), it) }
            android.ring.forget()
            android.expect("key_needed") { leaveNote(access, "android", 1, it) }
        },
    )

    private class Scene(private val name: String, private val primitives: SyncPrimitives, private val open: () -> Stage1OwnerBench) {
        val drive = SyntheticDrive("ax1.")
        val access = Stage2Access.through(drive, "client", "perm-1", DriveAccessTokenSource { "alice" }, DriveWait { _, _ -> })
        val android = Device()
        val mac = Device()

        fun newKey() = checkNotNull(SyncKeyRing(primitives, cache = null).nextRecoveryKey(Stage2KeyUse.CREATE))

        inner class Device(val store: Stage1StateStore = InMemoryStage1StateStore()) {
            val run = ContractRun(open(), open, name)
            val ring = SyncKeyRing(primitives, cache = null)
            val coordinator = Stage2DriveCoordinator(run.bench.owner, store, ring)

            /** A longer operation has more steps than one settling of the window runs. */
            fun expect(result: String, start: Stage2DriveCoordinator.((String) -> Unit) -> Unit) {
                val results = mutableListOf<String>()
                coordinator.start { results += it }
                repeat(8) { if (results.isEmpty()) run.settle() }
                run.same(listOf(result), results, "result")
                run.check(!coordinator.busy) { "the operation must end" }
            }
        }
    }
}
