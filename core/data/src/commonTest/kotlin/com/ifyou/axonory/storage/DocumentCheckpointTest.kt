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
    private val editing = DocumentCheckpoint(managed, "", EditorInput(EditorMode.BODY, "🌲"))
    private val saved = PreparedSave(operation, "\uFEFF---\r\nx: '🌲'\r\n---\r\n")

    private fun roundTrip(record: DocumentCheckpoint) {
        assertEquals(record, CheckpointCodec.decode(CheckpointCodec.encode(record)))
    }

    @Test fun exactInputAndResultAreIndependent() {
        for (mode in EditorMode.entries) {
            val draft = editing.copy(base = "\uFEFFx\r\n", editor = EditorInput(mode, ""))
            roundTrip(draft)
            roundTrip(draft.copy(prepared = saved))
            roundTrip(draft.copy(prepared = saved.copy(markdown = "")))
            roundTrip(draft.copy(binding = CheckpointBinding.Plain("file:///🌲", "dir/a.md")))
        }
    }

    private fun signed(payload: String) = payload + sha256(payload.encodeToByteArray())

    @Test fun framingAndBindingMustBeValidEvenWithACorrectChecksum() {
        val header = "AXC1 managed BODY 36 7 36 0 4 - -\n"
        val payload = header + id + managed.path + revision + "🌲"
        assertEquals(payload, CheckpointCodec.encode(editing).dropLast(64))
        for ((from, to) in listOf(
            "AXC1" to "AXC2", "managed" to "plain", "managed" to "other", "- -" to "- 0", "36 0" to "- 0",
            "BODY" to "-", "BODY" to "other", "0 4" to "- 4", "0 4" to "0 -", "0 4" to "1 3",
            "0 4" to "0 -1", "0 4" to "0 04", "0 4" to "0 4294967300", "0 4" to "0 2147483647",
            "0 4" to "0 3", "0 4" to "0 5", revision to "x".repeat(36), id to "y".repeat(36), "🌲.md" to "../a.md",
        )) {
            assertNull(CheckpointCodec.decode(signed(payload.replaceFirst(from, to))), to)
        }
        // Half of a pair cannot be written down.
        assertNull(CheckpointCodec.decode(signed(payload.dropLast(1))))
        assertFailsWith<Exception> { CheckpointCodec.encode(editing.copy(editor = EditorInput(EditorMode.BODY, "🌲".take(1)))) }
        assertNull(CheckpointCodec.decode(signed("x".repeat(129))))
        assertNull(CheckpointCodec.decode("SB2 0 0\n"))
    }

    @Test fun corruptionTruncationAndTrailingTextAreRejected() {
        val data = CheckpointCodec.encode(editing.copy(prepared = saved))
        for (length in data.indices) assertNull(CheckpointCodec.decode(data.take(length)))
        assertNull(CheckpointCodec.decode(data + "0"))
        for (at in listOf(0, data.length - 65, data.lastIndex)) {
            assertNull(CheckpointCodec.decode(data.replaceRange(at, at + 1, if (data[at] == '0') "1" else "0")))
        }
        assertFailsWith<IllegalArgumentException> { editing.copy(prepared = saved.copy(operation = revision)) }
        assertFailsWith<IllegalArgumentException> { editing.copy(binding = CheckpointBinding.Plain("demo", "a.md"), prepared = saved) }
    }

    @Test fun noteLimitsAreIndependentOfDraftAndMeasuredInBytes() {
        val note = "é".repeat(NOTE_LIMIT / 2)
        roundTrip(editing.copy(base = note, prepared = saved.copy(markdown = note)))
        val over = note + "x"
        assertFailsWith<IllegalArgumentException> { CheckpointCodec.encode(editing.copy(base = over)) }
        assertFailsWith<IllegalArgumentException> { CheckpointCodec.encode(editing.copy(prepared = saved.copy(markdown = over))) }
        assertNull(
            CheckpointCodec.decode(signed("AXC1 managed BODY 36 7 36 ${NOTE_LIMIT + 1} 0 - -\n$id${managed.path}$revision$over")),
        )
    }

    @Test fun unsavedBufferCanFillTheRecordIncludingFraming() {
        val overhead = CheckpointCodec.encode(editing).encodeToByteArray().size - 4 + 7 // eight decimal digits instead of one
        val buffer = "a".repeat(CheckpointCodec.LIMIT - overhead)
        val record = editing.copy(editor = EditorInput(EditorMode.BODY, buffer))
        val data = CheckpointCodec.encode(record)
        assertEquals(CheckpointCodec.LIMIT, data.encodeToByteArray().size)
        assertEquals(record, CheckpointCodec.decode(data))
        assertNull(CheckpointCodec.decode(data + "0"))
        assertFailsWith<IllegalArgumentException> {
            CheckpointCodec.encode(record.copy(editor = EditorInput(EditorMode.BODY, buffer + "x")))
        }
    }
}
