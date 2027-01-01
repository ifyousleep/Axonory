package com.ifyou.axonory.files

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import com.ifyou.axonory.AppStringResolver
import com.ifyou.axonory.android.storage.PrivateFiles
import com.ifyou.axonory.storage.Backup
import com.ifyou.axonory.storage.BackupIssue
import com.ifyou.axonory.storage.BackupReads
import com.ifyou.axonory.storage.BatchFiles
import com.ifyou.axonory.storage.FileValue
import com.ifyou.axonory.storage.FolderSurvey
import com.ifyou.axonory.storage.ListedFiles
import com.ifyou.axonory.storage.RestoreAs
import com.ifyou.axonory.storage.SearchFiles
import com.ifyou.axonory.storage.StagedFolders
import com.ifyou.axonory.storage.StagingFiles
import com.ifyou.axonory.storage.StampedFiles
import com.ifyou.axonory.storage.UncheckedSlots
import com.ifyou.axonory.storage.VaultFolder
import com.ifyou.axonory.storage.WorkingFiles
import com.ifyou.axonory.storage.WorkingVault
import com.ifyou.axonory.texts.report
import com.ifyou.axonory.vault.FolderNames
import com.ifyou.axonory.vault.Item
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Status
import java.io.File
import java.text.Normalizer
import java.util.Base64
import java.util.concurrent.Callable
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** A choice that cannot be carried out, in words for the user. Nothing in the folder has changed. */
class Refusal(message: String) : Exception(message)

/** Where a vault lies. The tree is the granted folder, the key is the vault in it or the same folder. */
data class FolderLink(val tree: String, val key: String) {
    val name get() = key.substringAfterLast('/').substringAfterLast(':')

    /** Relative location inside internal storage, suitable for formatting with a localized prefix. */
    val relativePath: String get() = key.substringAfter(':')
    fun displayPath(prefix: String): String = prefix + relativePath
    fun encode() = "$tree\n$key"

    companion object {
        fun decode(text: String?) = text?.split('\n')?.takeIf { it.size == 2 }?.let { FolderLink(it[0], it[1]) }
    }
}

/** Notes under their own names in a folder of the user, the registry and previous versions in .axonory beside them.
 *
 * A document provider has no conditional replacement. The new text is staged beside its target under a name that holds
 * its hash, the old file is removed and the stage renamed. When this stops in between, the next access finds the target
 * missing and a complete stage, and finishes the renaming.
 *
 * Deleting and renaming are the slowest steps of the provider, so two kinds of service files are written in place:
 * - the log of the registry, first into a spare file. A log that was cut is recognized by its digest and replaced by the spare one;
 * - previous versions, because nothing refers to a new one until it is complete. */
internal class FolderStore(private val docs: Docs, private val root: String, private val digest: (ByteArray) -> String) {
    private val service = "$root/${VaultFolder.SERVICE}"

    private fun parent(name: String) = when {
        !name.startsWith('/') -> service
        Paths.parent(name.drop(1)).isEmpty() -> root
        else -> "$root/${Paths.parent(name.drop(1))}"
    }

    private fun leaf(name: String) = name.substringAfterLast('/').also {
        require(Paths.validName(it) && Paths.validFolder(name.removePrefix("/")))
    }

    fun children(folder: String): List<Item> {
        require(Paths.validFolder(folder) && (folder.isEmpty() || folder.split('/').all(FolderNames::valid)))
        val parent = Paths.child(root, folder).trimEnd('/')
        return docs.children(parent).map {
            Item(it.name, it.directory, unsupported = it.key != "$parent/${it.name}")
        }
    }

    /** From new listings. A folder without a service folder is none of ours and cannot be listed. */
    fun leftovers(): List<String> {
        val beside = docs.children(root).filterNot { it.directory && it.name == VaultFolder.SERVICE }
        return (beside + docs.children(service)).map { it.name }
    }

    /** Discovery already has a listing. Never look for stages or list again on a failed read. */
    fun inspect(name: String) = docs.read("${parent(name)}/${leaf(name)}")

    private class Kept(val nodes: HashMap<String, Node> = HashMap())

