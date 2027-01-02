package com.ifyou.axonory.files

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** The account to restore, and the consent screen that may still answer. Either may be missing. */
internal data class DriveSaved(val account: String? = null, val request: String? = null)

/**
 * Remembers which Drive account to restore after the process ends, and which consent request is open. The file exists
 * only while there is one of them, and holds nothing but the stable Drive permission ID and a random one-time request ID:
 * no token, email or name.
 *
 * When the file can be neither emptied nor deleted, [marker] in another folder says that the person signed out. While it
 * is there the file counts as empty. Only a newly written file removes it.
 */
internal class DriveSessionStore(private val file: File, private val marker: File) {
    constructor(context: Context) : this(File(context.noBackupFilesDir, "drive-session"), File(context.filesDir, "drive-signed-out"))

    private val temp = File(file.path + ".tmp")

    /** Empty also when the file is unreadable: then the person signs in again. */
    fun load(): DriveSaved {
        if (marker.exists()) {
            clear()
            return DriveSaved()
        }
        val lines = try {
            if (file.isFile) file.readText().split('\n') else return DriveSaved()
        } catch (_: IOException) {
            return DriveSaved()
        }
        if (lines.size != 2 || lines.any { it.isNotEmpty() && !ID.matches(it) }) return DriveSaved()
        return DriveSaved(lines[0].ifEmpty { null }, lines[1].ifEmpty { null })
    }

    /** False when a later process will not see [saved]. */
    fun save(saved: DriveSaved): Boolean {
        if (saved == DriveSaved()) return clear()
        if (listOfNotNull(saved.account, saved.request).any { !ID.matches(it) }) return false
        // The marker goes last: until then the old file, and after it the new one, is never taken for the other.
        return write(temp, "${saved.account.orEmpty()}\n${saved.request.orEmpty()}") && temp.renameTo(file) && removed(marker)
    }

    /**
     * False when a later process may still restore the account, so the sign-out is not confirmed. The file is emptied
     * first, because a deletion alone may not survive a power loss.
     */
    fun clear(): Boolean {
        temp.delete()
        val emptied = file.exists() && write(file, "")
        if (removed(file) || emptied) {
            marker.delete()
            return true
        }
        return marker.exists() || write(marker, "")
    }

    private fun removed(target: File): Boolean = target.delete() || !target.exists()

    private fun write(target: File, text: String): Boolean = try {
        FileOutputStream(target).use { stream ->
            stream.write(text.toByteArray())
            stream.fd.sync()
        }
        true
    } catch (_: IOException) {
        false
    }

    private companion object {
        val ID = Regex("[A-Za-z0-9_-]{1,128}")
    }
}
