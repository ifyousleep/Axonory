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

    fun publish(tree: Uri, source: Scratch, incomplete: Boolean = false): String {
        if (externalSpace() < source.size) refuse(BackupIssue.NO_SPACE)
        val prefix = if (incomplete) "Axonory-incomplete" else "Axonory"
        val name = "$prefix-${UUID.randomUUID()}.zip"
        val stage = destination(tree, name)
        var document: ArchiveDocument = stage
        try {
            stage.write { stream -> chunks(source) { stream.write(it) } }
            verify(stage, source)
            if (stage.taken()) refuse(BackupIssue.COLLISION, stage.name)
            document = stage.publish()
            verify(document, source)
            return document.name
        } catch (e: Exception) {
            val issue = (e as? ArchiveFailure)?.problem?.issue ?: BackupIssue.NOT_WRITTEN
            refuse(issue, document.name)
        }
    }

    /** The source has passed Backup.check. Compare every byte, including the end of the document. */
    private fun verify(document: ArchiveDocument, source: Scratch) {
        java.io.DataInputStream(document.read()).use { input ->
            chunks(source) { bytes ->
                val read = ByteArray(bytes.size)
                input.readFully(read)
                if (!bytes.contentEquals(read)) refuse(BackupIssue.CHECKSUM, document.name)
            }
            if (input.read() != -1) refuse(BackupIssue.CHECKSUM, document.name)
        }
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

internal interface ArchiveDocument {
    val name: String
    fun read(): java.io.InputStream
}

internal interface ArchiveDestination : ArchiveDocument {
    fun write(copy: (java.io.OutputStream) -> Unit)
    fun taken(): Boolean
    fun publish(): ArchiveDocument
}

/** A fresh child of the primary provider. On failure keep the .partial file because a path-based
 * provider cannot conditionally remove only our original document. */
private class SafDestination(private val content: ContentResolver, tree: Uri, private val requested: String) : ArchiveDestination {
    private val docs = Saf(content, tree)
    private val stage = docs.create(docs.root, "$requested.partial", byteArrayOf())
    override val name get() = stage.name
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

    override fun taken() = docs.children(docs.root).any { it.name.equals(requested, true) }

    override fun publish(): ArchiveDocument {
        val published = checkNotNull(DocumentsContract.renameDocument(content, uri, requested))
        check(published.authority == uri.authority)
        val key = DocumentsContract.getDocumentId(published)
        check(key.substringBeforeLast('/') == docs.root)
        val actual = docs.find(key)
        check(!actual.directory && actual.key == key)
        return object : ArchiveDocument {
            override val name = actual.name
            override fun read() = checkNotNull(content.openInputStream(published))
        }
    }
}
