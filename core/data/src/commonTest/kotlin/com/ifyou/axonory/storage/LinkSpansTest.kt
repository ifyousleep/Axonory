package com.ifyou.axonory.storage

import com.ifyou.axonory.knowledge.NoteLink
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Version
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** What a link is, is tested next to textLinks. */
class LinkSpansTest {
    private val version = Version(Paths.document("vault", "a.md")!!, "id", "1")
    private fun links(text: String) = describe(version, text).links

    @Test fun aliasInATableIsEscaped() {
        assertEquals(listOf(NoteLink("Лес", "я"), NoteLink("Сад", "б")), links("| [[Лес\\|я]] | [[Сад#Лук\\|б]] |"))
    }

    @Test fun theHeaderHasNoLinks() {
        assertEquals(listOf(NoteLink("Сад", null)), links("---\ntitle: \"[[Лес]]\"\n---\n[[Сад]]"))
    }

    @Test fun onlyTheTargetsChange() {
        val text = "\uFEFF---\r\nx: {a: [1]} # как есть\r\n---\r\n" +
            "[[ Лес #Сосны| я ]]\t[б](<Лес.md>  'Имя')  \r\n![[Лес]] [[Лес\\|в]]`[[Лес]]`"
        val note = describe(version, text)
        val targets = mapOf(0 to "Сад", 1 to "/Мой%20сад.md", 2 to "Сад", 3 to "Сад")
        val changed = retargeted(text, note, targets)!!
        assertEquals(
            text.replace("[[ Лес ", "[[ Сад ")
                .replace("<Лес.md>", "</Мой%20сад.md>").replace("![[Лес", "![[Сад").replace("[[Лес\\|", "[[Сад\\|"),
            changed,
        )
        assertEquals(text, retargeted(changed, describe(version, changed), mapOf(0 to "Лес", 1 to "Лес.md", 2 to "Лес", 3 to "Лес")))
        // A place without a link, another text, or a target that would be read in another way.
        assertNull(retargeted(text, note, emptyMap()))
        assertNull(retargeted(text, note, mapOf(4 to "Сад")))
        assertNull(retargeted("$text [[Лук]]", note, mapOf(0 to "Сад")))
        for (bad in listOf("", "а|б", "а]]", "а#б")) assertNull(retargeted(text, note, mapOf(0 to bad)), bad)
        // The header may be broken, the text below it is still the text.
        val broken = "---\nсломано [[Лес]]\n---\n[[Лес]]"
        assertEquals("---\nсломано [[Лес]]\n---\n[[Сад]]", retargeted(broken, describe(version, broken), mapOf(0 to "Сад")))
    }
}
