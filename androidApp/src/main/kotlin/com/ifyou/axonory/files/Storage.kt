package com.ifyou.axonory.files

import android.content.ContentResolver
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.system.ErrnoException
import android.system.Os
import com.ifyou.axonory.android.storage.DemoFile
import com.ifyou.axonory.notes.Document
import com.ifyou.axonory.notes.Notes
import com.ifyou.axonory.notes.VaultResult
import com.ifyou.axonory.storage.ExportTarget
import com.ifyou.axonory.storage.FileValue
import com.ifyou.axonory.storage.ImportSource
import com.ifyou.axonory.storage.Note
import com.ifyou.axonory.storage.StoredDocument
import com.ifyou.axonory.storage.Vault
import com.ifyou.axonory.storage.VaultFolder
import com.ifyou.axonory.vault.DocumentId
import com.ifyou.axonory.vault.Item
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.window.Browser
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Base64
import android.provider.DocumentsContract as DC
import android.provider.DocumentsContract.Document as D

private fun folderFor(root: File, directoryKey: String): File {
    val key = MessageDigest.getInstance("SHA-256").digest(directoryKey.encodeToByteArray()).toHexString()
    return root.resolve(key).also { check(it.isDirectory || it.mkdirs()) }
}

/** Files that can only be read and edited, so most of what a window asks of its notes is refused. */
private class PlainNotes(private val files: Storage) : Notes {
    override val identity get() = files.identity
    private fun result(read: () -> VaultResult) = runCatching(read).getOrElse { VaultResult(Status.FAILED) }
    private val refused get() = VaultResult(Status.FAILED)
    override fun list(folder: String) = result { VaultResult(Status.OK, items = files.list(folder)) }
    override fun folders() = emptyList<String>()
    override fun read(path: String) = result { VaultResult(Status.OK, files.open(path)) }
    override fun readSource(path: String) = refused
    override fun create(path: String, text: String) = refused
    override fun rename(version: Version, path: String) = refused
}

abstract class Storage(private val drafts: File, final override val identity: String) :
    Vault,
    Browser {
    final override val key get() = identity
    final override val notes: Notes = PlainNotes(this)
    final override val portable get() = false
    abstract override val label: String
    abstract fun entries(folder: String): List<Item>
    abstract fun read(id: DocumentId): String?

    fun checkpoint(id: DocumentId): File {
        check(id.vault == identity)
        return folderFor(drafts, id.directoryKey).resolve(id.draftName)
    }

    fun list(folder: String): List<Item> {
        require(Paths.validFolder(folder))
        val key = Paths.directoryKey(identity, folder)
        val items = entries(folder)
        val names = checkNotNull(folderFor(drafts, key).list()).mapNotNull(Paths::fromDraft)
        return checkNotNull(Paths.listing(items, names))
    }

    fun open(path: String): Document {
        val id = requireNotNull(Paths.document(identity, path))
        val draft = checkpoint(id)
        val data = if (Files.notExists(draft.toPath())) null else DemoFile(draft).read()
        return checkNotNull(StoredDocument.open(this, id, read(id), data))
    }

    override fun persist(id: DocumentId, data: String?) = runCatching {
        val path = checkpoint(id)
        DemoFile(path, path).persist(data)
    }.isSuccess
}

class Demo(private val root: File, drafts: File) : Storage(drafts, "demo") {
    override val label = "Demo"

    override fun entries(folder: String): List<Item> {
        require(folder.isEmpty())
        val files = checkNotNull(root.listFiles()).filter { it.isFile && !Files.isSymbolicLink(it.toPath()) }
        for (legacy in files.filter { it.name.endsWith(".md.draft") }) {
            val id = Paths.document(identity, legacy.name.removeSuffix(".draft")) ?: continue
            val target = checkpoint(id)
            if (!target.exists()) Files.move(legacy.toPath(), target.toPath())
        }
        return files.map { Item(it.name, false) }
    }

    private fun file(id: DocumentId): DemoFile {
        check(id.vault == identity && id.folder.isEmpty())
        return DemoFile(root.resolve(id.name))
    }

    override fun read(id: DocumentId) = file(id).diskText()
    override fun replace(id: DocumentId, base: Note, text: String) = file(id).replace(base, text)
    override fun createCopy(id: DocumentId, text: String, conflict: Boolean) = runCatching { file(id).conflictCopy(text).name }.getOrNull()
}

internal class Node(val name: String, val key: String, val directory: Boolean, val flags: Int = -1, val stamp: Stamp? = null)

/** Tells a changed file from an unchanged one without reading it. */
internal data class Stamp(val modified: Long, val size: Long)

/** The few operations of a document provider that the app relies on. A key is the path of a document. */
internal interface Docs {
    fun children(parent: String): List<Node>
    fun find(key: String): Node
    fun read(key: String): ByteArray

