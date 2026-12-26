package com.ifyou.axonory.ui

import androidx.navigation3.runtime.NavEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class TwoPaneSceneTest {
    @Test fun equivalentScenesCompareEqualUntilAnEntryChanges() {
        val list = NavEntry("list") {}
        val detail = NavEntry("detail") {}
        fun scene(entry: NavEntry<String>) = TwoPaneScene("pair", listOf(list), list, entry)

        assertEquals(scene(detail), scene(detail))
        assertEquals(scene(detail).hashCode(), scene(detail).hashCode())
        assertNotEquals(scene(detail), scene(NavEntry("other") {}))
    }
}
