package com.ifyou.axonory.texts

import kotlin.test.Test
import kotlin.test.assertEquals

class VaultNamesTest {
    @Test fun legacyNumbersStayWithTheirIdsAcrossDeletionAndEarlierInsertions() {
        val known = mapOf("sample" to VaultNames.origin(null, emptyList()), "copy" to VaultNames.origin("Garden", emptyList()))
        val ids = listOf("c", "b", "sample", "copy")
        val added = VaultNames.legacyOrigins(ids, known)
        assertEquals(setOf("b", "c"), added.keys)
        assertEquals("Private vault 1", VaultNames.label(added["b"]))
        assertEquals("Private vault 2", VaultNames.label(added["c"]))
        assertEquals(emptyMap(), VaultNames.legacyOrigins(ids.reversed(), known + added))
        val remaining = known + added - "b"
        val more = VaultNames.legacyOrigins(listOf("a", "c", "d"), remaining)
        assertEquals(setOf("a", "d"), more.keys)
        assertEquals("Private vault 3", VaultNames.label(more["d"]))
        try {
            AxonoryTexts.useLanguage("ru")
            assertEquals("Внутреннее хранилище 1", VaultNames.label(more["a"]))
            assertEquals("Внутреннее хранилище 2", VaultNames.label(remaining["c"]))
        } finally {
            AxonoryTexts.useLanguage("en")
        }
    }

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
