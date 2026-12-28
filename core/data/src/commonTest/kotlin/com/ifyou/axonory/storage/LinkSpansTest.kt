package com.ifyou.axonory.storage

import com.ifyou.axonory.knowledge.LinkForm
import com.ifyou.axonory.knowledge.NoteLink
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Version
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LinkSpansTest {
    private val version = Version(Paths.document("vault", "a.md")!!, "id", "1")
    private fun links(text: String) = describe(version, text).links
    private fun way(target: String, alias: String? = "я", embed: Boolean = false) = NoteLink(target, alias, LinkForm.MARKDOWN, embed)

    @Test fun markdownLinksToFilesOfTheVault() {
        for ((text, expected) in listOf(
            "[я](Лес.md)" to way("Лес.md"),
            "[я](../Сад/Лес.md#Сосны)" to way("../Сад/Лес.md"),
            "[я]( <Лес и сад.md> )" to way("Лес и сад.md"),
            "[я](Лес%20и%20сад.md \"Имя (1)\")" to way("Лес%20и%20сад.md"),
            "[я](Лес_(1).md 'Имя')" to way("Лес_(1).md"),
            "[я](Лес\\).md)" to way("Лес\\).md"),
            "![я](Вложения/схема.png)" to way("Вложения/схема.png", embed = true),
            "[](Лес.md)" to way("Лес.md", null),
            "[дом \\] [и] сад](Лес.md)" to way("Лес.md", "дом \\] [и] сад"),
            "[в две\nстроки](Лес.md)" to way("Лес.md", "в две\nстроки"),
            "`код` [я](Лес.md)" to way("Лес.md"),
        )) {
            assertEquals(listOf(expected), links(text), text)
            assertEquals(listOf(expected), links("---\ntitle: x\n---\n$text\nдальше"), text)
        }
        val image = "[![я](схема.png)](Лес.md) [[Сад]]"
        assertEquals(
            listOf(way("схема.png", embed = true), way("Лес.md", "![я](схема.png)"), NoteLink("Сад", null)),
            links(image),
        )
    }

    @Test fun brokenAndForeignLinksAreOnlyText() {
        for (text in listOf(
            "[я](https://a.b/c.md)", "[я](mailto:a@b.c)", "[я](//a.b/c)", "[я](#Раздел)", "[я]()", "[я](<>)", "[я](Лес и сад.md)",
            "[я](Лес.md", "[я](Лес(.md)", "[я](<Лес.md)", "[я](<Лес\n.md>)", "[я](Лес.md \"Имя)", "[я](Лес.md \"Имя\" ещё)", "я](Лес.md)",
            "[я\\](Лес.md)", "\\[я](Лес.md)", "[я\n\nдальше](Лес.md)", "[я]\n(Лес.md)", "`[я](Лес.md)`", "```\n[я](Лес.md)\n```",
            "[" + "я".repeat(2000) + "](Лес.md)", "[[", "[[]]", "[[ ]]", "[[|я]]", "[[Лес\n]]", "[[Лес]",
        )) {
            assertEquals(emptyList(), links(text), text)
        }
    }

    @Test fun aliasInATableIsEscaped() {
        assertEquals(listOf(NoteLink("Лес", "я"), NoteLink("Сад", "б")), links("| [[Лес\\|я]] | [[Сад#Лук\\|б]] |"))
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
