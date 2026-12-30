package com.ifyou.axonory.e2ee

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/** Fixed fields in big-endian order. Everything of variable length has its length in front. */
class Writer {
    private val out = ByteArrayOutputStream()

    fun raw(bytes: ByteArray) = apply { out.write(bytes) }

    fun raw(id: Id) = raw(id.bytes)

    fun u8(value: Int) = apply { out.write(value) }

    fun u32(value: Int) = raw(ByteBuffer.allocate(4).putInt(value).array())

    fun u64(value: Long) = raw(ByteBuffer.allocate(8).putLong(value).array())

    fun blob(bytes: ByteArray) = u32(bytes.size).raw(bytes)

    fun text(value: String) = blob(value.encodeToByteArray())

    fun bytes(): ByteArray = out.toByteArray()
}

class Malformed(message: String) : Exception(message)

/** Lengths are checked against what is left before anything is allocated. */
class Reader(private val content: ByteArray) {
    private var at = 0
    val left get() = content.size - at

    fun raw(size: Int): ByteArray {
        if (size < 0 || size > left) throw Malformed("length")
        at += size
        return content.copyOfRange(at - size, at)
    }

    fun id(size: Int) = Id(raw(size))

    fun u8() = raw(1).single().toInt() and 0xff

    fun u32(): Int = ByteBuffer.wrap(raw(4)).int

    fun u64(): Long = ByteBuffer.wrap(raw(8)).long.also { if (it < 0) throw Malformed("number") }

    fun blob() = raw(u32())

    fun text(): String = try {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(blob())).toString()
    } catch (_: java.nio.charset.CharacterCodingException) {
        throw Malformed("text")
    }

    /** [size] is the least that one entry takes, so a wrong count cannot allocate more than was received. */
    fun <T> list(size: Int, entry: Reader.() -> T): List<T> {
        val count = u32()
        if (count < 0 || count > left / size) throw Malformed("count")
        return List(count) { entry() }
    }

    fun end() {
        if (left != 0) throw Malformed("trailing")
    }
}

fun joined(label: String, vararg parts: ByteArray): ByteArray {
    val writer = Writer().text(LABEL + label)
    parts.forEach(writer::blob)
    return writer.bytes()
}
