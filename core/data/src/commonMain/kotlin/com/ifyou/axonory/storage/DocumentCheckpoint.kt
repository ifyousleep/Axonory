package com.ifyou.axonory.storage

import com.ifyou.axonory.vault.Paths
import kotlin.text.CharacterCodingException

internal enum class EditorMode { BODY, SOURCE }

internal data class EditorInput(val mode: EditorMode, val buffer: String)
internal data class PreparedSave(val operation: String, val markdown: String)

/** Managed IDs live in the owning vault namespace. Plain files carry their source identity instead. */
internal sealed interface CheckpointBinding {
    val identity: String
    val path: String

    data class Managed(override val identity: String, override val path: String, val revision: String?) : CheckpointBinding
    data class Plain(override val identity: String, override val path: String) : CheckpointBinding
}

internal data class DocumentCheckpoint(
    val binding: CheckpointBinding,
    val intent: SaveIntent,
    val base: String?,
    val editor: EditorInput?,
    val prepared: PreparedSave? = null,
) {
    init {
        requireNotNull(Paths.document(binding.identity, binding.path))
        if (binding is CheckpointBinding.Managed) {
            require(validId(binding.identity))
            require((binding.revision == null) == (base == null))
            binding.revision?.let { require(validId(it) && it != prepared?.operation) }
        } else {
            require(base != null && editor != null)
        }
        prepared?.let { require(validId(it.operation)) }
        require(editor != null || prepared != null)
        if (editor != null) require(base != null && intent == SaveIntent.EDIT)
        if (intent != SaveIntent.PRESERVE) require((intent == SaveIntent.AUTHOR) == (base == null))
    }
}

/** AXC1 phase intent binding mode, then seven byte counts ('-' means absent).
 * Raw slices in that order, followed by 64 lowercase hex characters covering everything preceding them. */
internal object CheckpointCodec {
    const val LIMIT = 16 * 1024 * 1024
    private const val HEADER_LIMIT = 128
    private const val CHECKSUM = 64

    fun encode(record: DocumentCheckpoint): ByteArray {
        val (binding, intent, base, editor, prepared) = record
        val managed = binding as? CheckpointBinding.Managed
        val phase = if (prepared == null) "editing" else "prepared"
        val kind = if (managed == null) "plain" else "managed"
        val mode = editor?.mode?.name ?: "-"
        val fields = listOf(
            binding.identity.bytes(),
            binding.path.bytes(),
            managed?.revision?.bytes(),
            base?.bytes(NOTE_LIMIT),
            editor?.buffer?.bytes(),
            prepared?.operation?.bytes(),
            prepared?.markdown?.bytes(NOTE_LIMIT),
        )
        val lengths = fields.joinToString(" ") { it?.size?.toString() ?: "-" }
        val header = "AXC1 $phase $intent $kind $mode $lengths\n".encodeToByteArray()
        val end = header.size + fields.sumOf { it?.size ?: 0 }
        require(header.size <= HEADER_LIMIT && end <= LIMIT - CHECKSUM)
        val result = ByteArray(end + CHECKSUM)
        var at = 0
        for (field in listOf(header) + fields) {
            if (field == null) continue
            field.copyInto(result, at)
            at += field.size
        }
        sha256(result.copyOf(end)).encodeToByteArray().copyInto(result, end)
        return result
    }

    private fun String.bytes(limit: Int = LIMIT): ByteArray {
        require(length <= limit)
        return encodeToByteArray(throwOnInvalidSequence = true).also { require(it.size <= limit) }
    }

    /** Null denotes damaged or unsupported data. The caller must retain the original. */
    fun decode(bytes: ByteArray): DocumentCheckpoint? = try {
        read(bytes)
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: CharacterCodingException) {
        null
    }

    private fun read(bytes: ByteArray): DocumentCheckpoint {
        require(bytes.size in CHECKSUM + 1..LIMIT)
        val end = bytes.size - CHECKSUM
        val newline = (0 until minOf(HEADER_LIMIT, end)).firstOrNull { bytes[it] == 10.toByte() } ?: errorFormat()
        val header = bytes.decodeToString(0, newline, true).split(' ')
        require(header.size == 12 && header[0] == "AXC1")
        var at = newline + 1
        fun field(index: Int, limit: Int = LIMIT): String? {
            val token = header[index]
            if (token == "-") return null
            val size = token.toInt()
            require(token == size.toString() && size in 0..minOf(limit, end - at))
            return bytes.decodeToString(at, at + size, true).also { at += size }
        }
        val id = requireNotNull(field(5))
        val path = requireNotNull(field(6))
        val revision = field(7, 36)
        val base = field(8, NOTE_LIMIT)
        val buffer = field(9)
        val operation = field(10, 36)
        val target = field(11, NOTE_LIMIT)
        require(at == end && sha256(bytes.copyOf(end)) == bytes.decodeToString(end, bytes.size, true))
        val binding = when (header[3]) {
            "managed" -> CheckpointBinding.Managed(id, path, revision)
            "plain" -> CheckpointBinding.Plain(id, path).also { require(revision == null) }
            else -> errorFormat()
        }
        val editor = buffer?.let { EditorInput(EditorMode.valueOf(header[4]), it) }
        require(editor != null || header[4] == "-")
        val prepared = when (header[1]) {
            "editing" -> null.also { require(operation == null && target == null) }
            "prepared" -> PreparedSave(requireNotNull(operation), requireNotNull(target))
            else -> errorFormat()
        }
        return DocumentCheckpoint(binding, SaveIntent.valueOf(header[2]), base, editor, prepared)
    }

    private fun errorFormat(): Nothing = throw IllegalArgumentException("Unknown checkpoint field")
}