    /** The service folder of an old vault holds thousands of previous versions, and the provider needs seconds to list them.
     * So it is listed once and then followed, and listed again after a write that has failed. This is asked only about a file
     * that could not be read. When somebody else has just added it, the provider refuses to take its name. */
    private var kept: Kept? = null

    /** The same listing on its way, so that the first write does not have to wait for all of it, and what has changed since. */
    private var coming: java.util.concurrent.Future<Collection<Node>>? = null
    private val missed = mutableListOf<Pair<String, Node?>>()

    private fun list(parent: String, fresh: Boolean = false): Collection<Node> {
        if (parent != service) return docs.children(parent)
        if (fresh) forget()
        kept?.let { return it.nodes.values }
        val nodes = coming?.let { runCatching { it.get() }.getOrNull() } ?: docs.children(parent)
        kept = Kept(nodes.associateByTo(HashMap()) { it.name })
        missed.forEach { (key, node) -> follow(key, node) }
        coming = null
        missed.clear()
        return checkNotNull(kept).nodes.values
    }

    private fun prepare() {
        if (kept != null || coming != null) return
        coming = callers.submit(Callable { docs.children(service) })
    }

    private fun forget() {
        kept = null
        coming?.cancel(true)
        coming = null
        missed.clear()
        spareHolds = null
        spared = false
    }

    private fun create(parent: String, name: String, value: ByteArray) = docs.create(parent, name, value).also { follow(it.key, it) }
    private fun delete(key: String) = docs.delete(key).also { follow(key, null) }
    private fun rename(key: String, name: String) = docs.rename(key, name).also {
        follow(key, null)
        follow(it.key, it)
    }
    private fun follow(key: String, node: Node?) {
        if (key.substringBeforeLast('/') != service) return
        val names = kept?.nodes ?: return if (coming != null) missed += key to node else Unit
        if (node == null) names.remove(key.substringAfterLast('/')) else names[node.name] = node
    }

    /** Folders whose unfinished stages are known. They are looked for again only after a write that has failed. */
    private val swept = mutableMapOf<String, List<Node>>()

    /** Whatever an earlier attempt has left beside a settled target is of no use. */
    private fun sweep(leaf: String, parent: String, nodes: Collection<Node>?) {
        val left = swept[parent] ?: (nodes ?: list(parent)).unfinished()
        val own = stages(leaf, left)
        own.forEach { delete(it.key) }
        swept[parent] = left - own.toSet()
    }

    private fun Collection<Node>.unfinished() = filter { it.name.startsWith(".") && it.name.endsWith(STAGE) }

    /** The last note that was looked for and is not there. A command asks first whether a name is free and then takes it,
     * and one listing of a large folder serves both. Nothing is lost when the name is taken in between: renaming never overwrites. */
    private class Absent(val name: String, val nodes: Collection<Node>, val since: Long = System.nanoTime())
    private var absent: Absent? = null

    private fun missing(name: String) = absent?.takeIf { it.name == name && System.nanoTime() - it.since < 1_000_000_000 }

    private fun stages(leaf: String, nodes: Collection<Node>) = nodes.filter {
        it.name.startsWith(".$leaf.") && it.name.endsWith(STAGE) &&
            it.name.length == leaf.length + 2 + HASH + STAGE.length && !it.directory
    }

    private fun recoverable(leaf: String, nodes: Collection<Node>) = stages(leaf, nodes).firstOrNull {
        digest(docs.read(it.key)).startsWith(it.name.dropLast(STAGE.length).takeLast(HASH))
    }

    /** The same publication boundary as read(), without completing a pending rename. */
    fun hasIndex(): Boolean {
        val nodes = docs.children(service)
        return nodes.any { it.name.equals(VaultFolder.INDEX, true) } || recoverable(VaultFolder.INDEX, nodes) != null
    }

    /** Somebody has deleted the folder, and the notes with it. */
    private fun gone(folder: String): Boolean {
        if (folder == root || folder == service) return false
        val above = folder.substringBeforeLast('/')
        return gone(above) || docs.children(above).none { it.name.equals(folder.substringAfterLast('/'), true) }
    }