    /** Never overwrites. Null data makes a directory. The provider may choose another name, so check the result. */
    fun create(parent: String, name: String, data: ByteArray?): Node

    /** In place, so a stop may leave a part of the data. The document must exist. */
    fun write(key: String, data: ByteArray, sync: Boolean = true)
    fun rename(key: String, name: String): Node
    fun delete(key: String)
}

/** One granted folder of the primary volume. */
internal class Saf(private val resolver: ContentResolver, val tree: Uri) : Docs {
    val root: String = DC.getTreeDocumentId(tree)

    init {
        require(
            tree.authority == "com.android.externalstorage.documents" &&
                tree == DC.buildTreeDocumentUri(checkNotNull(tree.authority), root) &&
                root.length > 8 && root.startsWith("primary:") && Paths.validFolder(root.removePrefix("primary:")),
        )
    }

    private fun uri(key: String) = DC.buildDocumentUriUsingTree(tree, key)

    override fun children(parent: String): List<Node> {
        val rows = mutableListOf<Node>()
        val columns = arrayOf(
            D.COLUMN_DISPLAY_NAME,
            D.COLUMN_DOCUMENT_ID,
            D.COLUMN_MIME_TYPE,
            D.COLUMN_FLAGS,
            D.COLUMN_LAST_MODIFIED,
            D.COLUMN_SIZE,
        )
        val query = DC.buildChildDocumentsUriUsingTree(tree, parent)
        checkNotNull(resolver.query(query, columns, Bundle.EMPTY, null)).use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.getString(0)
                val key = cursor.getString(1)
                // A folder of the user may hold any names. Whoever needs a file checks its name.
                check(key == "$parent/$name")
                rows += Node(
                    name,
                    key,
                    cursor.getString(2) == D.MIME_TYPE_DIR,
                    cursor.getInt(3),
                    cursor.stamp(4),
                )
            }
            check(!cursor.extras.getBoolean(DC.EXTRA_LOADING) && !cursor.extras.containsKey(DC.EXTRA_ERROR))
        }
        return rows
    }

    private fun Cursor.stamp(column: Int) = if (isNull(column) || isNull(column + 1)) null else Stamp(getLong(column), getLong(column + 1))

    override fun read(key: String): ByteArray = checkNotNull(resolver.openInputStream(uri(key))).use { input ->
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            // Only the registry of a large vault may be longer than a note.
            check(output.size() + n <= if ("/${VaultFolder.SERVICE}/" in key) VaultFolder.REGISTRY_LIMIT else 4 * 1024 * 1024)
            output.write(buffer, 0, n)
        }
        output.toByteArray()
    }

    override fun find(key: String): Node {
        val columns = arrayOf(D.COLUMN_DISPLAY_NAME, D.COLUMN_MIME_TYPE, D.COLUMN_FLAGS, D.COLUMN_LAST_MODIFIED, D.COLUMN_SIZE)
        return checkNotNull(resolver.query(uri(key), columns, Bundle.EMPTY, null)).use {
            check(it.moveToFirst())
            Node(it.getString(0), key, it.getString(1) == D.MIME_TYPE_DIR, it.getInt(2), it.stamp(3))
        }
    }

    override fun create(parent: String, name: String, data: ByteArray?): Node {
        val mime = when {
            data == null -> D.MIME_TYPE_DIR
            name.endsWith(".md", true) -> "text/markdown"
            else -> "application/octet-stream"
        }
        // The provider never overwrites. It replaces characters that FAT forbids, so trust the returned document.
        val document = checkNotNull(DC.createDocument(resolver, uri(parent), mime, name))
        val key = DC.getDocumentId(document)
        // A document that fails below stays where it is, even an empty one. Somebody else may have written to it already,
        // and the provider cannot delete only what is still ours.
        if (data != null && key.startsWith("$parent/")) {
            val actual = key.removePrefix("$parent/")
            if ('/' !in actual && Paths.validName(actual) && document == uri(key)) {
                writeFd(key, data, sync = true, expectEmpty = true)
                return Node(actual, key, directory = false)
            }
        }
        val node = find(key)
        check(
            document == uri(key) && Paths.validName(node.name) && key == "$parent/${node.name}" &&
                node.directory == (data == null),
        )
        if (data != null) {
            check(node.flags and D.FLAG_SUPPORTS_WRITE != 0 && read(key).isEmpty())
            writeFd(key, data, sync = true, expectEmpty = false)
        }
        return node
    }

    override fun write(key: String, data: ByteArray, sync: Boolean) = writeFd(key, data, sync, expectEmpty = false)

    private fun writeFd(key: String, data: ByteArray, sync: Boolean, expectEmpty: Boolean) {
        val descriptor = checkNotNull(resolver.openFileDescriptor(uri(key), "rw"))
        var verified = data.isEmpty()
        var matches = true
        android.os.ParcelFileDescriptor.AutoCloseOutputStream(descriptor).use { out ->
            if (expectEmpty) check(out.channel.size() == 0L) else out.channel.truncate(0)
            if (data.isNotEmpty()) out.write(data)
            if (sync) descriptor.fileDescriptor.sync()
            check(out.channel.size() == data.size.toLong())
            if (data.isNotEmpty()) {
                val checked = runCatching { verifyFd(descriptor.fileDescriptor, data) }
                val failure = checked.exceptionOrNull()
                if (failure == null) {
                    verified = true
                    matches = checked.getOrThrow()
                } else if (failure !is ErrnoException) {
                    throw failure
                }
            }
        }
        if (verified) check(matches) else check(read(key).contentEquals(data))
    }

    private fun verifyFd(fd: java.io.FileDescriptor, expected: ByteArray): Boolean {
        val buf = ByteArray(minOf(expected.size, 8192))
        var offset = 0
        while (offset < expected.size) {
            val want = minOf(buf.size, expected.size - offset)
            val n = Os.pread(fd, buf, 0, want, offset.toLong())
            if (n <= 0) return false
            for (i in 0 until n) if (buf[i] != expected[offset + i]) return false
            offset += n
        }
        return true
    }

    override fun rename(key: String, name: String): Node {
        val parent = key.substringBeforeLast('/')
        val renamed = try {
            DC.getDocumentId(checkNotNull(DC.renameDocument(resolver, uri(key), name)))
        } catch (e: Exception) {
            // Android 9 renames the file and then fails looking for it under the old name. Only a listing tells.
            val nodes = runCatching { children(parent) }.getOrElse { throw e }
            if (nodes.any { it.key == key }) throw e
            (nodes.find { it.name == name } ?: throw e).key
        }
        if (renamed.startsWith("$parent/")) {
            val actual = renamed.removePrefix("$parent/")
            if ('/' !in actual && actual.isNotEmpty() && Paths.validName(actual)) {
                return Node(actual, renamed, directory = false)
            }
        }
        return find(renamed).also { check(it.key == "$parent/${it.name}") }
    }

    override fun delete(key: String) = check(DC.deleteDocument(resolver, uri(key)))
}

