package com.ifyou.axonory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class AppStringsTest {
    @Test fun switchesBetweenEnglishAndRussianBundles() {
        try {
            AppStrings.useLanguage("ru")
            assertEquals("Пусто", AppStrings.current.emptyEntry)
            assertEquals("Хранилище удалено", AppStrings.current.vaultDeleted)
            assertEquals("Экспорт завершён", AppStrings.current.vaultExportComplete)
            assertEquals("Файл изменился. Откройте его заново.", AppStrings.current.fileChangedReopen)
            assertNotEquals(EnglishAppStrings.folderNoVaultFound, AppStrings.current.folderNoVaultFound)
            assertNotEquals(EnglishAppStrings.unconfirmed, AppStrings.current.unconfirmed)
        } finally {
            AppStrings.useLanguage("en")
        }
        assertEquals("Empty", AppStrings.current.emptyEntry)
        assertEquals("Vault deleted", AppStrings.current.vaultDeleted)
        assertEquals("Export complete", AppStrings.current.vaultExportComplete)
    }
}