    /** While a stage of our own is waiting, a missing target is simply missing. */
    fun read(name: String, recover: Boolean = true, fresh: Boolean = false, seen: (Collection<Node>) -> Unit = {}): ByteArray? {
        val leaf = leaf(name)
        val parent = parent(name)
        val key = "$parent/$leaf"
        if (recover && !fresh) {
            missing(name)?.let {
                seen(it.nodes)
                return null
            }
        }
        return try {
            docs.read(key).let { if (name == VaultFolder.LOG && recover) whole(key, it) else it }
        } catch (e: Exception) {
            // Providers report a missing file in several ways, only a listing is certain.
            if (gone(parent)) return null
            fun Collection<Node>.found() = any { it.name.equals(leaf, true) }
            var nodes = list(parent, fresh = fresh || VaultFolder.registry(name))
            if (parent == service && nodes.found()) nodes = list(parent, fresh = true)
            seen(nodes)
            if (nodes.found()) throw e
            if (!recover) return null
            val stage = recoverable(leaf, nodes)
            if (stage == null) {
                if (parent != service) absent = Absent(name, nodes)
                return null
            }
            check(rename(stage.key, leaf).name == leaf)
            seen(list(parent))
            docs.read(key)
        }
    }

    /** The first line of a registry file is the digest of the others. */
    private fun sealed(bytes: ByteArray): Boolean {
        val end = bytes.indexOf('\n'.code.toByte())
        return end > 0 && bytes.decodeToString(0, end) == digest(bytes.copyOfRange(end + 1, bytes.size))
    }

    private fun whole(key: String, bytes: ByteArray): ByteArray {
        if (sealed(bytes)) return bytes.also { if (!spared) dropSpare(key) }
        val spare = runCatching { docs.read(key + SPARE) }.getOrNull()?.takeIf(::sealed) ?: return bytes
        docs.write(key, spare)
        docs.write(key + SPARE, ByteArray(0))
        return spare
    }

    /** A stop between the last two writes of a log leaves a spare file that would once replace a newer log.
     * Only an earlier process can have left it, so it is looked for once. */
    private var spared = false

    /** Exact bytes last written to log.next when it still holds an uncommitted intent from this process. */
    private var spareHolds: ByteArray? = null
    private fun dropSpare(key: String) {
        spared = true
        val _ = runCatching { if (docs.read(key + SPARE).isNotEmpty()) docs.write(key + SPARE, ByteArray(0)) }
    }

    private fun ByteArray.indexOfByte(value: Byte, start: Int = 0): Int {
        for (i in start until size) if (this[i] == value) return i
        return -1
    }

    /** Returns "<id>\t<revision>\t" when line 2 (the intent line) of a sealed log is non-empty. */
    private fun pendingPrefix(bytes: ByteArray): String? {
        val nl = '\n'.code.toByte()
        val first = bytes.indexOfByte(nl)
        if (first < 0) return null
        val second = bytes.indexOfByte(nl, first + 1)
        if (second < 0) return null
        val third = bytes.indexOfByte(nl, second + 1)
        val end = if (third < 0) bytes.size else third
        if (end <= second + 1) return null
        val line = bytes.decodeToString(second + 1, end)
        val tab1 = line.indexOf('\t')
        val tab2 = if (tab1 < 0) -1 else line.indexOf('\t', tab1 + 1)
        return if (tab2 < 0) null else line.substring(0, tab2 + 1)
    }

    private fun commitsPending(expected: ByteArray, value: ByteArray): Boolean =
        pendingPrefix(expected)?.let { "\n$it" in value.decodeToString() } == true

    private fun canReuseSpare(expected: ByteArray, value: ByteArray, hasIntent: Boolean): Boolean {
        val held = spareHolds ?: return false
        return !hasIntent && held.contentEquals(expected) && commitsPending(expected, value)
    }

