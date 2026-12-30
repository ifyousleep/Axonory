package com.ifyou.axonory.files

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import com.ifyou.axonory.storage.Backup
import com.ifyou.axonory.storage.BackupBuffer
import com.ifyou.axonory.storage.BackupIssue
import com.ifyou.axonory.storage.BackupProblem
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID

internal class ArchiveFailure(val problem: BackupProblem) : Exception()

internal fun refuse(issue: BackupIssue, path: String? = null): Nothing = throw ArchiveFailure(BackupProblem(issue, path))

/** Unlink while open. Even process death closes the last reference. */
internal class Scratch(private val home: File, private val running: () -> Boolean) :
    BackupBuffer,
    Closeable {
    private val file = File.createTempFile("axb", null, home).let { path ->
        RandomAccessFile(path, "rw").also {
            if (!path.delete()) {
                it.close()
                refuse(BackupIssue.NOT_WRITTEN)
            }
        }
    }

    override val size get() = file.length()
    override fun read(offset: Long, count: Int): ByteArray {
        if (!running()) refuse(BackupIssue.CANCELLED)
        file.seek(offset)
        return ByteArray(count).also { file.readFully(it) }
    }
    override fun append(bytes: ByteArray) {
        if (!running()) refuse(BackupIssue.CANCELLED)
        if (home.usableSpace < bytes.size) refuse(BackupIssue.NO_SPACE)
        file.seek(size)
        file.write(bytes)
    }
    override fun reset() = file.setLength(0)
    override fun close() = file.close()
}

internal open class Archives(
    private val home: File,
    private val resolver: () -> ContentResolver,
    val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    val externalSpace: () -> Long = { home.usableSpace },
) {
    fun scratch(running: () -> Boolean) = Scratch(home, running)

    protected open fun open(uri: Uri): java.io.InputStream {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT)
        return checkNotNull(resolver().openInputStream(uri))
    }

    fun load(uri: Uri, target: Scratch): Backup {
        open(uri).use { input ->
            val block = ByteArray(65536)
            while (true) {
                val count = input.read(block)
                if (count < 0) break
                if (count == 0) refuse(BackupIssue.UNREADABLE)
                if (target.size + count > 0xfffffffeL) refuse(BackupIssue.LIMIT)
                target.append(if (count == block.size) block else block.copyOf(count))
            }
        }
        val checked = Backup.check(target)
        return checked.backup ?: throw ArchiveFailure(checkNotNull(checked.problem))
    }

    protected open fun destination(tree: Uri, name: String): ArchiveDestination = SafDestination(resolver(), tree, name)

    fun publish(tree: Uri, source: Scratch): String {
        if (externalSpace() < source.size) refuse(BackupIssue.NO_SPACE)
        val name = "Axonory-${UUID.randomUUID()}.zip"
        val stage = destination(tree, name)
        stage.write { stream -> chunks(source) { stream.write(it) } }
        stage.read().use { stream ->
            val input = java.io.DataInputStream(stream)
            chunks(source) { bytes ->
                val read = ByteArray(bytes.size)
                input.readFully(read)
                if (!bytes.contentEquals(read)) refuse(BackupIssue.CHECKSUM, name)
            }
            check(input.read() == -1)
        }
        return stage.publish()
    }

    private fun chunks(source: Scratch, consume: (ByteArray) -> Unit) {
        var offset = 0L
        while (offset < source.size) {
            val bytes = source.read(offset, minOf(65536L, source.size - offset).toInt())
            consume(bytes)
            offset += bytes.size
        }
    }
}

internal interface ArchiveDestination {
    fun write(copy: (java.io.OutputStream) -> Unit)
    fun read(): java.io.InputStream
    fun publish(): String
}

/** A fresh child of the primary provider. On failure keep the .partial file because a path-based
 * provider cannot conditionally remove only our original document. */
private class SafDestination(private val content: ContentResolver, tree: Uri, private val name: String) : ArchiveDestination {
    private val docs = Saf(content, tree)
    private val stage = docs.create(docs.root, "$name.partial", byteArrayOf())
    private val uri = DocumentsContract.buildDocumentUriUsingTree(tree, stage.key)

    override fun write(copy: (java.io.OutputStream) -> Unit) {
        val descriptor = checkNotNull(content.openFileDescriptor(uri, "rw"))
        android.os.ParcelFileDescriptor.AutoCloseOutputStream(descriptor).use { stream ->
            check(stream.channel.size() == 0L)
            copy(stream)
            descriptor.fileDescriptor.sync()
        }
    }

    override fun read() = checkNotNull(content.openInputStream(uri))

    override fun publish(): String {
        check(docs.children(docs.root).none { it.name.equals(name, true) })
        return docs.rename(stage.key, name).name
    }
}
