package com.ifyou.axonory.files

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import com.ifyou.axonory.storage.*
import com.ifyou.axonory.texts.report
import com.ifyou.axonory.vault.*
import java.io.File
import java.text.Normalizer
import java.util.Base64
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** A choice that cannot be carried out, in words for the user. Nothing in the folder has changed. */
class Refusal(message: String) : Exception(message)

/** Where a vault lies. The tree is the granted folder, the key is the vault in it or the same folder. */
data class FolderLink(val tree: String, val key: String) {
    val name get() = key.substringAfterLast('/').substringAfterLast(':')
    /** The way to the folder in any file manager. */
    val path get() = "Внутренняя память/" + key.substringAfter(':')
    fun encode() = "$tree\n$key"

    companion object {
        fun decode(text: String?) = text?.split('\n')?.takeIf { it.size == 2 }?.let { FolderLink(it[0], it[1]) }
    }
}

/** Notes under their own names in a folder of the user, the registry and previous versions in .axonory beside them.
 *
 * A document provider has no conditional replacement. The new text is staged beside its target under a name that holds
 * its hash, the old file is removed and the stage renamed. When this stops in between, the next access finds the target
 * missing and a complete stage, and finishes the renaming. */
internal class FolderStore(private val docs: Docs, private val root: String, private val digest: (ByteArray) -> String) {
    private fun parent(name: String) = when {
        !name.startsWith('/') -> "$root/${VaultFolder.SERVICE}"
        Paths.parent(name.drop(1)).isEmpty() -> root
        else -> "$root/${Paths.parent(name.drop(1))}"
    }

    private fun leaf(name: String) = name.substringAfterLast('/').also {
        require(Paths.validName(it) && Paths.validFolder(name.removePrefix("/")))
    }

    private fun stages(leaf: String, nodes: List<Node>) = nodes.filter {
        it.name.startsWith(".$leaf.") && it.name.endsWith(STAGE) &&
            it.name.length == leaf.length + 2 + HASH + STAGE.length && !it.directory
    }

    /** Somebody has deleted the folder, and the notes with it. */
    private fun gone(folder: String): Boolean {
        if (folder == root || folder == "$root/${VaultFolder.SERVICE}") return false
        val above = folder.substringBeforeLast('/')
        return gone(above) || docs.children(above).none { it.name.equals(folder.substringAfterLast('/'), true) }
    }

    /** While a stage of our own is waiting, a missing target is simply missing. */
    fun read(name: String, recover: Boolean = true, list: () -> List<Node> = { docs.children(parent(name)) }): ByteArray? {
        val leaf = leaf(name)
        val parent = parent(name)
        val key = "$parent/$leaf"
        return try {
            docs.read(key)
        } catch (e: Exception) {
            // Providers report a missing file in several ways, only a listing is certain.
            if (gone(parent)) return null
            val nodes = list()
            if (nodes.any { it.name.equals(leaf, true) }) throw e
            if (!recover) return null
            val stage = stages(leaf, nodes).firstOrNull {
                digest(docs.read(it.key)).startsWith(it.name.dropLast(STAGE.length).takeLast(HASH))
            } ?: return null
            check(docs.rename(stage.key, leaf).name == leaf)
            list()
            docs.read(key)
        }
    }

    private val known = mutableMapOf<String, Pair<Stamp, ByteArray>>()

    /** For showing notes only. A write always compares with the bytes on the disk.
     * The provider takes tens of milliseconds for a file, so new and changed ones are read side by side. */
    fun readAll(names: List<String>): Map<String, ByteArray?> {
        val result = mutableMapOf<String, ByteArray?>()
        val pool = Executors.newFixedThreadPool(6)
        try {
            for ((parent, group) in names.groupBy(::parent)) {
                // A change within the precision of the file clock could keep the date, so a fresh file is read again.
                val settled = System.currentTimeMillis() - 3000
                val nodes = runCatching { docs.children(parent) }.getOrDefault(emptyList()).associateBy { it.name }
                group.map { name ->
                    val node = nodes[leaf(name)]
                    val old = known[name]
                    if (old != null && old.first == node?.stamp) return@map { result[name] = old.second }
                    val bytes = node?.let { pool.submit(Callable { docs.read(it.key) }) };
                    {
                        val value = runCatching { bytes?.get() }.getOrNull()
                        known.remove(name)
                        if (value != null) {
                            result[name] = value
                            node?.stamp?.takeIf { it.modified < settled }?.let { known[name] = it to value }
                        } else runCatching { read(name) }.onSuccess { result[name] = it }
                    }
                }.forEach { it() }
            }
        } finally { pool.shutdownNow() }
        // The trash and the notes are asked for separately and must not push each other out.
        val folders = names.map(::parent).toSet()
        known.keys.removeAll((known.keys.filter { parent(it) in folders } - names.toSet()).toSet())
        return result
    }

