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

    @Test fun initialsSupportSupplementaryLettersDigitsAndSkipEmoji() {
        assertEquals("\uD801\uDC00", projectInitial("\uD801\uDC00 Test"))
        assertEquals("\uD801\uDC00", projectInitial("\uD801\uDC28 Test"))
        assertEquals("\uD801\uDC00\u0301", projectInitial("\uD801\uDC28\u0301 Test"))
        assertEquals("\uD804\uDD03\uD804\uDD00", projectInitial("\uD804\uDD03\uD804\uDD00 Test"))
        assertEquals("\uD840\uDC00", projectInitial("\uD840\uDC00 Notes"))
        assertEquals("\uD835\uDFCE", projectInitial("\uD835\uDFCE Plan"))
        assertEquals("\uD804\uDC66", projectInitial("\uD804\uDC66 Plan"))
        assertEquals("\uD801\uDC00", projectInitial("🌱 \uD801\uDC00 Test"))
        assertEquals("W", projectInitial("👨‍👩‍👧‍👦 Work"))
        assertEquals("2", projectInitial("👍🏽 2026"))
        assertEquals("P", projectInitial("1️⃣ Plan"))
        assertEquals("#", projectInitial("1️⃣"))
        assertEquals("T", projectInitial("\uD801Test"))
        assertEquals("T", projectInitial("\uDC00Test"))
        assertEquals("#", projectInitial("\uD801"))
    }
}
