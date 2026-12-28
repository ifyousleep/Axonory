package com.ifyou.axonory.presentation

import kotlin.test.Test
import kotlin.test.assertEquals

class ProjectShadeTest {
    /** The shades are fixed: a project must not change its colour with an update or on another platform. */
    @Test fun aNameAlwaysHasTheSameShade() {
        assertEquals(
            listOf(ProjectShade.TEAL, ProjectShade.PLUM, ProjectShade.SKY, ProjectShade.TEAL, ProjectShade.TEAL),
            listOf("Forest", "Garden", "Лес", "Сад", "").map(::projectShade),
        )
    }

    @Test fun spellingDoesNotMatter() {
        assertEquals(projectShade("Ёлка"), projectShade("\u0415\u0308ЛКА"))
    }

    @Test fun initialsRespectLettersCombiningMarksAndSurrogates() {
        assertEquals("F", projectInitial("Forest"))
        assertEquals("Л", projectInitial("лес"))
        assertEquals("Ё", projectInitial("\u0415\u0308лка"))
        assertEquals("Q\u0301", projectInitial("q\u0301uick"))
        assertEquals("С", projectInitial("🌱 Сад"))
        assertEquals("W", projectInitial("[Work]"))
        assertEquals("2", projectInitial("2026 Plan"))
        assertEquals("#", projectInitial("🇷🇺"))
        assertEquals("#", projectInitial("!!!"))
        assertEquals("#", projectInitial(""))
    }
}
