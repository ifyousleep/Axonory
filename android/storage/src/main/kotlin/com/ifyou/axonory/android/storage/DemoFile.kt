package com.ifyou.axonory.android.storage

import android.content.Context
import com.ifyou.axonory.storage.EditingSession
import com.ifyou.axonory.storage.Note
import com.ifyou.axonory.storage.NoteFile
import com.ifyou.axonory.storage.Recovery
import com.ifyou.axonory.storage.SaveResult
import com.ifyou.axonory.vault.DocumentId
import com.ifyou.axonory.vault.Paths
import java.io.File
import java.nio.charset.CharacterCodingException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

public fun demoRoot(context: Context): File {
    val root = File(context.filesDir, "Demo")
    if (!root.exists()) seedDemoDirectory(context, root)
    check(Files.isDirectory(root.toPath(), NOFOLLOW_LINKS))
    return root
}

private fun seedDemoDirectory(context: Context, root: File) {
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

public class DemoFile(private val file: File, public val checkpoint: File = file.resolveSibling(file.name + ".draft")) : NoteFile {
    /** Names the file in its checkpoint. */
    public val id: DocumentId get() = checkNotNull(Paths.document("demo", file.name))

    public fun read(): String {
        check(Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS))
        return file.readBytes().decodeToString(throwOnInvalidSequence = true)
    }

    public fun diskText(): String? = try {
        if (file.exists()) read() else null
    } catch (_: CharacterCodingException) {
        // Never decode with replacement characters or overwrite a non-UTF-8 original.
        null
    }

    public fun open(): EditingSession {
        val data = try {
            if (checkpoint.exists()) DemoFile(checkpoint).read() else null
        } catch (_: CharacterCodingException) {
            "" // Not a checkpoint, preserve the bytes unchanged.
        }
        val session = checkNotNull(Recovery.open(id, diskText(), data))
        when {
            session.damagedDraft -> {
                val backup = checkpoint.resolveSibling("${checkpoint.name}.${java.util.UUID.randomUUID()}.invalid")
                Files.move(checkpoint.toPath(), backup.toPath())
            }

            data != null && !session.conflict && !session.recovered -> persist(null)
        }
        return session
    }

    public fun persist(data: String?) {
        val path = checkpoint.toPath()
        check(Files.notExists(path, NOFOLLOW_LINKS) || Files.isRegularFile(path, NOFOLLOW_LINKS))
        if (data == null) {
            Files.deleteIfExists(path)
        } else {
            stage(data) { Files.move(it, path, ATOMIC_MOVE, REPLACE_EXISTING) }
        }
    }

    private fun <T> stage(text: String, publish: (java.nio.file.Path) -> T): T {
        val parent = requireNotNull(file.parentFile) { "Demo file must have a parent directory: $file" }
        val temp = File.createTempFile("edit", ".tmp", parent)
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

    public fun conflictCopy(text: String): File {
        val id = java.util.UUID.randomUUID().toString().take(8)
        val copy = file.resolveSibling("${file.nameWithoutExtension} (conflict $id).md")
        stage(text) { Files.move(it, copy.toPath()) }
        return copy
    }

    public override fun replace(base: Note, text: String): SaveResult = try {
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