    private fun writeLog(expected: ByteArray, value: ByteArray): Status {
        val key = "$service/${VaultFolder.LOG}"
        if (!read(VaultFolder.LOG).same(expected)) return Status.CONFLICT
        val hasIntent = pendingPrefix(value) != null
        val keepSpare = hasIntent && pendingPrefix(expected) == null
        if (!canReuseSpare(expected, value, hasIntent)) {
            try {
                docs.write(key + SPARE, value)
            } catch (_: Exception) {
                val made = create(service, VaultFolder.LOG + SPARE, value)
                if (made.key != key + SPARE) {
                    delete(made.key)
                    return Status.FAILED
                }
            }
        }
        docs.write(key, value)
        if (keepSpare) {
            spareHolds = value
        } else {
            spareHolds = null
            // Another device does not know the spare file, so it must never outlive the write.
            docs.write(key + SPARE, ByteArray(0))
        }
        return Status.OK
    }

    fun writeSlotUnchecked(name: String, value: ByteArray): Status = watched(name) {
        val leaf = leaf(name)
        val key = "$service/$leaf"
        fun make(): Status = create(service, leaf, value).let {
            if (it.key == key) {
                Status.OK
            } else {
                delete(it.key)
                Status.CONFLICT
            }
        }
        if (kept?.nodes?.containsKey(leaf) == false) return@watched make()
        try {
            docs.write(key, value)
            Status.OK
        } catch (e: Exception) {
            if (kept?.nodes?.containsKey(leaf) == true) throw e
            if (runCatching { list(service).any { it.name == leaf } }.getOrDefault(false)) throw e
            make()
        }
    }

    private fun writeSlot(name: String, expected: ByteArray?, value: ByteArray): Status {
        val key = "$service/${leaf(name)}"
        if (!read(name).same(expected)) return Status.CONFLICT
        if (expected != null) {
            docs.write(key, value)
        } else {
            create(service, leaf(name), value).let {
                if (it.key != key) {
                    delete(it.key)
                    return Status.CONFLICT
                }
            }
        }
        return Status.OK
    }

    /** The provider answers slowly and one at a time, but it serves several callers side by side. */
    private fun <A, B> together(items: List<A>, action: (A) -> B): List<Result<B>> {
        if (items.size < 2) return items.map { runCatching { action(it) } }
        val futures = items.map { callers.submit(Callable { action(it) }) }
        return try {
            futures.map { future ->
                try {
                    Result.success(future.get())
                } catch (e: InterruptedException) {
                    throw e
                } catch (e: java.util.concurrent.ExecutionException) {
                    Result.failure(e.cause ?: e)
                } catch (e: Exception) {
                    Result.failure(e)
                }
            }
        } catch (e: InterruptedException) {
            for (future in futures) future.cancel(true)
            Thread.currentThread().interrupt()
            throw e
        }
    }

    /** Date and size from the listings of the folders. A change within the precision of the file clock could keep them,
     * so a file that has just been changed gets no stamp. */
    fun stamps(names: List<String>): Map<String, String> {
        val settled = System.currentTimeMillis() - 3000
        val groups = names.groupBy(::parent).toList()
        if (groups.any { it.first != service }) prepare()
        val listings = together(groups) { (parent, some) ->
            // The trash lies among the previous versions, so a few files are asked for one by one.
            if (parent != service || some.size > FEW) {
                docs.children(parent)
            } else {
                some.mapNotNull { runCatching { docs.find("$parent/${leaf(it)}") }.getOrNull() }
            }
        }
        return buildMap {
            for ((group, nodes) in groups.zip(listings)) {
                val found = nodes.getOrNull()?.associateBy { it.name } ?: continue
                // The next write in this folder need not list it again.
                if (group.first != service && group.first !in swept) swept[group.first] = found.values.unfinished()
                for (name in group.second) {
                    found[leaf(name)]?.stamp?.takeIf { it.modified < settled }
                        ?.let { put(name, "${it.modified}:${it.size}") }
                }
            }
        }
    }

    /** From the listings of the folders. A folder that cannot be listed proves nothing, unless it is gone itself. */
    fun missing(names: List<String>): Set<String> {
        val groups = names.groupBy(::parent).toList()
        val listings = together(groups) { (parent, _) -> docs.children(parent) }
        return buildSet {
            for ((group, listing) in groups.zip(listings)) {
                val (parent, some) = group
                val nodes = listing.getOrNull()
                if (nodes == null) {
                    if (runCatching { gone(parent) }.getOrDefault(false)) addAll(some)
                    continue
                }
                val found = nodes.mapTo(HashSet()) { it.name.lowercase() }
                some.filterTo(this) { leaf(it).lowercase() !in found && !finished(it, nodes) }
            }
        }
    }

