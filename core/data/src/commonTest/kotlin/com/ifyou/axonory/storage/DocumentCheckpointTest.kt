package com.ifyou.axonory.storage

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class DocumentCheckpointTest {
    private val id = "11111111-1111-4111-8111-111111111111"
    private val revision = "22222222-2222-4222-8222-222222222222"
    private val operation = "33333333-3333-4333-8333-333333333333"
    private val managed = CheckpointBinding.Managed(id, "🌲.md", revision)
    private val editing = DocumentCheckpoint(managed, SaveIntent.EDIT, "", EditorInput(EditorMode.BODY, "🌲"))
    private val saved = PreparedSave(operation, "\uFEFF---\r\nx: '🌲'\r\n---\r\n")

    private fun roundTrip(record: DocumentCheckpoint) {
        assertEquals(record, CheckpointCodec.decode(CheckpointCodec.encode(record)))
    }

    @Test fun exactInputAndResultAreIndependent() {
        for (binding in listOf(managed, CheckpointBinding.Plain("file:///🌲", "dir/a.md"))) {
            for (mode in EditorMode.entries) {
                val draft = editing.copy(binding = binding, base = "\uFEFFx\r\n", editor = EditorInput(mode, ""))
                roundTrip(draft)
                roundTrip(draft.copy(prepared = saved))
            }
        }
        roundTrip(editing.copy(editor = null, prepared = saved.copy(markdown = "")))
        roundTrip(DocumentCheckpoint(managed.copy(revision = null), SaveIntent.AUTHOR, null, null, saved))
        roundTrip(DocumentCheckpoint(managed, SaveIntent.PRESERVE, "x", null, saved))
    }

    private fun signed(payload: ByteArray) = payload + sha256(payload).encodeToByteArray()

    @Test fun framingAndBindingMustBeValidEvenWithACorrectChecksum() {
        val header = "AXC1 editing EDIT managed BODY 36 7 36 0 4 - -\n"
        val payload = header + id + managed.path + revision + "🌲"
        assertEquals(payload, CheckpointCodec.encode(editing).decodeToString().dropLast(64))
        for ((from, to) in listOf(
            "AXC1" to "AXC2", "editing" to "prepared", "EDIT" to "AUTHOR", "managed" to "plain",
            "BODY" to "-", "BODY" to "other", "0 4" to "- 4", "0 4" to "0 -", "0 4" to "1 3",
            "0 4" to "0 -1", "0 4" to "0 04", "0 4" to "0 4294967300", "0 4" to "0 2147483647",
            "0 4" to "0 3", "0 4" to "0 5", revision to "x".repeat(36), id to "y".repeat(36), "🌲.md" to "../a.md",
        )) {
            assertNull(CheckpointCodec.decode(signed(payload.replaceFirst(from, to).encodeToByteArray())), to)
        }
        val invalid = payload.encodeToByteArray()
        invalid[invalid.lastIndex] = -1
        assertNull(CheckpointCodec.decode(signed(invalid)))
        assertNull(CheckpointCodec.decode(signed(ByteArray(129))))
        assertNull(CheckpointCodec.decode("SB2 0 0\n".encodeToByteArray()))
    }

    @Test fun corruptionTruncationAndTrailingBytesAreRejected() {
        val bytes = CheckpointCodec.encode(editing.copy(prepared = saved))
        for (length in bytes.indices) assertNull(CheckpointCodec.decode(bytes.copyOf(length)))
        assertNull(CheckpointCodec.decode(bytes + 0.toByte()))
        for (at in listOf(0, bytes.size - 65, bytes.lastIndex)) {
            val broken = bytes.copyOf()
            broken[at] = (broken[at].toInt() xor 1).toByte()
            assertNull(CheckpointCodec.decode(broken))
        }
        assertFailsWith<IllegalArgumentException> { editing.copy(prepared = saved.copy(operation = revision)) }
        assertFailsWith<IllegalArgumentException> { editing.copy(editor = null) }
    }

    @Test fun noteLimitsAreIndependentOfDraftAndMeasuredInBytes() {
        val note = "é".repeat(NOTE_LIMIT / 2)
        roundTrip(editing.copy(base = note, prepared = saved.copy(markdown = note)))
        val over = note + "x"
        assertFailsWith<IllegalArgumentException> { CheckpointCodec.encode(editing.copy(base = over)) }
        assertFailsWith<IllegalArgumentException> { CheckpointCodec.encode(editing.copy(prepared = saved.copy(markdown = over))) }
        val data = "AXC1 editing EDIT managed BODY 36 7 36 ${NOTE_LIMIT + 1} 0 - -\n$id${managed.path}$revision$over"
        assertNull(CheckpointCodec.decode(signed(data.encodeToByteArray())))
    }

    @Test fun unsavedBufferCanFillTheRecordIncludingFraming() {
        val overhead = CheckpointCodec.encode(editing).size - 4 + 7 // eight decimal digits instead of one
        val buffer = "a".repeat(CheckpointCodec.LIMIT - overhead)
        val record = editing.copy(editor = EditorInput(EditorMode.BODY, buffer))
        val bytes = CheckpointCodec.encode(record)
        assertEquals(CheckpointCodec.LIMIT, bytes.size)
        assertEquals(record, CheckpointCodec.decode(bytes))
        assertNull(CheckpointCodec.decode(bytes + 0.toByte()))
        assertFailsWith<IllegalArgumentException> {
            CheckpointCodec.encode(record.copy(editor = EditorInput(EditorMode.BODY, buffer + "x")))
        }
    }
}
