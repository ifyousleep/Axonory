package com.ifyou.axonory.files

import com.ifyou.axonory.storage.VaultLock
import com.ifyou.axonory.storage.VaultLocks
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

/** SAF has no portable directory lock. Cooperating processes of this installation share private lock files. */
internal class DeviceLocks(private val directory: File) : VaultLocks {
    override fun acquire(key: String): VaultLock? {
        check(directory.mkdirs() || directory.isDirectory)
        val name = MessageDigest.getInstance("SHA-256").digest(key.encodeToByteArray()).toHexString()
        val file = RandomAccessFile(directory.resolve(name), "rw")
        var held = false
        try {
            held = file.channel.tryLock() != null
            if (!held) return null
            return object : VaultLock {
                override fun unlock() {
                    val _ = runCatching { file.close() }
                }
            }
        } finally {
            if (!held) file.close()
        }
    }
}