    /** An interrupted write has left a stage instead of the file. Reading finishes such a write. */
    private fun finished(name: String, nodes: Collection<Node>) =
        stages(leaf(name), nodes).isNotEmpty() && runCatching { read(name) != null }.getOrDefault(true)

    /** For showing notes only. Names that cannot be read are left out. */
    fun readAll(names: List<String>): Map<String, ByteArray?> = buildMap {
        val lost = mutableMapOf<String, Boolean>()
        for ((name, bytes) in names.zip(together(names) { docs.read("${parent(it)}/${leaf(it)}") })) {
            // A missing file may be the rest of an interrupted write, which is finished one at a time.
            bytes.recoverCatching {
                if (lost.getOrPut(parent(name)) { gone(parent(name)) }) null else read(name)
            }.onSuccess { put(name, it) }
        }
    }

    fun write(name: String, expected: ByteArray?, value: ByteArray): Status = watched(name) {
        when {
            name == VaultFolder.LOG && expected != null -> writeLog(expected, value)
            VaultFolder.previous(name) -> writeSlot(name, expected, value)
            else -> replace(name, expected, value)
        }
    }
    fun remove(name: String, expected: ByteArray): Status = watched(name) { erase(name, expected) }

    /** Only a step that ended well leaves no stage behind. */
    private fun watched(name: String, step: () -> Status): Status {
        var done = false
        try {
            return step().also { done = it == Status.OK }
        } finally {
            if (!done) {
                if (name != VaultFolder.LOG && spareHolds != null) {
                    val _ = runCatching { docs.write("$service/${VaultFolder.LOG}$SPARE", ByteArray(0)) }
                }
                swept.remove(parent(name))
                absent = null
                forget()
            }
        }
    }

    private fun replace(name: String, expected: ByteArray?, value: ByteArray): Status {
        val leaf = leaf(name)
        val parent = parent(name)
        // A listing of a large folder is slow, so one serves both steps.
        var nodes: Collection<Node>? = null
        if (expected == null && !read(name) { nodes = it }.same(null)) return Status.CONFLICT
        absent = null
        sweep(leaf, parent, nodes)
        val stage = create(parent, ".$leaf.${digest(value).take(HASH)}$STAGE", value)
        // A new file needs no second look: renaming never overwrites and tells below that the name was taken.
        if (expected != null && !read(name, recover = false).same(expected)) {
            delete(stage.key)
            return Status.CONFLICT
        }
        if (expected != null) {
            try {
                delete("$parent/$leaf")
            } catch (e: Exception) {
                // A deletion that did happen is finished from the stage later.
                if (runCatching { read(name, recover = false) }.getOrNull() != null) {
                    val _ = runCatching { delete(stage.key) }
                }
                return Status.ACCESS
            }
        }
        val result = rename(stage.key, leaf)
        if (result.name != leaf) {
            // Somebody took the name in the meantime. The provider did not overwrite that file.
            delete(result.key)
            return Status.CONFLICT
        }
        return if (read(name).same(value)) Status.OK else Status.FAILED
    }

    private fun erase(name: String, expected: ByteArray): Status {
        if (!read(name).same(expected)) return Status.CONFLICT
        val leaf = leaf(name)
        val parent = parent(name)
        sweep(leaf, parent, null)
        delete("$parent/$leaf")
        return if (read(name) == null) Status.OK else Status.FAILED
    }

    fun mkdir(name: String): Status {
        absent = null
        val leaf = leaf(name)
        val made = docs.create(parent(name), leaf, null)
        if (made.name == leaf) return Status.OK
        // The name is taken, whether the folder under the other name can be removed or not.
        val _ = runCatching { discard(made.key) }
        return Status.CONFLICT
    }

