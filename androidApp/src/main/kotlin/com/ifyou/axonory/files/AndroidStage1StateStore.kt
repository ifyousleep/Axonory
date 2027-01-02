package com.ifyou.axonory.files

import android.content.Context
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

    override fun load(): String? = try {
        file.takeIf { it.isFile }?.readText(Charsets.UTF_8)
    } catch (_: IOException) {
        null
    }

    override fun save(serialized: String) {
        val parent = file.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        val temp = File(parent ?: file.absoluteFile.parentFile, "${file.name}.tmp")
        val bytes = serialized.toByteArray(Charsets.UTF_8)
        FileOutputStream(temp).use { stream ->
            stream.write(bytes)
            stream.flush()
            stream.fd.sync()
        }
        if (!temp.renameTo(file)) {
            file.writeBytes(bytes)
            temp.delete()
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
