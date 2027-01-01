package com.ifyou.axonory.storage

/** No live vault, owner or editor reference survives this boundary. */
class FrozenBackup internal constructor(
    private val parts: List<Part>,
    private val spool: BackupSource,
    private val drafts: Boolean,
    val missing: List<String>,
) {
    private fun manifest(): ByteArray {
        val body = buildString {
            append(if (drafts) BackupManifest.DRAFTS else BackupManifest.NO_DRAFTS)
            for (name in missing) append('\n').append(BackupManifest.OMITTED).append(name)
            for (part in parts) {
                append('\n').append(part.digest).append('\t').append(part.size).append('\t').append(part.name)
            }
        }
        val text = sealed(body) { sha256(it.encodeToByteArray()) }
        return "${BackupManifest.VERSION}\n$text".encodeToByteArray()
    }

    /** The caller owns both temporary files. Publish only a successful result, using exclusive creation. */
    fun pack(target: BackupBuffer, proceed: () -> Boolean): BackupCheck = try {
        fit(target.size == 0L, BackupIssue.NOT_EMPTY)
        val zip = StoredZip(target)
        val list = manifest()
        fit(list.size <= VaultFolder.REGISTRY_LIMIT, BackupIssue.LIMIT, BackupNames.MANIFEST)
        zip.add(BackupNames.MANIFEST, list)
        for (part in parts) {
            fit(proceed(), BackupIssue.CANCELLED)
            val bytes = spool.read(part.offset, part.size)
            fit(sha256(bytes) == part.digest, BackupIssue.CHECKSUM, part.name)
            zip.add(part.name, bytes)
        }
        zip.finish()
        Backup.check(object : BackupSource by target {
            override fun read(offset: Long, count: Int): ByteArray {
                fit(proceed(), BackupIssue.CANCELLED)
                return target.read(offset, count)
            }
        }).let { if (proceed()) it else BackupCheck(null, BackupProblem(BackupIssue.CANCELLED)) }
    } catch (e: Unfit) {
        BackupCheck(null, BackupProblem(e.issue, e.path))
    } catch (_: Exception) {
        BackupCheck(null, BackupProblem(BackupIssue.NOT_WRITTEN))
    }
}

private class StoredZip(private val out: BackupBuffer) {
    private class Record(val start: Long, val header: ByteArray, val name: ByteArray)
    private val records = mutableListOf<Record>()
    private var directory = 0L

    private class Header(size: Int) {
        val bytes = ByteArray(size)
        private var at = 0
        fun short(value: Int) {
            bytes[at++] = value.toByte()
            bytes[at++] = (value ushr 8).toByte()
        }
        fun int(value: Long) {
            short(value.toInt())
            short((value ushr 16).toInt())
        }
    }

    fun add(path: String, data: ByteArray) {
        val name = path.encodeToByteArray()
        directory += 46 + name.size
        fit(name.size <= 0xffff && directory <= LIST_LIMIT, BackupIssue.LIMIT, path)
        fit(out.size + 30 + name.size + data.size + directory + 22 <= MOST_BYTES, BackupIssue.LIMIT, path)
        val header = Header(26).apply {
            short(NEEDED)
            short(UTF8)
            short(0)
            int(NO_TIME)
            int(crc32(data))
            int(data.size.toLong())
            int(data.size.toLong())
            short(name.size)
            short(0)
        }.bytes
        records += Record(out.size, header, name)
        out.append(byteArrayOf(0x50, 0x4b, 3, 4) + header + name)
        out.append(data)
    }

    fun finish() {
        val start = out.size
        for (record in records) {
            val prefix = byteArrayOf(0x50, 0x4b, 1, 2, 20, 3)
            val offset = Header(4).apply { int(record.start) }.bytes
            out.append(prefix + record.header + ByteArray(10) + offset + record.name)
        }
        out.append(
            Header(22).apply {
                int(0x06054b50)
                int(0)
                short(records.size)
                short(records.size)
                int(directory)
                int(start)
                short(0)
            }.bytes,
        )
    }
}
