package com.ifyou.axonory

import android.content.res.Configuration
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AppStringsTest {
    @Test fun resolvesEnglishAndRussianFromAndroidResources() {
        val base = RuntimeEnvironment.getApplication()
        val enConfig = Configuration(base.resources.configuration).apply { setLocale(Locale.ENGLISH) }
        val ruConfig = Configuration(base.resources.configuration).apply { setLocale(Locale.forLanguageTag("ru")) }
        val en = ResourceAppStrings(base.createConfigurationContext(enConfig))
        val ru = ResourceAppStrings(base.createConfigurationContext(ruConfig))

        assertEquals("Empty", en.emptyEntry)
        assertEquals("Vault deleted", en.vaultDeleted)
        assertEquals("Export complete", en.vaultExportComplete)
        assertEquals("New note 3.md", en.newNoteFileName(3))
        assertEquals("Check Notes/a.md in Files.", en.missFile("Notes/a.md"))
        assertEquals("Vault · abcdef12", en.vaultName("abcdef12"))

        assertEquals("Пусто", ru.emptyEntry)
        assertEquals("Хранилище удалено", ru.vaultDeleted)
        assertEquals("Экспорт завершён", ru.vaultExportComplete)
        assertEquals("Файл изменился. Откройте его заново.", ru.fileChangedReopen)
        assertEquals("Новая заметка 3.md", ru.newNoteFileName(3))
        assertEquals("Проверьте Notes/a.md в разделе «Файлы».", ru.missFile("Notes/a.md"))
        assertNotEquals(en.folderNoVaultFound, ru.folderNoVaultFound)
        assertNotEquals(en.unconfirmed, ru.unconfirmed)
        assertNotEquals(en.vaultLossLinked("Docs/V", 2), ru.vaultLossLinked("Docs/V", 2))
    }
}
