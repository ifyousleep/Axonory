package dev.secondbrain.prototype

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract as DC
import android.provider.DocumentsContract.Document as D
import dev.secondbrain.vault.*
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID

private fun folderFor(root: File, directoryKey: String): File {
    val key = MessageDigest.getInstance("SHA-256").digest(directoryKey.encodeToByteArray()).toHexString()
    return root.resolve(key).also { check(it.isDirectory || it.mkdirs()) }
}

abstract class Storage(private val drafts: File, final override val identity: String) : Vault {
    abstract val label: String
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

class Tree(private val resolver: ContentResolver, val tree: Uri, drafts: File) :
    Storage(drafts, "saf:$tree") {
    private val root = DC.getTreeDocumentId(tree)
    override val label = root
    private data class Node(val name: String, val key: String, val directory: Boolean, val flags: Int)

    init {
        require(tree.authority == "com.android.externalstorage.documents" &&
            tree == DC.buildTreeDocumentUri(tree.authority!!, root) &&
            root.length > 8 && root.startsWith("primary:") && Paths.validFolder(root.removePrefix("primary:")))
    }

    private fun uri(key: String) = DC.buildDocumentUriUsingTree(tree, key)

    private fun children(parent: String): List<Node> {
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

    override fun entries(folder: String) = children(folder(folder)).map { Item(it.name, it.directory) }

    override fun read(id: DocumentId): String? {
        check(id.vault == identity)
        val node = children(folder(id.folder)).singleOrNull { it.name == id.name } ?: return null
        require(!node.directory)
        val bytes = checkNotNull(resolver.openInputStream(uri(node.key))).use { input ->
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
        return try { bytes.decodeToString(throwOnInvalidSequence = true) }
        catch (_: java.nio.charset.CharacterCodingException) { null }
    }

    override fun replace(id: DocumentId, base: Note, text: String) = try {
        if (read(id)?.let(base::matches) == true) SaveResult.COPY_ONLY else SaveResult.CONFLICT
    } catch (_: Exception) { SaveResult.FAILED }

    override fun createCopy(id: DocumentId, text: String, conflict: Boolean): String? = runCatching {
        check(id.vault == identity)
        val parent = folder(id.folder)
        val flags = checkNotNull(resolver.query(uri(parent), arrayOf(D.COLUMN_FLAGS), null, null, null))
            .use { check(it.moveToFirst()); it.getInt(0) }
        check(flags and D.FLAG_DIR_SUPPORTS_CREATE != 0)
        val kind = if (conflict) "конфликт" else "копия"
        val name = "$kind-${UUID.randomUUID()}.md"
        val copy = checkNotNull(Paths.document(identity, Paths.child(id.folder, name)))
        val bytes = text.encodeToByteArray(throwOnInvalidSequence = true)
        check(bytes.size <= 4 * 1024 * 1024 && children(parent).none { it.name.equals(name, true) })
        val created = checkNotNull(DC.createDocument(resolver, uri(parent), "text/markdown", name))
        val node = children(parent).single { it.name == name }
        check(!node.directory && created == uri(node.key) && node.flags and D.FLAG_SUPPORTS_WRITE != 0)
        check(read(copy) == "")
        checkNotNull(resolver.openOutputStream(created, "wt")).use { it.write(bytes) }
        check(read(copy) == text)
        name
    }.getOrNull()
}
