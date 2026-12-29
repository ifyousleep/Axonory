package com.ifyou.axonory.ui.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InNoteFindTest {
    @Test fun findsNonOverlappingMatchesCaseInsensitiveAndCyrillic() {
        assertEquals(emptyList<IntRange>(), findMatches("Hello", ""))
        assertEquals(emptyList<IntRange>(), findMatches("", "a"))
        assertEquals(listOf(0..2, 3..5), findMatches("aaaaaa", "aaa"))
        assertEquals(listOf(0..3, 10..13), findMatches("План: наш план готов", "ПЛАН"))
    }

    @Test fun findStateCyclesForwardBackwardAndTracksJump() {
        val text = "Кедр, сосна, КЕДР, берёза, кедр"
        var state = FindState().opened().updated(text, "кедр")
        assertEquals(3, state.matches.size)
        assertEquals(0, state.current)
        assertEquals(0..3, state.activeRange)
        val firstJump = state.jump

        state = state.next()
        assertEquals(1, state.current)
        assertEquals(firstJump + 1, state.jump)

        state = state.next()
        assertEquals(2, state.current)

        state = state.next()
        assertEquals(0, state.current)

        state = state.previous()
        assertEquals(2, state.current)

        state = state.updated(text, "нетсовпадений")
        assertEquals(0, state.matches.size)
        assertNull(state.activeRange)

        state = state.closed()
        assertEquals(false, state.open)
    }
}
