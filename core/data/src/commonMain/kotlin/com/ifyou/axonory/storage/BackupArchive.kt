package com.ifyou.axonory.storage

import com.ifyou.axonory.notes.BackupOmission
import com.ifyou.axonory.notes.OmissionKind
import com.ifyou.axonory.vault.Paths

/** The bytes of a backup. The platform opens one file, and nothing else can be reached through it. */
interface BackupSource {
    val size: Long

    /** Exactly count bytes. A shorter answer means the same as an exception. */
    @Throws(Exception::class)
    fun read(offset: Long, count: Int): ByteArray
}

/** Stops a check or a restoration. */
internal class Unfit(val issue: BackupIssue, val path: String? = null) : Exception()

internal fun fit(ok: Boolean, issue: BackupIssue, path: String? = null) {
    if (!ok) throw Unfit(issue, path)
}

/** Names in a backup. Every other name is refused, so nothing that is private to the app can slip in. */
internal object BackupNames {
    const val MANIFEST = "axonory-backup.txt"

    /** All rows of the registry as one text in the format of the file index. */
    const val REGISTRY = "registry"
    const val THOUGHT = "drafts/${VaultFolder.THOUGHT_DRAFT}"

    /** Where a note, an attachment or the text of a deleted note lies. */
    fun content(row: Entry) = if (row.live) "notes/${row.path}" else "service/${row.id}.trash"
    fun previous(row: Entry) = "service/${row.id}.${row.backup}"
    fun draft(row: Entry) = "drafts/${row.draft}"

    /** Resolve canonical names in manifest order, without parsing service filenames in either UI. */
    fun describe(rows: List<Entry>, missing: Set<String>): List<BackupOmission> {
        if (missing.isEmpty()) return emptyList()
        val byName = mutableMapOf<String, BackupOmission>()
        for (row in rows) {
            if (row.kind == GONE || row.kind == "dir") continue
            val name = content(row)
            if (name in missing) {
                val kind = when (row.kind) {
                    DELETED -> OmissionKind.TRASH
                    "bin" -> OmissionKind.ATTACHMENT
                    else -> OmissionKind.NOTE
                }
                byName[name] = BackupOmission(name, row.path, kind)
            }
            if (row.backup != "-") {
                val slot = previous(row)
                if (slot in missing) byName[slot] = BackupOmission(slot, row.path, OmissionKind.PREVIOUS)
            }
        }
        return missing.map(byName::getValue)
    }

    /** What the storage ports accept in one piece. */
    fun limit(name: String) = if (name == REGISTRY || name.startsWith("drafts/")) VaultFolder.REGISTRY_LIMIT else NOTE_LIMIT
}

/** The list of a backup: its version, the digest of the rest, whether drafts were taken, and every other file with its digest. */
internal class BackupManifest private constructor(val drafts: Boolean, val files: Map<String, File>, val missing: Set<String>) {
    class File(val digest: String, val size: Int)

    companion object {
        const val VERSION = "AXB1"

        /** All versions start with this. */
        const val FAMILY = "AXB"
        const val OMITTED = "incomplete\t"
        const val DRAFTS = "drafts"
        const val NO_DRAFTS = "no drafts"
        val digest = Regex("[0-9a-f]{64}")

        /** Null for a text that is damaged. */
        fun decode(text: String): BackupManifest? = runCatching {
            require(text.substringBefore('\n') == VERSION)
            val lines = opened(text.substringAfter('\n')) { sha256(it.encodeToByteArray()) }.split('\n')
            require(lines[0] == DRAFTS || lines[0] == NO_DRAFTS)
            val files = LinkedHashMap<String, File>(lines.size * 2)
            val missing = linkedSetOf<String>()
            for (i in 1 until lines.size) {
                if (lines[i].startsWith(OMITTED)) {
                    require(files.isEmpty() && missing.add(lines[i].removePrefix(OMITTED)))
                    continue
                }
                val (sum, size, name) = lines[i].split('\t').also { require(it.size == 3) }
                require(digest.matches(sum) && size.toInt() >= 0)
                require(files.put(name, File(sum, size.toInt())) == null)
            }
            BackupManifest(lines[0] == DRAFTS, files, missing)
        }.getOrNull()
    }
}

private const val LOCAL = 30
private const val LOCAL_CRC = 14
private const val CENTRAL = 46
private const val END = 22

/** Version, flags, method, date, checksum, sizes and the length of the name stand in both headers in the same order. */
private const val SHARED = 26
private const val LINK = 0xA000
private const val REGULAR = 0x8000
private const val DIRECTORY = 0x10

/** A file name is UTF-8. */
internal const val UTF8 = 0x0800

/** What a program has to understand: version 2.0 of ZIP. */
internal const val NEEDED = 20

/** The first day that ZIP knows, at midnight. When a backup was made is no part of it. */
internal const val NO_TIME = 0x00210000L

internal const val LIST_LIMIT = 32 * 1024 * 1024

/** The largest values that stand for themselves. ZIP64 is another format to us. */
internal const val MOST_FILES = 0xfffe
internal const val MOST_BYTES = 0xfffffffeL

private fun ByteArray.short(at: Int) = (this[at].toInt() and 0xff) or ((this[at + 1].toInt() and 0xff) shl 8)
private fun ByteArray.int(at: Int) = short(at).toLong() or (short(at + 2).toLong() shl 16)

private val CRC =
    IntArray(256) { start -> (0 until 8).fold(start) { value, _ -> (value ushr 1) xor (0xedb88320.toInt() and -(value and 1)) } }

