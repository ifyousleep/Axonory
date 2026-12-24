package com.ifyou.axonory.texts

import com.ifyou.axonory.notes.VaultResult
import com.ifyou.axonory.vault.*
import kotlin.test.*

class TextsTest {
    @Test fun reportNamesTheFirstEntries() {
        assertEquals("", VaultResult(Status.OK).report)
        val skipped = (1..6).map { Problem("$it.md", "файл не читается") }
        val report = VaultResult(Status.OK, skipped = skipped, renamed = listOf(Problem("а?.md", "сохранён как а-.md"))).report
        assertTrue(report.startsWith("Пропущено: 6. 1.md · файл не читается; 2.md"))
        assertTrue(report.endsWith("5.md · файл не читается; … Имя изменено: 1. а?.md · сохранён как а-.md"))
    }
}