    fun write(name: String, expected: ByteArray?, value: ByteArray): Status {
        val leaf = leaf(name)
        val parent = parent(name)
        // A listing of a large folder is slow, so one serves both steps.
        var nodes: List<Node>? = null
        if (!read(name) { docs.children(parent).also { nodes = it } }.same(expected)) return Status.CONFLICT
        // The target is settled now, so whatever an earlier attempt has left is of no use.
        stages(leaf, nodes ?: docs.children(parent)).forEach { docs.delete(it.key) }
        val stage = docs.create(parent, ".$leaf.${digest(value).take(HASH)}$STAGE", value)
        // A new file needs no second look: renaming never overwrites and tells below that the name was taken.
        if (expected != null && !read(name, recover = false).same(expected)) {
            docs.delete(stage.key)
            return Status.CONFLICT
        }
        if (expected != null) try {
            docs.delete("$parent/$leaf")
        } catch (e: Exception) {
            // A deletion that did happen is finished from the stage later.
            if (runCatching { read(name, recover = false) }.getOrNull() != null) runCatching { docs.delete(stage.key) }
            return Status.ACCESS
        }
        val result = docs.rename(stage.key, leaf)
        if (result.name != leaf) {
            // Somebody took the name in the meantime. The provider did not overwrite that file.
            docs.delete(result.key)
            return Status.CONFLICT
        }
        return if (read(name).same(value)) Status.OK else Status.FAILED
    }

    fun remove(name: String, expected: ByteArray): Status {
        if (!read(name).same(expected)) return Status.CONFLICT
        val leaf = leaf(name)
        val parent = parent(name)
        stages(leaf, docs.children(parent)).forEach { docs.delete(it.key) }
        docs.delete("$parent/$leaf")
        return if (read(name) == null) Status.OK else Status.FAILED
    }

    fun mkdir(name: String): Status {
        val leaf = leaf(name)
        val made = docs.create(parent(name), leaf, null)
        if (made.name == leaf) return Status.OK
        docs.delete(made.key)
        return Status.CONFLICT
    }

    private fun ByteArray?.same(other: ByteArray?) = if (this == null || other == null) this === other else contentEquals(other)

    private companion object {
        const val HASH = 16
        const val STAGE = ".axonory"
    }
}

/** Drafts are private to the device: they are written with every pause in typing and are not confirmed text. */
internal class FolderFiles(private val store: FolderStore, private val drafts: PrivateFiles) : WorkingFiles, BatchFiles {
    override val identity = drafts.identity
    override val visible = true
    override fun digest(text: String) = drafts.digest(text)

    private fun local(name: String) = name.endsWith(".draft") && !name.startsWith('/')
    private fun binary(name: String) = name.startsWith('/') && !name.endsWith(".md", true)
    private fun encode(name: String, value: String) = if (binary(name)) Base64.getDecoder().decode(value)
        else value.encodeToByteArray(throwOnInvalidSequence = true)

    override fun fetch(name: String): FileValue {
        if (local(name)) return drafts.fetch(name)
        return value(name, store.read(name))
    }

    private fun value(name: String, bytes: ByteArray?) = FileValue(when {
        bytes == null -> null
        binary(name) -> Base64.getEncoder().encodeToString(bytes)
        else -> bytes.decodeToString(throwOnInvalidSequence = true)
    })

    override fun fetchAll(names: List<String>) = buildMap {
        for ((name, bytes) in store.readAll(names)) runCatching { value(name, bytes) }.onSuccess { put(name, it) }
    }

    override fun put(name: String, expected: String?, value: String?): Status {
        if (local(name)) return drafts.put(name, expected, value)
        val before = expected?.let { encode(name, it) }
        if (value == null) {
            require(name != "index" && before != null)
            return store.remove(name, before)
        }
        val bytes = encode(name, value)
        require(bytes.size <= 4194304)
        return store.write(name, before, bytes)
    }

    override fun mkdir(path: String) = store.mkdir("/$path")
}

