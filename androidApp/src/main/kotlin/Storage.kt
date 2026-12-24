package com.ifyou.axonory

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract as DC
import android.provider.DocumentsContract.Document as D
import com.ifyou.axonory.vault.*
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Base64

private fun folderFor(root: File, directoryKey: String): File {
    val key = MessageDigest.getInstance("SHA-256").digest(directoryKey.encodeToByteArray()).toHexString()
    return root.resolve(key).also { check(it.isDirectory || it.mkdirs()) }
}

abstract class Storage(private val drafts: File, final override val identity: String) : Vault, Browser {
    abstract override val label: String
    abstract fun entries(folder: String): List<Item>
    abstract fun read(id: DocumentId): String?

    fun checkpoint(id: DocumentId): File {
        check(id.vault == identity)
        return folderFor(drafts, id.directoryKey).resolve(id.draftName)
    }

    override fun list(folder: String): List<Item> {
        require(Paths.validFolder(folder))
        val key = Paths.directoryKey(identity, folder)
        val items = entries(folder)
        val names = checkNotNull(folderFor(drafts, key).list()).mapNotNull(Paths::fromDraft)
        return checkNotNull(Paths.listing(items, names))
    }

    override fun open(path: String): Document {
        val id = requireNotNull(Paths.document(identity, path))
        val draft = checkpoint(id)
        val data = if (Files.notExists(draft.toPath())) null else DemoFile(draft).read()
        return checkNotNull(Document.open(this, id, read(id), data))
    }

    override fun persist(id: DocumentId, data: String?) = runCatching {
        val path = checkpoint(id)
        DemoFile(path, path).persist(data)
    }.isSuccess
}

class Demo(private val root: File, drafts: File) : Storage(drafts, "demo") {
    override val label = "Демо"

    override fun entries(folder: String): List<Item> {
        require(folder.isEmpty())
        val files = checkNotNull(root.listFiles()).filter { it.isFile && !Files.isSymbolicLink(it.toPath()) }
        for (legacy in files.filter { it.name.endsWith(".md.draft") }) {
            val id = requireNotNull(Paths.document(identity, legacy.name.removeSuffix(".draft")))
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
    override fun createCopy(id: DocumentId, text: String, conflict: Boolean) =
        runCatching { file(id).conflictCopy(text).name }.getOrNull()
}

class Tree(private val resolver: ContentResolver, val tree: Uri, private val drafts: File) : ImportSource, ExportTarget {
    private val root = DC.getTreeDocumentId(tree)
    private data class Node(val name: String, val key: String, val directory: Boolean, val flags: Int)

    // One instance serves one import or export, so a listing is requested only once per folder.
    private val listings = mutableMapOf<String, List<Node>>()
    private val created = mutableMapOf("" to root)
    /** Exported entries whose names the provider had to change, for example because of a question mark. */
    val renamed = mutableListOf<String>()

    init {
        require(tree.authority == "com.android.externalstorage.documents" &&
            tree == DC.buildTreeDocumentUri(tree.authority!!, root) &&
            root.length > 8 && root.startsWith("primary:") && Paths.validFolder(root.removePrefix("primary:")))
    }

    private fun uri(key: String) = DC.buildDocumentUriUsingTree(tree, key)

    private fun children(parent: String) = listings.getOrPut(parent) { query(parent) }

    private fun query(parent: String): List<Node> {
        val rows = mutableListOf<Node>()
        val columns = arrayOf(D.COLUMN_DISPLAY_NAME, D.COLUMN_DOCUMENT_ID, D.COLUMN_MIME_TYPE, D.COLUMN_FLAGS)
        val query = DC.buildChildDocumentsUriUsingTree(tree, parent)
        checkNotNull(resolver.query(query, columns, null, null, null)).use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.getString(0)
                val key = cursor.getString(1)
                require(Paths.validName(name) && key == "$parent/$name")
                rows += Node(name, key, cursor.getString(2) == D.MIME_TYPE_DIR, cursor.getInt(3))
            }
            check(!cursor.extras.getBoolean(DC.EXTRA_LOADING) && !cursor.extras.containsKey(DC.EXTRA_ERROR))
        }
        check(rows.distinctBy { it.name.lowercase() }.size == rows.size)
        return rows
    }

    private fun folder(path: String): String {
        require(Paths.validFolder(path))
        var key = root
        if (path.isNotEmpty()) for (part in path.split('/')) {
            key = children(key).single { it.name == part && it.directory }.key
        }
        return key
    }

    override fun legacy(path: String): FileValue {
        val id = requireNotNull(Paths.document("saf:$tree", path))
        val draft = folderFor(drafts, id.directoryKey).resolve(id.draftName)
        return FileValue(if (Files.notExists(draft.toPath())) null else DemoFile(draft).read())
    }

    override fun childrenAt(folder: String) = children(folder(folder)).map { Item(it.name, it.directory) }

    override fun load(path: String, binary: Boolean): String {
        val parent = folder(Paths.parent(path))
        val node = children(parent).single { it.name == path.substringAfterLast('/') && !it.directory }
        val bytes = readBytes(node.key)
        return if (binary) Base64.getEncoder().encodeToString(bytes)
        else bytes.decodeToString(throwOnInvalidSequence = true)
    }

    private fun readBytes(key: String): ByteArray {
        val bytes = checkNotNull(resolver.openInputStream(uri(key))).use { input ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                check(output.size() + n <= 4 * 1024 * 1024)
                output.write(buffer, 0, n)
            }
            output.toByteArray()
        }
        return bytes
    }

    private fun describe(key: String): Node {
        val columns = arrayOf(D.COLUMN_DISPLAY_NAME, D.COLUMN_MIME_TYPE, D.COLUMN_FLAGS)
        return checkNotNull(resolver.query(uri(key), columns, null, null, null)).use {
            check(it.moveToFirst())
            Node(it.getString(0), key, it.getString(1) == D.MIME_TYPE_DIR, it.getInt(2))
        }
    }

    override fun add(path: String, binary: Boolean, data: String?): Status {
        require(Paths.validFolder(path) && path.isNotEmpty())
        if (path in created) return Status.CONFLICT
        val parent = checkNotNull(created[Paths.parent(path)])
        val name = path.substringAfterLast('/')
        if (describe(parent).flags and D.FLAG_DIR_SUPPORTS_CREATE == 0) return Status.ACCESS
        val mime = when {
            data == null -> D.MIME_TYPE_DIR
            binary -> "application/octet-stream"
            else -> "text/markdown"
        }
        // The provider never overwrites. It replaces characters that FAT forbids, so trust the returned document.
        val document = checkNotNull(DC.createDocument(resolver, uri(parent), mime, name))
        val key = DC.getDocumentId(document)
        val node = describe(key)
        check(document == uri(key) && Paths.validName(node.name) && key == "$parent/${node.name}" &&
            node.directory == (data == null))
        created[path] = key
        if (node.name != name) renamed += "$path → ${node.name}"
        if (data != null) {
            check(node.flags and D.FLAG_SUPPORTS_WRITE != 0 && readBytes(key).isEmpty())
            val bytes = if (binary) Base64.getDecoder().decode(data)
                else data.encodeToByteArray(throwOnInvalidSequence = true)
            val descriptor = checkNotNull(resolver.openFileDescriptor(document, "rw"))
            android.os.ParcelFileDescriptor.AutoCloseOutputStream(descriptor).use {
                check(it.channel.size() == 0L)
                it.write(bytes)
            }
            check(readBytes(key).contentEquals(bytes))
        }
        return Status.OK
    }
}
