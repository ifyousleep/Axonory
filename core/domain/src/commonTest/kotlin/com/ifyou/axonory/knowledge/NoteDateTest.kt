package com.ifyou.axonory.knowledge

import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Version
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

class NoteDateTest {
    private fun read(raw: String) = noteDate(Property.Scalar(raw))
    private fun at(raw: String, precision: DatePrecision) = NoteDate(Instant.parse(raw).toEpochMilliseconds(), precision)

    @Test fun onlyAValueWithAZoneIsAMoment() {
        assertEquals(at("2024-02-29T00:00:00Z", DatePrecision.DAY), read("2024-02-29"))
        assertEquals(at("2024-02-29T11:10:00Z", DatePrecision.LOCAL), read("2024-02-29T11:10"))
        assertEquals(at("2027-01-01T10:15:00Z", DatePrecision.MOMENT), read("2027-01-01T13:15+03:00"))
        assertEquals(read("2027-01-01T10:15:00Z"), read("2026-12-31T23:15:00-11:00"))
        val invalid = listOf("", "вчера", "2026-02-29", "2027-01-01T24:00", "2027-01-01T10:15:60Z", "2027-01-01T10:15+18:01")
        for (raw in invalid) assertNull(read(raw), raw)
        for (other in listOf(null, Property.Missing, Property.Invalid, Property.Sequence(listOf("2024-02-29")))) assertNull(noteDate(other))
    }

    @Test fun aNoteNamesItsOwnDates() {
        fun note(invalid: Boolean = false) = KnowledgeNote(
            Version(requireNotNull(Paths.document("vault", "a.md")), "1", "1"),
            mapOf("created" to Property.Scalar("2026-12-31"), "updated" to Property.Scalar("позже")),
            invalid,
            emptyList(),
        )
        assertEquals(DatePrecision.DAY, note().created?.precision)
        assertNull(note().updated)
        assertNull(note(invalid = true).created)
    }
}