/** Creates and opens vaults in granted folders. Called on the vault worker only. */
internal class Folders(private val docs: Docs, private val tree: String, private val root: String, private val drafts: File) {
    class Opened(val vault: WorkingVault, val link: FolderLink, val report: String = "")

    private fun sha(bytes: ByteArray) = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()

    private fun vault(key: String, id: String): WorkingVault {
        val local = drafts.resolve(id)
        check(local.isDirectory || local.mkdirs())
        return WorkingVault(FolderFiles(FolderStore(docs, key, ::sha), PrivateFiles(local)))
    }

    private fun List<Node>.service() = find { it.name == VaultFolder.SERVICE }

    /** The vault gets a folder of its own, so the notes never mix with what is already there. */
    fun create(name: String, from: WorkingVault? = null): Opened {
        if (!FolderNames.valid(name) || name.encodeToByteArray().size > 120) throw Refusal(BAD_NAME)
        val here = docs.children(root)
        if (here.service() != null) throw Refusal("Здесь уже есть хранилище Axonory. Нажмите «Открыть существующее» или выберите другое место.")
        fun String.key() = Normalizer.normalize(this, Normalizer.Form.NFC).lowercase()
        val own = root.substringAfterLast('/').substringAfterLast(':')
        val taken = here.find { it.name.key() == name.key() }
        val free = taken?.directory == true && docs.children(taken.key).isEmpty()
        if (taken != null && !free) throw Refusal("«${taken.name}» здесь уже есть. Измените имя или выберите другое место.")
        // An empty folder made for this very vault is the vault, not a place for another folder.
        val made = if (taken != null || here.isEmpty() && own.key() == name.key()) null else docs.create(root, name, null)
        val key = made?.key ?: taken?.key ?: root
        val id = java.util.UUID.randomUUID().toString()
        try {
            if (made != null && made.name != name) throw Refusal(BAD_NAME)
            docs.create(key, VaultFolder.SERVICE, null)
            val vault = vault(key, id)
            val report = (if (from == null) vault.initialize(null) else vault.initializeFrom(from)).checked().report
            return Opened(vault, FolderLink(tree, key), report)
        } catch (e: Exception) {
            // Everything inside is ours: the folder was new or empty a moment ago.
            runCatching { if (made != null) docs.delete(key) else docs.children(key).forEach { docs.delete(it.key) } }
            drafts.resolve(id).deleteRecursively()
            throw e
        }
    }

    /** The same files with the same identity. Only a folder made by Axonory is accepted, nothing is written to others. */
    fun open(key: String = root): Opened {
        val nodes = try {
            docs.children(key)
        } catch (_: Exception) {
            throw Refusal("Нет доступа к папке хранилища «${FolderLink(tree, key).path}». Нажмите «Открыть существующее» и укажите её заново.")
        }
        if (nodes.service()?.directory != true) {
            val inside = nodes.take(64).find { it.directory && runCatching { docs.children(it.key).service() }.getOrNull() != null }
            throw Refusal(if (inside != null) "Хранилище находится глубже. Выберите саму папку «${inside.name}»."
                else "В этой папке нет хранилища Axonory. Импорт других хранилищ пока не поддерживается. Папка не изменена.")
        }
        val index = runCatching { FolderStore(docs, key, ::sha).read("index")?.decodeToString() }.getOrNull()
        val id = VaultFolder.identity(index) ?: throw Refusal(
            "Служебная папка ${VaultFolder.SERVICE} повреждена или создана другой версией. Файлы не изменены, заметки можно читать любым редактором.")
        return Opened(vault(key, id), FolderLink(tree, key))
    }

    companion object {
        const val BAD_NAME = "Такое имя папки не подойдёт. Уберите точку в начале и символы / \\ \" * : < > ? |"

        fun at(resolver: ContentResolver, tree: Uri, drafts: File) = try {
            Saf(resolver, tree)
        } catch (_: Exception) {
            throw Refusal("Здесь хранилище не создать: нужна папка внутренней памяти, не её корень и не карта. Подойдёт, например, папка «Documents».")
        }.let { Folders(it, tree.toString(), it.root, drafts) }

        private const val ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        fun keep(resolver: ContentResolver, tree: Uri) = resolver.takePersistableUriPermission(tree, ACCESS)
        fun release(resolver: ContentResolver, tree: Uri) {
            runCatching { resolver.releasePersistableUriPermission(tree, ACCESS) }
        }
    }
}
