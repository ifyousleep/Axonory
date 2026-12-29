package com.ifyou.axonory.texts

import kotlin.test.Test
import kotlin.test.assertEquals

class VaultNamesTest {
    @Test fun originsSurviveLanguageChangesAndDistinguishRepeatedCopies() {
        val sample = VaultNames.origin(null, emptyList())
        val copy = VaultNames.origin("Garden", listOf(sample))
        val second = VaultNames.origin(null, listOf(sample, copy))
        val another = VaultNames.origin("Garden", listOf(sample, copy, second))
        assertEquals("Private vault", VaultNames.label(null))
        assertEquals("Private vault", VaultNames.label("unknown"))
        assertEquals("Sample vault", VaultNames.label(sample))
        assertEquals("Sample vault (2)", VaultNames.label(second))
        assertEquals("Imported copy · Garden", VaultNames.label(copy))
        assertEquals("Imported copy · Garden (2)", VaultNames.label(another))
        try {
            AxonoryTexts.useLanguage("ru")
            assertEquals("Внутреннее хранилище", VaultNames.label(null))
            assertEquals("Учебное хранилище (2)", VaultNames.label(second))
            assertEquals("Импортированная копия · Garden", VaultNames.label(copy))
        } finally {
            AxonoryTexts.useLanguage("en")
        }
    }
}
