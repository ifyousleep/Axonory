package com.ifyou.axonory

import com.ifyou.axonory.contract.SyntheticDrive
import com.ifyou.axonory.crypto.EnvelopeHeader
import com.ifyou.axonory.crypto.RecoveryKey
import com.ifyou.axonory.crypto.SyncCipher
import com.ifyou.axonory.crypto.SyncPrimitives
import com.ifyou.axonory.crypto.TinkPrimitives
import com.ifyou.axonory.crypto.VaultKey
import com.ifyou.axonory.drive.DriveAccessTokenSource
import com.ifyou.axonory.drive.DriveWait
import kotlin.test.assertFalse

internal const val STORE = "ax1.stage2test."

/** Devices around one synthetic Drive, and the means to change what lies there. */
open class Stage2Bench {
    protected val drive = SyntheticDrive("ax1.")
    protected val primitives = TinkPrimitives()
    protected val cloud get() = drive.filesFor("alice")
    protected val incarnations get() = cloud.filter { it.name.startsWith(STORE) }.map { it.name.split('.')[2] }.toSet()

    /** What hardware would keep encrypted. Here it only has to come back. */
    protected class Cache : SyncKeyCache {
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

    protected inner class Device(
        val platform: String,
        val cache: Cache? = null,
        val token: String = "alice",
        private val library: SyncPrimitives = primitives,
    ) {
        internal val owner = ManualStage1Owner()
        internal val state = FailingStage1StateStore()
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

    protected fun key() = RecoveryKey.generate(primitives).reveal()
    protected fun android() = Device("android", Cache())
    protected fun mac() = Device("macos")

    protected val cipher = SyncCipher(primitives)

    protected fun incarnationOf(file: SyntheticDrive.Stored) = file.name.split('.')[2]

    protected fun objectIdOf(file: SyntheticDrive.Stored) = file.name.split('.')[3]

    /** The vault key as a device with the recovery key has it. */
    protected fun vaultKey(recovery: String, incarnation: String): VaultKey = cloud.filter { incarnationOf(it) == incarnation }
        .firstNotNullOf { file ->
            runCatching {
                cipher.unwrap(checkNotNull(RecoveryKey.parse(recovery)), "stage2test", incarnation, objectIdOf(file), file.bytes)
            }.getOrNull()
        }

    /** Seals a note as a device would, with a publication ID and contents that the test chooses. */
    protected fun plant(recovery: String, incarnation: String, publication: String, parents: List<String>, plain: ByteArray) {
        val id = "o_planted${cloud.size}"
        val sealed = cipher.seal(
            vaultKey(recovery, incarnation),
            EnvelopeHeader("stage2test", incarnation, id, publication, parents),
            plain,
        )
        cloud += SyntheticDrive.Stored("file-$id", "$STORE$incarnation.$id", sealed)
    }
}
