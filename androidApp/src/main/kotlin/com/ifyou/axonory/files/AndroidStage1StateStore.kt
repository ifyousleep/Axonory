package com.ifyou.axonory.files

import android.content.Context
import com.ifyou.axonory.Stage1StateLoad
import com.ifyou.axonory.Stage1StateStore
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Atomic app-private file store for Stage 1 synthetic `ax1p.` retry state only.
 * Stored separately from real vaults, `SBV3`, `AXB1`, and OAuth tokens.
 */
internal class AndroidStage1StateStore(private val file: File) : Stage1StateStore {
    constructor(context: Context) : this(File(context.filesDir, FILE_NAME))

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

    override fun save(serialized: String): Boolean {
        val parent = file.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            if (!parent.isDirectory) return false
        }
        val temp = File(parent ?: file.absoluteFile.parentFile, "${file.name}.tmp")
        val bytes = serialized.toByteArray(Charsets.UTF_8)
        return try {
            FileOutputStream(temp).use { stream ->
                stream.write(bytes)
                stream.flush()
                stream.fd.sync()
            }
            if (!temp.renameTo(file)) {
                temp.delete()
                return false
            }
            file.isFile
        } catch (_: IOException) {
            temp.delete()
            false
        } catch (_: SecurityException) {
            temp.delete()
            false
        }
    }

    override fun clear() {
        file.delete()
        File(file.parentFile, "${file.name}.tmp").delete()
    }

    private companion object {
        const val FILE_NAME = "stage1-drive-state.json"
    }
}
