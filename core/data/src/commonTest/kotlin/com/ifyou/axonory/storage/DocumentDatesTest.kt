package com.ifyou.axonory.storage

import com.ifyou.axonory.knowledge.Property
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

class DocumentDatesTest {
    private val stamp = "2027-01-01T10:15:00Z"
    private val instant = Instant.parse(stamp)
    private fun read(raw: String) = documentDate(Property.Scalar(raw))
    private fun unexpected(): Instant = error("Clock read")

    @Test fun daysAndLocalTimesHaveNoZone() {
        assertEquals(DocumentDate.Day("2024-02-29"), read("2024-02-29"))
        assertEquals(DocumentDate.Local("2024-02-29T11:10"), read("2024-02-29T11:10"))
        assertEquals(DocumentDate.Moment(instant), read("2027-01-01T13:15+03:00"))
        assertEquals(read(stamp), read("2026-12-31T23:15:00-11:00"))
        for (invalid in listOf("2026-02-29", "2027-01-01T24:00", "2027-01-01T10:15:60Z", "2027-01-01T10:15+18:01")) {
            assertNull(read(invalid), invalid)
        }
    }

    @Test fun creationAndEachActualEditSampleOnceEvenInTheSameSecondOrAfterRollback() {
        val readings = listOf("2027-01-01T10:15:00.999Z", stamp, "2026-12-31T23:00:00Z").iterator()
        fun now() = Instant.parse(readings.next())
        val plain = "\uFEFFa\r\nb"
        val first = datedMarkdown(null, plain, SaveIntent.AUTHOR, ::now)
        assertEquals("\uFEFF---\r\ncreated: '$stamp'\r\nupdated: '$stamp'\r\n---\r\na\r\nb", first)
        assertEquals(first, datedMarkdown(first, first, SaveIntent.EDIT, ::unexpected))
        assertEquals(plain, datedMarkdown(null, plain, SaveIntent.PRESERVE, ::unexpected))
        assertEquals(plain, datedMarkdown(first, plain, SaveIntent.PRESERVE, ::unexpected))
        assertEquals(first + " ", datedMarkdown(first, first + " ", SaveIntent.EDIT, ::now))
        assertEquals(
            first.replace("updated: '$stamp'", "updated: '2026-12-31T23:00:00Z'"),
            datedMarkdown(first + " ", first, SaveIntent.EDIT, ::now),
        )
    }

    @Test fun compareUnchangedEditorInputBeforeRendering() {
        val note = Note("\uFEFFa\r\nb\r\n")
        assertEquals(note.registered, note.datedEdit("a\nb\n", ::unexpected))
        assertEquals("\uFEFF---\r\nupdated: '$stamp'\r\n---\r\na\r\nb", note.datedEdit("a\nb") { instant })
        val source = Note("---\nupdated: $stamp\n---\na", true)
        assertEquals("b", source.datedEdit("b", ::unexpected))
    }

    @Test fun importedDocumentNeverAcquiresCreationTime() {
        assertEquals("---\nupdated: '$stamp'\n---\nb", datedMarkdown("a", "b", SaveIntent.EDIT) { instant })
        val raw = "---\ncreated: [unknown]\nx: {keep: yes}\n..."
        assertEquals(
            raw.replace("---", "---\nupdated: '$stamp'"),
            datedMarkdown(raw.replace("yes", "no"), raw, SaveIntent.EDIT) {
                instant
            },
        )
    }

    @Test fun replaceOnlyTheScalarInTheOrdinaryCandidate() {
        for (q in listOf("", "'", "\"")) {
            val value = "2026-12-01T13:15+03:00"
            val raw = "\uFEFF---\r\nx: [1, 'a']\r\ncreated: 2026-12-01\r\n'updated':  $q$value$q  # x\r\nstatus: open\r\n---\r\n🌲"
            val candidate = requireNotNull(parseHeader(raw)?.patch(raw, "status", "done"))
            assertEquals(candidate.replace(value, stamp), datedMarkdown(raw, candidate, SaveIntent.EDIT) { instant })
        }
    }

    @Test fun protectOccupiedKeysAndAmbiguousHeaders() {
        val values =
            listOf("", "null", "2026-12-01", "2026-12-01T10:10", "bad", "2027-01-01T10:15:00.1Z", "[x]", "\n  x: y", ">-\n  $stamp")
        val headers = values.map { "---\nupdated: $it\n---" } + listOf(
            "---\ntype: project\n---",
            "---\ntype: view\n---",
            "---\nUpdated: $stamp\n---",
            "---\nx: 1\nX: 2\n---",
            "---\nx: [\n---",
            "---\nx: a",
            "--- # yaml\nx: a\n---",
            "---\nupdated: a\nupdated: b\n---",
        )
        for (raw in headers) {
            assertEquals(raw + "\nb", datedMarkdown(raw + "\na", raw + "\nb", SaveIntent.EDIT, ::unexpected))
        }
    }

    @Test fun explicitSourceEditsWinEvenWithTheSameParsedDate() {
        val raw = "---\ncreated: 2026-01-01\nupdated: $stamp\n---\nx"
        for (candidate in listOf(
            "x",
            raw.replace(stamp, "'$stamp'"),
            raw.replace("2026-01-01", "2026-01-02"),
            raw.replace("updated: $stamp\n", ""),
            raw.replace(stamp, "$stamp # keep"),
        )) {
            assertEquals(candidate, datedMarkdown(raw, candidate, SaveIntent.EDIT, ::unexpected))
        }
    }
}
