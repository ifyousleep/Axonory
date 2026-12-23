package dev.secondbrain.prototype

import android.content.Context
import dev.secondbrain.vault.*
import java.io.File
import java.nio.charset.CharacterCodingException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

data class Entry(val file: File, val hasDraft: Boolean)

fun demoFiles(context: Context): List<Entry> {
    val root = File(context.filesDir, "Demo")
    if (!root.exists()) {
        val staging = Files.createTempDirectory(context.filesDir.toPath(), "seed").toFile()
        try {
            for (name in requireNotNull(context.assets.list("")).filter { it.endsWith(".md") }) {
                context.assets.open(name).use { input ->
                    staging.resolve(name).outputStream().use { input.copyTo(it) }
                }
            }
            Files.move(staging.toPath(), root.toPath(), ATOMIC_MOVE)
        } finally {
            staging.deleteRecursively()
        }
    }
    check(Files.isDirectory(root.toPath(), NOFOLLOW_LINKS))
    return checkNotNull(root.listFiles()).filter {
        (it.name.endsWith(".md") || it.name.endsWith(".md.draft")) && it.isFile && !Files.isSymbolicLink(it.toPath())
    }.map { it.resolveSibling(it.name.removeSuffix(".draft")) }.distinct().sortedBy { it.name }
        .map { Entry(it, DemoFile(it).checkpoint.exists()) }
}

class DemoFile(private val file: File) : NoteFile {
    fun read(): String {
        check(Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS))
        return file.readBytes().decodeToString(throwOnInvalidSequence = true)
    }

    val checkpoint = file.resolveSibling(file.name + ".draft")

    private fun diskText(): String? = try {
        if (file.exists()) read() else null
    } catch (_: CharacterCodingException) {
        // Never decode with replacement characters or overwrite a non-UTF-8 original.
        null
    }

    fun open(): EditingSession {
        val data = try {
            if (checkpoint.exists()) DemoFile(checkpoint).read() else null
        } catch (_: CharacterCodingException) {
            "" // Invalid SB1 header, preserve the bytes unchanged.
        }
        val session = checkNotNull(Recovery.open(diskText(), data))
        when {
            session.damagedDraft -> {
                val backup = checkpoint.resolveSibling("${checkpoint.name}.${java.util.UUID.randomUUID()}.invalid")
                Files.move(checkpoint.toPath(), backup.toPath())
            }
            data != null && !session.conflict && !session.recovered -> persist(null)
        }
        return session
    }

    fun persist(data: String?) {
        val path = checkpoint.toPath()
        check(Files.notExists(path, NOFOLLOW_LINKS) || Files.isRegularFile(path, NOFOLLOW_LINKS))
        if (data == null) Files.deleteIfExists(path)
        else stage(data) { Files.move(it, path, ATOMIC_MOVE, REPLACE_EXISTING) }
    }

    private fun <T> stage(text: String, publish: (java.nio.file.Path) -> T): T {
        val temp = File.createTempFile("edit", ".tmp", file.parentFile)
        try {
            temp.outputStream().use {
                it.write(text.encodeToByteArray(throwOnInvalidSequence = true))
                it.fd.sync()
            }
            return publish(temp.toPath())
        } finally {
            temp.delete()
        }
    }

    fun conflictCopy(text: String): File {
        val id = java.util.UUID.randomUUID().toString().take(8)
        val copy = file.resolveSibling("${file.nameWithoutExtension} (конфликт $id).md")
        stage(text) { Files.move(it, copy.toPath()) }
        return copy
    }

    override fun replace(base: Note, text: String): SaveResult = try {
        stage(text) { temp ->
            if (diskText()?.let(base::matches) != true) {
                SaveResult.CONFLICT
            } else {
                Files.move(temp, file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
                SaveResult.SAVED
            }
        }
    } catch (_: Exception) {
        SaveResult.FAILED
    }
}