    /** The provider gives a directory another name when this one is taken, so a listing is asked first. Somebody may still be faster. */
    fun publish(stage: String, name: String): Status {
        absent = null
        val leaf = leaf(name)
        val parent = parent(name)
        require(parent == parent(stage))
        if (docs.children(parent).any { it.name.equals(leaf, true) }) return Status.CONFLICT
        val moved = docs.rename("$parent/${leaf(stage)}", leaf)
        if (moved.name == leaf) return Status.OK
        // Under its old name the vault removes it. The name is taken, even if nothing of this succeeds.
        if (runCatching { docs.rename(moved.key, leaf(stage)) }.isFailure) {
            val _ = runCatching {
                // The mark of the vault has the same name as the stage, so this directory is ours.
                if (discard("${moved.key}/${leaf(stage)}")) discard(moved.key)
            }
        }
        return Status.CONFLICT
    }

    fun rmdir(name: String): Status {
        absent = null
        return if (discard("${parent(name)}/${leaf(name)}")) Status.OK else Status.CONFLICT
    }

    /** The provider deletes a folder with everything in it. */
    private fun discard(key: String) = docs.children(key).isEmpty().also { if (it) docs.delete(key) }

    private fun ByteArray?.same(other: ByteArray?) = if (this == null || other == null) this === other else contentEquals(other)

    private companion object {
        /** A large vault is read in many portions, and each one uses the same threads. They end when nothing is read. */
        val callers = ThreadPoolExecutor(6, 6, 5, TimeUnit.SECONDS, LinkedBlockingQueue<Runnable>()) { work ->
            Thread(work).apply { isDaemon = true }
        }.apply { allowCoreThreadTimeOut(true) }

        const val HASH = 16
        const val STAGE = ".axonory"
        const val SPARE = ".next"
        const val FEW = 500
    }
}

/** Drafts are private to the device: they are written with every pause in typing and are not confirmed text. */
internal class FolderFiles(private val store: FolderStore, private val drafts: PrivateFiles) :
    BackupReads,
    WorkingFiles,
    FolderSurvey,
    BatchFiles,
    UncheckedSlots,
    ListedFiles,
    StagingFiles,
    StagedFolders,
    StampedFiles by drafts,
    SearchFiles by drafts {
    override val identity = drafts.identity
    override val visible = true
    override fun digest(text: String) = drafts.digest(text)

    private fun local(name: String) = name.endsWith(".draft") && !name.startsWith('/')
    private fun binary(name: String) = name.startsWith('/') && !name.endsWith(".md", true)
    private fun encode(name: String, value: String) = if (binary(name)) {
        Base64.getDecoder().decode(value)
    } else {
        value.encodeToByteArray(throwOnInvalidSequence = true)
    }

    override fun children(folder: String) = store.children(folder)
    override fun leftovers() = store.leftovers() + drafts.leftovers()

    override fun inspect(name: String): FileValue {
        require(VaultFolder.registry(name) || (name.startsWith('/') && Paths.document(identity, name.drop(1)) != null))
        return value(name, store.inspect(name))
    }

    override fun strict(name: String): FileValue {
        val bytes = store.read(name, fresh = true)
        return if (VaultFolder.previous(name)) FileValue(bytes?.decodeToString(throwOnInvalidSequence = true)) else value(name, bytes)
    }

    override fun fetch(name: String): FileValue {
        if (local(name)) return drafts.fetch(name)
        return value(name, store.read(name))
    }

    private fun value(name: String, bytes: ByteArray?) = FileValue(
        when {
            bytes == null -> null

            binary(name) -> Base64.getEncoder().encodeToString(bytes)

            // It may have been cut in the middle of a letter, and must not stand in the way of the next one.
            VaultFolder.previous(name) -> bytes.decodeToString()

            else -> bytes.decodeToString(throwOnInvalidSequence = true)
        },
    )

    override fun stamps(names: List<String>) = store.stamps(names)

    override fun missing(names: List<String>) = store.missing(names)

    override fun fetchAll(names: List<String>) = buildMap {
        for ((name, bytes) in store.readAll(names)) runCatching { value(name, bytes) }.onSuccess { put(name, it) }
    }

    override fun put(name: String, expected: String?, value: String?): Status {
        if (local(name)) return drafts.put(name, expected, value)
        val before = expected?.let { encode(name, it) }?.let { text ->
            if (!VaultFolder.previous(name)) {
                text
            } else {
                store.read(name)?.takeIf { it.decodeToString() == expected } ?: return Status.CONFLICT
            }
        }
        if (value == null) {
            require(!VaultFolder.registry(name) && before != null)
            return store.remove(name, before)
        }
        val bytes = encode(name, value)
        require(bytes.size <= if (VaultFolder.registry(name)) VaultFolder.REGISTRY_LIMIT else 4194304)
        return store.write(name, before, bytes)
    }

    override fun mkdir(path: String) = store.mkdir("/$path")
    override fun publish(stage: String, path: String) = store.publish("/$stage", "/$path")
    override fun rmdir(path: String) = store.rmdir("/$path")

    override fun putSlot(name: String, value: String): Status {
        require(VaultFolder.previous(name))
        val bytes = encode(name, value)
        require(bytes.size <= 4194304)
        return store.writeSlotUnchecked(name, bytes)
    }
}

