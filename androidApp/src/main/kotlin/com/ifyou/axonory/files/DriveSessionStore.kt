package com.ifyou.axonory.files

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Remembers which Drive account to restore after the process ends. The file exists only while the person wants
 * that, and holds nothing but the stable Drive permission ID: no token, email or name.
 */
internal class DriveSessionStore(private val file: File) {
    constructor(context: Context) : this(File(context.noBackupFilesDir, "drive-session"))

    /** Null when nothing is remembered, and also when the file is unreadable: then the person signs in again. */
    fun load(): String? = try {
        if (file.isFile) file.readText().takeIf(ACCOUNT::matches) else null
    } catch (_: IOException) {
        null
    }

    fun save(account: String): Boolean {
        if (!ACCOUNT.matches(account)) return false
        val temp = File(file.path + ".tmp")
        return try {
            write(temp, account)
            temp.renameTo(file).also { renamed -> if (!renamed) temp.delete() }
        } catch (_: IOException) {
            temp.delete()
            false
        }
    }

    /** False when the account may still be remembered. The file is emptied first, because a deletion alone may not survive a power loss. */
    fun clear(): Boolean {
        if (!file.exists()) return true
        val emptied = try {
            write(file, "")
            true
        } catch (_: IOException) {
            false
        }
        return file.delete() || emptied
    }

    private fun write(target: File, text: String) = FileOutputStream(target).use { stream ->
        stream.write(text.toByteArray())
        stream.fd.sync()
    }

    private companion object {
        val ACCOUNT = Regex("[A-Za-z0-9_-]{1,128}")
    }
}
