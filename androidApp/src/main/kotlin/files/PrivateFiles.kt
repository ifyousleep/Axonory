package com.ifyou.axonory.files

import com.ifyou.axonory.notes.*
import com.ifyou.axonory.storage.*
import com.ifyou.axonory.texts.text
import com.ifyou.axonory.vault.*
import com.ifyou.axonory.workflow.NoteStore
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID

/** The open files of the window. A refusal arrives as an exception, which the writer explains. */
interface Browser {
    val label: String
    fun list(folder: String): List<Item>
    fun open(path: String): Document
}

/** A private vault has no location, its files are reachable only through the app. */
class WorkingBrowser(val vault: WorkingVault, val location: FolderLink? = null) : Browser {
    val identity get() = vault.identity
    val notes: Notes get() = vault
    val store: NoteStore get() = vault.store
    override val label = location?.name ?: privateName(identity)
    override fun list(folder: String) = notes.list(folder).checked().items
    override fun open(path: String) = requireNotNull(notes.read(path).checked().document)
}

class VaultError(val result: VaultResult) : Exception(result.problem?.text ?: result.status.name)

fun VaultResult.checked() = apply { if (status != Status.OK) throw VaultError(this) }

internal fun privateName(id: String) = "Рабочий · " + id.take(8)

private const val ERASED = ".deleted"

/** Private vaults by UUID. What an interrupted removal has left is finished on the way. */
internal fun privateVaults(roots: File): List<String> {
    val (erased, rest) = roots.listFiles().orEmpty().partition { it.name.endsWith(ERASED) }
    erased.forEach { it.deleteRecursively() }
    return rest.filter { Paths.validName(it.name) && it.resolve(VaultFolder.INDEX).isFile }.map { it.name }.sorted()
}

/** A vault disappears at once or not at all, never by halves. */
internal fun eraseVault(roots: File, id: String) {
    require(UUID.fromString(id).toString() == id && roots == roots.canonicalFile)
    val gone = roots.resolve(id + ERASED)
    Files.move(roots.resolve(id).toPath(), gone.toPath(), ATOMIC_MOVE)
    gone.deleteRecursively()
}

class PrivateFiles(private val root: File) : WorkingFiles, StampedFiles {
    override val identity = root.name
    override val visible = false
    init {
        require(UUID.fromString(identity).toString() == identity)
        require(root.absoluteFile == root.canonicalFile && Files.isDirectory(root.toPath(), NOFOLLOW_LINKS))
    }

    override fun mkdir(path: String) = Status.OK

    override fun digest(text: String) =
        MessageDigest.getInstance("SHA-256").digest(text.encodeToByteArray()).toHexString()

    private fun file(name: String): File {
        require(Paths.validName(name) && root.canonicalFile == root.absoluteFile)
        return root.resolve(name)
    }

    override fun fetch(name: String) = FileValue(get(name))

    override fun stamps(names: List<String>) = buildMap {
        val settled = System.currentTimeMillis() - 3000
        for (name in names) runCatching {
            val file = Files.readAttributes(file(name).toPath(), BasicFileAttributes::class.java, NOFOLLOW_LINKS)
            val changed = file.lastModifiedTime()
            if (file.isRegularFile && changed.toMillis() < settled) put(name, "${changed.toInstant()}:${file.size()}")
        }
    }

    override fun drafts() = checkNotNull(root.list()).filter { it.endsWith(".draft") }

    private val copy get() = root.resolve(VaultFolder.COPY)
    override fun recall() = copy.takeIf { it.isFile }?.readText()
    override fun remember(data: String) {
        val next = File.createTempFile("stage", ".tmp", root)
        try {
            next.writeText(data)
            Files.move(next.toPath(), copy.toPath(), ATOMIC_MOVE)
        } finally { next.delete() }
    }

    private fun get(name: String): String? {
        val path = file(name).toPath()
        if (Files.notExists(path, NOFOLLOW_LINKS)) return null
        require(Files.isRegularFile(path, NOFOLLOW_LINKS) && Files.size(path) <= 16 * 1024 * 1024)
        val bytes = Files.readAllBytes(path)
        return if (name.endsWith(".bin")) Base64.getEncoder().encodeToString(bytes)
        else bytes.decodeToString(throwOnInvalidSequence = true)
    }

    override fun put(name: String, expected: String?, value: String?): Status {
        val path = file(name).toPath()
        if (value == null) {
            require(!VaultFolder.registry(name) && expected != null)
            if (get(name) != expected) return Status.CONFLICT
            Files.delete(path)
        } else {
            val bytes = if (name.endsWith(".bin")) Base64.getDecoder().decode(value)
                else value.encodeToByteArray(throwOnInvalidSequence = true)
            require(bytes.size <= if (name.endsWith(".draft")) 16 * 1024 * 1024
                else if (VaultFolder.registry(name)) VaultFolder.REGISTRY_LIMIT else 4194304)
            val temp = File.createTempFile("stage", ".tmp", root)
            try {
                temp.outputStream().use { it.write(bytes); it.fd.sync() }
                if (get(name) != expected) return Status.CONFLICT
                if (expected == null) Files.move(temp.toPath(), path)
                else {
                    if (!Files.isWritable(path)) return Status.ACCESS
                    Files.move(temp.toPath(), path, ATOMIC_MOVE)
                }
            } finally { temp.delete() }
        }
        return if (get(name) == value) Status.OK else Status.FAILED
    }
}
