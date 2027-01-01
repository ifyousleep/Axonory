package com.ifyou.axonory.ui.common

import com.ifyou.axonory.knowledge.Property
import com.ifyou.axonory.knowledge.noteDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.util.Locale
import java.util.TimeZone

class NoteDatesTest {
    private val zone = TimeZone.getDefault()

    @Before fun farAway() = TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Auckland"))

    @After fun back() = TimeZone.setDefault(zone)

    /** Some versions of Java put a narrow space before AM. */
    private fun shown(raw: String) = noteDate(Property.Scalar(raw))!!.shown(Locale.US).replace('\u202F', ' ').replace(" at ", ", ")

    @Test fun onlyAMomentMovesToTheZoneOfTheDevice() {
        assertEquals("Jan 2, 2027, 9:00 AM", shown("2027-01-01T20:00:00Z"))
        assertEquals("Jan 1, 2027, 8:00 PM", shown("2027-01-01T20:00"))
        assertEquals("Jan 1, 2027", shown("2027-01-01"))
    }
}
