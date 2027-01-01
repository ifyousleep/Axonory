package com.ifyou.axonory.storage

import com.ifyou.axonory.vault.DocumentId
import com.ifyou.axonory.vault.Paths
import kotlin.text.CharacterCodingException

internal enum class EditorMode { BODY, SOURCE }

internal data class EditorInput(val mode: EditorMode, val buffer: String)

/** The whole file that a save is about to publish, and the revision that it gets. */
internal data class PreparedSave(val operation: String, val markdown: String)

/** Managed IDs live in the owning vault namespace. Plain files carry their source identity instead. */
internal sealed interface CheckpointBinding {
    val identity: String
    val path: String

    /** The revision is the one that the base was read from. */
    data class Managed(override val identity: String, override val path: String, val revision: String) : CheckpointBinding
    data class Plain(override val identity: String, override val path: String) : CheckpointBinding
}

/** Unsaved text of an editor together with the text it was made from.
 * A save of a managed note also keeps its exact result here, so that a retry needs neither the clock nor a new rendering. */
internal data class DocumentCheckpoint(
    val binding: CheckpointBinding,
    val base: String,
    val editor: EditorInput,
    val prepared: PreparedSave? = null,
) {
    init {
        requireNotNull(Paths.document(binding.identity, binding.path))
        if (binding is CheckpointBinding.Managed) {
            require(validId(binding.identity) && validId(binding.revision))
            prepared?.let { require(validId(it.operation) && it.operation != binding.revision) }
        } else {
            require(prepared == null)
        }
    }

    /** The text that the editor was opened with. */
    val note: Note get() = Note(base, editor.mode == EditorMode.SOURCE)

    /** The text that the prepared save leaves in the editor, in the mode that it was typed in. */
    fun saved(): Note = note.let { it.reopened(checkNotNull(prepared).markdown, it.render(editor.buffer)) }

    /** The row is as the editor left it, and so is its text. */
    fun waits(row: Entry, hash: String) = binds(row) && revision == row.revision && hash == row.hash

    /** The prepared save is what the row says. Nothing else can vouch for that, not even the same text. */
    fun committed(row: Entry) = binds(row) && prepared?.operation == row.revision

    fun binds(row: Entry) = binding is CheckpointBinding.Managed && binding.identity == row.id && binding.path == row.path

    val revision get() = (binding as CheckpointBinding.Managed).revision
}

/** Unsaved text as it lies on the device. The data is what the next write expects to find. */
internal class Draft(val record: DocumentCheckpoint, val data: String = CheckpointCodec.encode(record)) {
    companion object {
        /** Damaged or unknown data is refused and stays where it is. */
        fun read(data: String) = Draft(requireNotNull(CheckpointCodec.decode(data)), data)
    }
}

internal fun Note.input(buffer: String) = EditorInput(if (source) EditorMode.SOURCE else EditorMode.BODY, buffer)

internal fun Note.draft(id: DocumentId, buffer: String) =
    Draft(DocumentCheckpoint(CheckpointBinding.Plain(id.vault, id.path), registered, input(buffer)))

/** AXC1 binding mode, then seven byte counts ('-' means absent).
 * Raw slices in that order, followed by 64 lowercase hex characters covering everything preceding them. */
internal object CheckpointCodec {
    const val LIMIT = 16 * 1024 * 1024
    private const val HEADER_LIMIT = 128
    private const val CHECKSUM = 64

    fun encode(record: DocumentCheckpoint): String {
        val (binding, base, editor, prepared) = record
        val managed = binding as? CheckpointBinding.Managed
        val kind = if (managed == null) "plain" else "managed"
        val fields = listOf(
            binding.identity,
            binding.path,
            managed?.revision,
            base,
            editor.buffer,
            prepared?.operation,
            prepared?.markdown,
        )
        val sizes = fields.map { it?.size() }
        require(sizes[BASE].fits() && sizes[TARGET].fits())
        val header = "AXC1 $kind ${editor.mode} ${sizes.joinToString(" ") { it?.toString() ?: "-" }}\n"
        require(header.length <= HEADER_LIMIT && header.length + sizes.sumOf { it?.toLong() ?: 0L } <= LIMIT - CHECKSUM)
        // Near the limit a builder that grows would hold the whole record twice.
        val payload = buildString(header.length + fields.sumOf { it?.length ?: 0 }) {
            append(header)
            for (field in fields) if (field != null) append(field)
        }
        return payload + sha256(payload.encodeToByteArray())
    }

    private fun Int?.fits() = this == null || this <= NOTE_LIMIT

    private fun String.size(): Int {
        require(length <= LIMIT)
        return encodeToByteArray(throwOnInvalidSequence = true).size
    }

    /** Null denotes damaged or unsupported data. The caller must retain the original. */
    fun decode(data: String): DocumentCheckpoint? = try {
        if (data.length > LIMIT) null else read(data.encodeToByteArray(throwOnInvalidSequence = true))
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
        require(header.size == FIRST + FIELDS && header[0] == "AXC1")
        var at = newline + 1
        val fields = List(FIELDS) { index ->
            val token = header[FIRST + index]
            if (token == "-") return@List null
            val size = token.toInt()
            val limit = if (index == BASE || index == TARGET) NOTE_LIMIT else LIMIT
            require(token == size.toString() && size in 0..minOf(limit, end - at))
            bytes.decodeToString(at, at + size, true).also { at += size }
        }
        require(at == end && sha256(bytes.copyOf(end)) == bytes.decodeToString(end, bytes.size, true))
        val (id, path, revision, base, buffer) = fields
        val binding = when (header[1]) {
            "managed" -> CheckpointBinding.Managed(requireNotNull(id), requireNotNull(path), requireNotNull(revision))
            "plain" -> CheckpointBinding.Plain(requireNotNull(id), requireNotNull(path)).also { require(revision == null) }
            else -> errorFormat()
        }
        val operation = fields[OPERATION]
        val target = fields[TARGET]
        require((operation == null) == (target == null))
        return DocumentCheckpoint(
            binding,
            requireNotNull(base),
            EditorInput(EditorMode.valueOf(header[2]), requireNotNull(buffer)),
            if (operation == null || target == null) null else PreparedSave(operation, target),
        )
    }

    /** Where the counts begin in the header, how many there are, and those with rules of their own. */
    private const val FIRST = 3
    private const val FIELDS = 7
    private const val BASE = 3
    private const val OPERATION = 5
    private const val TARGET = 6

    private fun errorFormat(): Nothing = throw IllegalArgumentException("Unknown checkpoint field")
}
