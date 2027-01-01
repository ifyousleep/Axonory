package com.ifyou.axonory.android.storage
import com.ifyou.axonory.storage.FileValue
import com.ifyou.axonory.storage.ListedFiles
import com.ifyou.axonory.storage.SearchFiles
import com.ifyou.axonory.storage.StagingFiles
import com.ifyou.axonory.storage.StampedFiles
import com.ifyou.axonory.storage.VaultFolder
import com.ifyou.axonory.storage.WorkingFiles
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Status
import java.io.File
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID

public class PrivateFiles(private val root: File) :
    WorkingFiles,
    ListedFiles,
    StampedFiles,
    SearchFiles,
    StagingFiles {
    public override val identity: String = root.name
    public override val visible: Boolean = false
    init {
        require(UUID.fromString(identity).toString() == identity)
        require(root.absoluteFile == root.canonicalFile && Files.isDirectory(root.toPath(), NOFOLLOW_LINKS))
    }

    /** The root is checked at every access: a link that has taken its place or that of a folder above leads elsewhere. */
    private val home: File
        get() {
            require(root.canonicalFile == root.absoluteFile)
            return root
        }

    public override fun mkdir(path: String): Status = Status.OK

    public override fun digest(text: String): String = MessageDigest.getInstance("SHA-256").digest(text.encodeToByteArray()).toHexString()

    private fun file(name: String): File {
        require(Paths.validName(name))
        return home.resolve(name)
    }

    public override fun fetch(name: String): FileValue = FileValue(get(name))

    public override fun stamps(names: List<String>): Map<String, String> = buildMap {
        val settled = System.currentTimeMillis() - 3000
        for (name in names) {
            val _ = runCatching {
                val file = Files.readAttributes(file(name).toPath(), BasicFileAttributes::class.java, NOFOLLOW_LINKS)
                val changed = file.lastModifiedTime()
                if (file.isRegularFile && changed.toMillis() < settled) put(name, "${changed.toInstant()}:${file.size()}")
            }
        }
    }

    public override fun missing(names: List<String>): Set<String> =
        names.filterTo(HashSet()) { Files.notExists(file(it).toPath(), NOFOLLOW_LINKS) }

    public override fun drafts(): List<String> = checkNotNull(home.list()).filter { it.endsWith(".draft") }

    public override fun leftovers(): List<String> = checkNotNull(home.list()).toList()

    private val copy get() = home.resolve(VaultFolder.COPY)
    public override fun recall(): String? = copy.takeIf { it.isFile }?.readText()
    public override fun remember(data: String): Unit = writeAtomically(copy, data)

    public override fun recallSearch(part: Int): String? = home.resolve(VaultFolder.search(part)).takeIf { it.isFile }?.readText()
    public override fun rememberSearch(part: Int, data: String): Boolean {
        writeAtomically(home.resolve(VaultFolder.search(part)), data)
        return true
    }

    private fun stage() = File.createTempFile(STAGE, STAGED, home)

    /** A process that ends during a write leaves its stage here with the words of a note. Nothing reads it again.
     * Only for the owner of the vault and between its writes, because a stage of a running write looks the same. */
    public fun sweep() {
        for (file in home.listFiles().orEmpty()) {
            val named = file.name.startsWith(STAGE) && file.name.endsWith(STAGED)
            // A folder or a link of that name is none of ours.
            if (named && Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS)) file.delete()
        }
    }

    private fun writeAtomically(target: File, data: String) {
        val next = stage()
        try {
            next.writeText(data)
            Files.move(next.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            next.delete()
        }
    }

    private fun get(name: String): String? {
        val path = file(name).toPath()
        if (Files.notExists(path, NOFOLLOW_LINKS)) return null
        require(Files.isRegularFile(path, NOFOLLOW_LINKS) && Files.size(path) <= 16 * 1024 * 1024)
        val bytes = Files.readAllBytes(path)
        return if (name.endsWith(".bin")) {
            Base64.getEncoder().encodeToString(bytes)
        } else if (name == VaultFolder.THOUGHT_DRAFT) {
            runCatching { bytes.decodeToString(throwOnInvalidSequence = true) }.getOrDefault("")
        } else {
            bytes.decodeToString(throwOnInvalidSequence = true)
        }
    }

    public override fun put(name: String, expected: String?, value: String?): Status {
        val path = file(name).toPath()
        if (value == null) {
            require(!VaultFolder.registry(name) && expected != null)
            if (get(name) != expected) return Status.CONFLICT
            Files.delete(path)
        } else {
            val bytes = if (name.endsWith(".bin")) {
                Base64.getDecoder().decode(value)
            } else {
                value.encodeToByteArray(throwOnInvalidSequence = true)
            }
            require(
                bytes.size <= if (name.endsWith(".draft")) {
                    16 * 1024 * 1024
                } else if (VaultFolder.registry(name)) {
                    VaultFolder.REGISTRY_LIMIT
                } else {
                    4194304
                },
            )
            val temp = stage()
            try {
                temp.outputStream().use {
                    it.write(bytes)
                    it.fd.sync()
                }
                if (get(name) != expected) return Status.CONFLICT
                if (expected == null) {
                    try {
                        Files.move(temp.toPath(), path)
                    } catch (_: FileAlreadyExistsException) {
                        return Status.CONFLICT
                    }
                } else {
                    if (!Files.isWritable(path)) return Status.ACCESS
                    Files.move(temp.toPath(), path, ATOMIC_MOVE, REPLACE_EXISTING)
                }
            } finally {
                temp.delete()
            }
        }
        return if (get(name) == value) Status.OK else Status.FAILED
    }

    private companion object {
        const val STAGE = "stage"
        const val STAGED = ".tmp"
    }
}
