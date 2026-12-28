package com.ifyou.axonory.views

import kotlin.test.Test
import kotlin.test.assertEquals

class ProjectShadeTest {
    /** The numbers are fixed: a project must not change its colour with an update or on another platform. */
    @Test fun aNameAlwaysHasTheSameShade() {
        assertEquals(listOf(0, 1, 2, 0, 0), listOf("Forest", "Garden", "Лес", "Сад", "").map { projectShade(it, 4) })
    }

    @Test fun spellingDoesNotMatter() {
        assertEquals(projectShade("Ёлка", 4), projectShade("\u0415\u0308ЛКА", 4))
    }
}