class Tree(resolver: ContentResolver, val tree: Uri, private val drafts: File) :
    ImportSource,
    ExportTarget {
    private val docs = Saf(resolver, tree)
    internal val folderName get() = docs.root.substringAfter(':').substringAfterLast('/')

    // One instance serves one import or export, so a listing is requested only once per folder.
    private val listings = mutableMapOf<String, Map<String, Node>>()

    /** Folders by their paths, once found. */
    private val folders = mutableMapOf("" to docs.root)
    private val created = mutableMapOf("" to docs.root)
    private val writable = mutableMapOf<String, Boolean>()

    /** Exported entries whose names the provider had to change, for example because of a question mark. */
    val renamed = mutableListOf<String>()

    private fun children(parent: String) = listings.getOrPut(parent) {
        val nodes = docs.children(parent)
        nodes.associateBy { it.name }.also { check(it.size == nodes.size) }
    }

    private fun folder(path: String): String {
        require(Paths.validFolder(path))
        return folders.getOrPut(path) {
            checkNotNull(children(folder(Paths.parent(path)))[path.substringAfterLast('/')]?.takeIf { it.directory }).key
        }
    }

    override fun legacy(path: String): FileValue {
        val id = requireNotNull(Paths.document("saf:$tree", path))
        val draft = folderFor(drafts, id.directoryKey).resolve(id.draftName)
        return FileValue(if (Files.notExists(draft.toPath())) null else DemoFile(draft).read())
    }

    override fun childrenAt(folder: String) = children(folder(folder)).values.map { Item(it.name, it.directory) }

    override fun load(path: String, binary: Boolean): String {
        val parent = folder(Paths.parent(path))
        val node = checkNotNull(children(parent)[path.substringAfterLast('/')]?.takeIf { !it.directory })
        val bytes = docs.read(node.key)
        return if (binary) {
            Base64.getEncoder().encodeToString(bytes)
        } else {
            bytes.decodeToString(throwOnInvalidSequence = true)
        }
    }

    override fun add(path: String, binary: Boolean, data: String?): Status {
        require(Paths.validFolder(path) && path.isNotEmpty())
        if (path in created) return Status.CONFLICT
        val parent = checkNotNull(created[Paths.parent(path)])
        val name = path.substringAfterLast('/')
        if (!writable.getOrPut(parent) { docs.find(parent).flags and D.FLAG_DIR_SUPPORTS_CREATE != 0 }) return Status.ACCESS
        val node = docs.create(
            parent,
            name,
            data?.let {
                if (binary) Base64.getDecoder().decode(it) else it.encodeToByteArray(throwOnInvalidSequence = true)
            },
        )
        created[path] = node.key
        if (node.name != name) renamed += "$path → ${node.name}"
        return Status.OK
    }
}