/** The checksum that every program for ZIP compares. */
internal fun crc32(bytes: ByteArray): Long {
    var value = -1
    for (byte in bytes) value = CRC[(value xor byte.toInt()) and 0xff] xor (value ushr 8)
    return value.inv().toLong() and 0xffffffffL
}

/** An ordinary ZIP, so that any program can take the notes out of it, but in one strict shape: whole files without
 * compression, one directly behind the other in the order of the list at the end, and no other bytes anywhere.
 * So nothing can be hidden, overlap or grow while it is read. The first file is the manifest.
 * Its own checksums are compared, too: other programs refuse a file with a wrong one, and a backup has to be of use to them. */
internal class BackupArchive(private val source: BackupSource) {
    /** The header is the one that has to stand before the bytes. */
    private class Item(val start: Long, val header: ByteArray, val size: Int)

    private val items: Map<String, Item>
    val names: Set<String> get() = items.keys

    init {
        checkVersion()
        items = list()
    }

    fun size(name: String) = items.getValue(name).size
    fun bytes(name: String): ByteArray {
        val item = items.getValue(name)
        fit(read(item.start, item.header.size).contentEquals(item.header), BackupIssue.DAMAGED, name)
        return read(item.start + item.header.size, item.size).also {
            fit(crc32(it) == item.header.int(LOCAL_CRC), BackupIssue.CHECKSUM, name)
        }
    }

    private fun read(offset: Long, count: Int): ByteArray {
        fit(offset >= 0 && offset + count <= source.size, BackupIssue.DAMAGED)
        val bytes = runCatching { source.read(offset, count) }.getOrNull()
        fit(bytes?.size == count, BackupIssue.UNREADABLE)
        return checkNotNull(bytes)
    }

    /** Whatever a later version changes, it still begins with this file and this file with its version. */
    private fun checkVersion() {
        val name = BackupNames.MANIFEST.encodeToByteArray()
        val start = LOCAL + name.size
        fit(source.size >= start, BackupIssue.NOT_A_BACKUP)
        val head = read(0, start)
        val own = head.int(0) == 0x04034b50L && head.short(26) == name.size && head.short(28) == 0 &&
            head.copyOfRange(LOCAL, start).contentEquals(name)
        fit(own, BackupIssue.NOT_A_BACKUP)
        val line = read(start.toLong(), minOf(source.size - start, 16L).toInt()).decodeToString().substringBefore('\n')
        fit(line.startsWith(BackupManifest.FAMILY), BackupIssue.NOT_A_BACKUP)
        fit(line == BackupManifest.VERSION, BackupIssue.UNKNOWN_VERSION)
    }

    private fun list(): Map<String, Item> {
        fit(source.size <= MOST_BYTES, BackupIssue.LIMIT)
        val from = source.size - END
        val end = read(from, END)
        // No comment and no parts, so the end is where it is looked for.
        fit(end.int(0) == 0x06054b50L && end.int(4) == 0L && end.short(20) == 0, BackupIssue.DAMAGED)
        val count = end.short(10)
        val size = end.int(12)
        val start = end.int(16)
        fit(count in 1..MOST_FILES && size <= LIST_LIMIT, BackupIssue.LIMIT)
        fit(end.short(8) == count && start + size == from, BackupIssue.DAMAGED)
        val list = read(start, size.toInt())
        val found = LinkedHashMap<String, Item>(count * 2)
        val keys = HashSet<String>(count * 2)
        var at = 0
        var next = 0L
        repeat(count) {
            fit(at + CENTRAL <= list.size && list.int(at) == 0x02014b50L, BackupIssue.DAMAGED)
            val length = list.short(at + 28)
            val behind = at + CENTRAL + length
            fit(behind <= list.size, BackupIssue.DAMAGED)
            val name = runCatching { list.decodeToString(at + CENTRAL, behind, throwOnInvalidSequence = true) }.getOrNull()
            fit(name != null && name.isNotEmpty() && Paths.validFolder(name), BackupIssue.BAD_NAME, name)
            val own = checkNotNull(name)
            checkKind(own, list.int(at + 38))
            fit(keys.add(nameKey(own)), BackupIssue.COLLISION, own)
            // Neither packed nor encrypted, no additions, and in its place.
            fit(list.short(at + 6) == NEEDED && list.int(at + 12) == NO_TIME, BackupIssue.DAMAGED, own)
            val plain = list.short(at + 8) == UTF8 && list.short(at + 10) == 0 && list.int(at + 20) == list.int(at + 24) &&
                list.int(at + 30) == 0L && list.short(at + 34) == 0
            fit(plain && list.int(at + 42) == next, BackupIssue.DAMAGED, own)
            val bytes = list.int(at + 24)
            fit(bytes <= if (own == BackupNames.MANIFEST) VaultFolder.REGISTRY_LIMIT else BackupNames.limit(own), BackupIssue.LIMIT, own)
            val header = byteArrayOf(0x50, 0x4b, 3, 4) + list.copyOfRange(at + 6, at + 6 + SHARED) + list.copyOfRange(at + CENTRAL, behind)
            found[own] = Item(next, header, bytes.toInt())
            next += header.size + bytes
            at = behind
        }
        fit(at == list.size && next == start && found.keys.first() == BackupNames.MANIFEST, BackupIssue.DAMAGED)
        return found
    }

    private fun checkKind(name: String, attributes: Long) {
        val mode = (attributes shr 16).toInt() and 0xf000
        fit(mode == 0 || mode == REGULAR, if (mode == LINK) BackupIssue.LINK else BackupIssue.UNEXPECTED, name)
        fit(attributes.toInt() and DIRECTORY == 0, BackupIssue.UNEXPECTED, name)
    }
}
