package com.ifyou.axonory.contract

import com.ifyou.axonory.storage.BackupSource

/** One file of a backup. The attributes are those of ZIP, where the mode of Unix takes the upper half. */
class Packed(val name: String, val bytes: ByteArray, val attributes: Long = 0)

/** Writes the format of ADR 0006 without the code that reads it. It is for tests: the files have to belong together already.
 * How a vault that is in use gives up such files is decided with the single owner of its writes.
 * Sum is the SHA-256 of the platform in lowercase hex. */
class BackupWriter(private val sum: (ByteArray) -> String) {
    fun sealed(body: String) = sum(body.encodeToByteArray()) + "\n" + body

    fun manifest(files: List<Packed>, drafts: Boolean = true, version: String = "AXB1", missing: List<String> = emptyList()) = Packed(
        "axonory-backup.txt",
        buildString {
            append(version).append('\n')
            append(
                sealed(
                    buildString {
                        append(if (drafts) "drafts" else "no drafts")
                        for (name in missing) append("\nincomplete\t$name")
                        for (file in files) append("\n${sum(file.bytes)}\t${file.bytes.size}\t${file.name}")
                    },
                ),
            )
        }.encodeToByteArray(),
    )

    fun write(files: List<Packed>, drafts: Boolean = true) = zip(listOf(manifest(files, drafts)) + files)

    /** Uncompressed files in this order. */
    fun zip(files: List<Packed>): ByteArray {
        val body = Bytes()
        val list = Bytes()
        for (file in files) {
            val name = file.name.encodeToByteArray()
            val start = body.size
            val shared = Bytes().apply {
                short(20)
                short(0x0800)
                short(0)
                // The first day that ZIP knows. The time of a backup is no part of it.
                int(0x00210000)
                int(crc(file.bytes))
                int(file.bytes.size.toLong())
                int(file.bytes.size.toLong())
                short(name.size)
                short(0)
            }.all()
            body.int(0x04034b50)
            body.add(shared)
            body.add(name)
            body.add(file.bytes)
            list.int(0x02014b50)
            // Made by Unix, so that other programs understand the mode.
            list.short(0x0314)
            list.add(shared)
            list.short(0)
            list.short(0)
            list.short(0)
            list.int(file.attributes)
            list.int(start.toLong())
            list.add(name)
        }
        val start = body.size
        body.add(list.all())
        body.int(0x06054b50)
        body.int(0)
        body.short(files.size)
        body.short(files.size)
        body.int(list.size.toLong())
        body.int(start.toLong())
        body.short(0)
        return body.all()
    }

    private class Bytes {
        private var data = ByteArray(1024)
        var size = 0
            private set

        fun add(bytes: ByteArray) {
            if (size + bytes.size > data.size) data = data.copyOf(maxOf(data.size * 2, size + bytes.size))
            bytes.copyInto(data, size)
            size += bytes.size
        }
        fun short(value: Int) = add(byteArrayOf(value.toByte(), (value ushr 8).toByte()))
        fun int(value: Long) {
            short(value.toInt() and 0xffff)
            short((value ushr 16).toInt() and 0xffff)
        }
        fun all() = data.copyOf(size)
    }

    private companion object {
        val table = LongArray(256) { start ->
            (0 until 8).fold(start.toLong()) { value, _ -> if (value and 1L == 1L) (value ushr 1) xor 0xedb88320L else value ushr 1 }
        }
        fun crc(bytes: ByteArray) =
            bytes.fold(0xffffffffL) { value, byte -> table[((value xor byte.toLong()) and 0xff).toInt()] xor (value ushr 8) } xor
                0xffffffffL
    }
}

/** A backup in memory. Remembers the largest piece that was asked for. */
class MemorySource(private val bytes: ByteArray) : BackupSource {
    var largest = 0
        private set
    override val size = bytes.size.toLong()
    override fun read(offset: Long, count: Int): ByteArray {
        largest = maxOf(largest, count)
        return bytes.copyOfRange(offset.toInt(), offset.toInt() + count)
    }
}
