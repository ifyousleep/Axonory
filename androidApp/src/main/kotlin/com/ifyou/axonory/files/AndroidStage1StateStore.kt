package com.ifyou.axonory.files

import android.content.Context
import com.ifyou.axonory.Stage1StateLoad
import com.ifyou.axonory.Stage1StateStore
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Atomic app-private file store for the retry state of one synthetic exchange: `ax1p.` objects, or ciphertext in `ax1.`.
 * Stored separately from real vaults, `SBV3`, `AXB1`, and OAuth tokens.
 */
internal class AndroidStage1StateStore(private val file: File) : Stage1StateStore {
    constructor(context: Context, name: String) : this(File(context.filesDir, name))

    override fun load(): Stage1StateLoad {
        if (!file.exists()) return Stage1StateLoad.absent()
        if (!file.isFile) return Stage1StateLoad.failed()
        return try {
            Stage1StateLoad.loaded(file.readText(Charsets.UTF_8))
        } catch (_: IOException) {
            Stage1StateLoad.failed()
        } catch (_: SecurityException) {
            Stage1StateLoad.failed()
        }
    }

    override fun save(serialized: String): Boolean = file.replaceWith(serialized.toByteArray(Charsets.UTF_8))

    override fun clear() {
        file.delete()
        File(file.parentFile, "${file.name}.tmp").delete()
    }
}

/** All or nothing: the old file stays until the new one is on the disk. */
internal fun File.replaceWith(bytes: ByteArray): Boolean {
    if (isDirectory) return false // some systems would put the file in place of an empty folder
    val parent = absoluteFile.parentFile ?: return false
    if (!parent.isDirectory && !parent.mkdirs() && !parent.isDirectory) return false
    val temp = File(parent, "$name.tmp")
    return try {
        FileOutputStream(temp).use { stream ->
            stream.write(bytes)
            stream.flush()
            stream.fd.sync()
        }
        if (!temp.renameTo(this)) {
            temp.delete()
            return false
        }
        isFile
    } catch (_: IOException) {
        temp.delete()
        false
    } catch (_: SecurityException) {
        temp.delete()
        false
    }
}