/** Creates and opens vaults in granted folders. Called on the vault worker only. */
internal class Folders(
    private val docs: Docs,
    private val tree: String,
    private val root: String,
    private val drafts: File,
    private val strings: AppStringResolver,
) {
    class Opened(val vault: WorkingVault, val link: FolderLink, val report: String = "")

    private fun sha(bytes: ByteArray) = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()

    private fun vault(key: String, id: String): WorkingVault {
        val local = drafts.resolve(id)
        check(local.isDirectory || local.mkdirs())
        return WorkingVault(FolderFiles(FolderStore(docs, key, ::sha), PrivateFiles(local)))
    }

    private fun List<Node>.service() = find { it.name == VaultFolder.SERVICE }

    /** A lost acknowledgment may have left an index or a recoverable index stage.
     * Only reclaim our private staging when the same parent proves that neither exists. */
    private fun reclaim(stage: File, id: String) {
        if (!stage.exists()) return
        val marker = stage.resolve("link")
        if (marker.exists()) {
            val previous = FolderLink.decode(marker.readText()) ?: refuse(BackupIssue.NOT_EMPTY, id)
            if (previous.tree != tree || previous.key.substringBeforeLast('/') != root) {
                refuse(BackupIssue.NOT_EMPTY, previous.key)
            }
            if (docs.children(root).any { it.key == previous.key }) {
                val store = FolderStore(docs, previous.key, ::sha)
                if (store.hasIndex()) refuse(BackupIssue.NOT_EMPTY, previous.key)
            }
        }
        check(stage.deleteRecursively())
    }

    /** Always create a separate child. Never recursively delete a provider tree that another app can edit. */
    fun restore(
        id: String,
        stage: File,
        backup: Backup,
        how: RestoreAs,
        running: () -> Boolean,
        reserve: (FolderLink) -> Unit,
    ): FolderLink {
        val name = "Axonory-${java.util.UUID.randomUUID()}"
        val link = FolderLink(tree, "$root/$name")
        if (docs.children(root).service() != null) throw Refusal(strings.folderAlreadyExists)
        reserve(link)
        reclaim(stage, id)
        val local = stage.resolve(id)
        check(local.mkdirs())
        var committing = false
        try {
            if (!running()) refuse(BackupIssue.CANCELLED)
            // Validate the private staging directory before creating anything in the user folder.
            val privateDrafts = PrivateFiles(local)
            val made = docs.create(root, name, null)
            check(made.key == link.key && docs.children(made.key).isEmpty())
            check(docs.create(made.key, VaultFolder.SERVICE, null).name == VaultFolder.SERVICE)
            val files = FolderFiles(FolderStore(docs, made.key, ::sha), privateDrafts)
            val target = object : WorkingFiles by files, StagingFiles by files {
                override fun put(name: String, expected: String?, value: String?): Status {
                    if (name == VaultFolder.INDEX) {
                        val marker = stage.resolve("pending")
                        marker.writeText(link.encode())
                        check(marker.renameTo(stage.resolve("link")))
                        committing = true
                    }
                    return files.put(name, expected, value)
                }
            }
            backup.restoreChecked(target, how, stage.usableSpace, running)?.let { throw ArchiveFailure(it) }
            return link
        } catch (e: Exception) {
            if (!committing) stage.deleteRecursively()
            val problem = (e as? ArchiveFailure)?.problem
            val detail = listOfNotNull(link.key, problem?.path).joinToString(" · ")
            refuse(problem?.issue ?: BackupIssue.NOT_WRITTEN, detail)
        }
    }

    /** The vault gets a folder of its own, so the notes never mix with what is already there. */
    fun create(name: String, from: WorkingVault? = null, reserve: (String, FolderLink) -> Unit = { _, _ -> }): Opened {
        if (!FolderNames.valid(name) || name.encodeToByteArray().size > 120) throw Refusal(strings.folderBadName)
        val here = docs.children(root)
        if (here.service() != null) throw Refusal(strings.folderAlreadyExists)
        fun String.key() = Normalizer.normalize(this, Normalizer.Form.NFC).lowercase()
        val own = root.substringAfterLast('/').substringAfterLast(':')
        val taken = here.find { it.name.key() == name.key() }
        val free = taken?.directory == true && docs.children(taken.key).isEmpty()
        if (taken != null && !free) throw Refusal(strings.folderNameTaken(taken.name))
        // An empty folder made for this very vault is the vault, not a place for another folder.
        val made = if (taken != null || (here.isEmpty() && own.key() == name.key())) null else docs.create(root, name, null)
        val key = made?.key ?: taken?.key ?: root
        val id = java.util.UUID.randomUUID().toString()
        reserve(id, FolderLink(tree, key))
        check(docs.children(key).isEmpty())
        try {
            if (made != null && made.name != name) throw Refusal(strings.folderBadName)
            docs.create(key, VaultFolder.SERVICE, null)
            val vault = vault(key, id)
            val report = (if (from == null) vault.initialize(null) else vault.initializeFrom(from)).checked().report
            return Opened(vault, FolderLink(tree, key), report)
        } catch (e: Exception) {
            // Everything inside is ours: the folder was new or empty a moment ago.
            val _ = runCatching { if (made != null) docs.delete(key) else docs.children(key).forEach { docs.delete(it.key) } }
            drafts.resolve(id).deleteRecursively()
            throw e
        }
    }

    /** The same files with the same identity. Only a folder made by Axonory is accepted, nothing is written to others. */
    fun open(key: String = root): Opened {
        val nodes = try {
            docs.children(key)
        } catch (_: Exception) {
            throw Refusal(strings.folderNoAccess(FolderLink(tree, key).displayPath(strings.internalStoragePrefix)))
        }
        if (nodes.service()?.directory != true) {
            val inside = nodes.take(64).find { it.directory && runCatching { docs.children(it.key).service() }.getOrNull() != null }
            throw Refusal(
                if (inside != null) {
                    strings.folderVaultInSubfolder(inside.name)
                } else {
                    strings.folderNoVaultFound
                },
            )
        }
        val index = try {
            FolderStore(docs, key, ::sha).read(VaultFolder.INDEX)?.decodeToString()
        } catch (_: SecurityException) {
            throw Refusal(strings.folderNoAccess(FolderLink(tree, key).displayPath(strings.internalStoragePrefix)))
        } catch (_: Exception) {
            null
        }
        val id = VaultFolder.identity(index) ?: throw Refusal(strings.folderCorruptedService)
        return Opened(vault(key, id), FolderLink(tree, key))
    }

    companion object {
        fun at(resolver: ContentResolver, tree: Uri, drafts: File, strings: AppStringResolver) = try {
            Saf(resolver, tree)
        } catch (_: Exception) {
            throw Refusal(strings.folderPickSubfolder)
        }.let { Folders(it, tree.toString(), it.root, drafts, strings) }

        private const val ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        fun keep(resolver: ContentResolver, tree: Uri) = resolver.takePersistableUriPermission(tree, ACCESS)
        fun release(resolver: ContentResolver, tree: Uri) {
            val _ = runCatching { resolver.releasePersistableUriPermission(tree, ACCESS) }
        }
    }
}
