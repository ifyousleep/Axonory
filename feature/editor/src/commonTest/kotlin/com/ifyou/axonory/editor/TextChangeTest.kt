package com.ifyou.axonory.editor

import kotlin.test.Test
import kotlin.test.assertEquals

class TextChangeTest {
    private fun check(from: String, to: String) {
        val change = TextChange(from, to)
        assertEquals(to, from.replaceRange(change.start, change.start + change.removed, change.added))
        for (place in 0..from.length) {
            val next = change.moved(place)
            // What stands behind the cursor outside of the change stands behind it still.
            if (place >= change.start + change.removed) assertEquals(from.substring(place), to.substring(next))
            if (place < change.start) assertEquals(from.substring(0, place), to.substring(0, next))
        }
    }

    @Test fun onlyTheDateIsReplaced() {
        val text = "---\nupdated: '2027-01-01T09:00:00Z'\n---\nтекст"
        val next = text.replace("01T09", "02T10")
        check(text, next)
        val change = TextChange(text, next)
        assertEquals(Triple(text.indexOf("1T09"), 4, "2T10"), Triple(change.start, change.removed, change.added))
        assertEquals(text.length, change.moved(text.length))
    }

    @Test fun aNewLineMovesTheTextBehindIt() {
        val text = "---\ntags: [a]\n---\nтекст"
        val next = text.replaceFirst("\n", "\nupdated: 'x'\n")
        check(text, next)
        assertEquals(next.indexOf("tags"), TextChange(text, next).moved(4))
        assertEquals(3, TextChange(text, next).moved(3))
    }

    @Test fun anyTwoTexts() {
        for (from in listOf("", "a", "aa", "🌱", "🌿a", "один")) for (to in listOf("", "aaa", "🌿", "🌱a", "два")) check(from, to)
    }
}
