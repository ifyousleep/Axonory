package com.ifyou.axonory.notes

import com.ifyou.axonory.knowledge.LinkForm
import com.ifyou.axonory.knowledge.NoteLink
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private const val HEADER = "---\ntitle: x\n---\n"

class TextLinkTest {
    private fun links(text: String, start: Int = 0) = textLinks(text, start).mapNotNull { it.link }
    private fun way(target: String, alias: String? = "я", embed: Boolean = false) = NoteLink(target, alias, LinkForm.MARKDOWN, embed)

    /** The places of the target, of the name and of the whole link, as the source has them there. */
    private fun parts(text: String) = textLinks(text).single().let {
        listOf(text.substring(it.target), text.substring(it.name), text.substring(it.whole))
    }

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
            assertEquals(listOf(expected), links("$HEADER$text\nдальше", HEADER.length), text)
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
            "[я\\](Лес.md)", "\\[я](Лес.md)", "[я\n\nдальше](Лес.md)", "[я\r\n\r\nдальше](Лес.md)",
            "[я]\n(Лес.md)", "`[я](Лес.md)`", "```\n[я](Лес.md)\n```",
            "[" + "я".repeat(2000) + "](Лес.md)", "[[", "[[]]", "[[ ]]", "[[|я]]", "[[Лес\n]]", "[[Лес]",
        )) {
            assertEquals(emptyList(), links(text), text)
        }
    }

    @Test fun malformedWikiOpeningsDoNotHideLaterLinks() {
        for (text in listOf(
            "[[[Сад]]",
            "[[broken [[Сад]]",
            "[[]][[Сад]]",
            "[[broken] [[Сад]]",
            "[[broken\n[[Сад]]",
            "[[broken\r\n[[Сад]]",
            "[[a".repeat(4096) + "[[Сад]]",
        )) {
            assertEquals(listOf(NoteLink("Сад", null)), links(text), text.takeLast(120))
            assertEquals(listOf("Сад", "Сад", "[[Сад]]"), parts(text))
        }
    }

    @Test fun literalTextHasNoLinks() {
        val cases = listOf(
            // Escaped brackets.
            "\\[[x]]", "[\\[x]]", "[[x\\]]", "[[x]\\]", "!\\[[x]]", "\\\\\\[[x]]", "!\\[x](x)",
            // Code with an indent, also in quotes and items.
            "    [[x]] [x](x)", "\t[[x]]", " \t[[x]]", "текст\n\n    [[x]]\n\n\n    [[x]]", "# Имя\n    [[x]]", "---\n    [[x]]",
            "Имя\n===\n    [[x]]", "```\n```\n    [[x]]", ">     [[x]]", ">\t\t[[x]]", "- пункт\n\n      [[x]]", "-     [[x]]",
            "1. пункт\n\n       [[x]]", "- а\n  - б\n\n        [[x]]", "    [[x]]\n    `[[x]]", "- а\n\nтекст\n\n    [[x]]",
            "-\n\n    [[x]]",
            // Comments over lines and in the middle of one, open to the end of the text.
            "<!-- [[x]] [x](x) -->", "<!--\n[[x]]\n\n[[x]]\n-->", "я <!-- [[x]] --> я", "я <!-- я\n[[x]] --> я", "<!-- [[x]]\n\n[[x]]",
            "  <!-- [[x]] -->", "> <!-- [[x]]\n> [[x]] -->", "- <!-- [[x]]\n\n  [[x]] -->", "<!-- `\n[[x]] -->", "<!-- ```\n[[x]] -->",
            // A part of the link is enough.
            "[x](<!-- x) --> x", "[x `](x)`", "[<!--](x)-->", "[[x<!--]] -->", "[[x`]]`",
            // An open bracket in another item does not make the escaped one a name.
            "- [ а\n- \\[x](x)", "[ а\n# \\[x](x)",
        )
        for (text in cases + cases.map { it.replace("\n", "\r\n") }) assertEquals(emptyList(), links(text), text)
        for (text in cases) assertEquals(emptyList(), links("$HEADER$text", HEADER.length), text)
    }

    @Test fun textThatIsNotLiteralKeepsItsLinks() {
        val cases = listOf(
            "\\\\[[Сад]]", "я\\![[Сад]]", "[x] [[Сад]]",
            // An indent goes on with a paragraph, or belongs to a list.
            "   [[Сад]]", "текст\n    [[Сад]]", "- пункт\n    [[Сад]]", "- пункт\n\n    [[Сад]]", "- а\n    - б\n        - [[Сад]]",
            "1. а\n\n    - б\n\n        [[Сад]]", "10. а\n\n    [[Сад]]", "- а\n\t- [[Сад]]", "> - а\n>     - [[Сад]]", "> а\n    [[Сад]]",
            "- [ ] а\n\t[[Сад]]", "[^1]: а\n\n    [[Сад]]", "    код\n[[Сад]]", "    код\n\n[[Сад]]", "*\t[[Сад]]", "-\n    [[Сад]]",
            "> а\n====\n    [[Сад]]", "===\n    [[Сад]]",
            // A comment ends, or never begins.
            "<!-- [[x]] --> [[Сад]]", "<!--\n[[x]]\n--> [[Сад]]", "<!--> [[Сад]] -->", "\\<!-- [[Сад]] -->", "`<!--` [[Сад]] -->",
            "я <!-- я\n\n[[Сад]] -->", "<!-- ` --> [[Сад]] `", "<!-- ``` -->\n[[Сад]]", "```\n<!--\n```\n[[Сад]]", "    <!--\n\n[[Сад]]",
            "> <!-- [[x]]\n\n[[Сад]]", "<! -- [[Сад]] -->", "<!- [[Сад]] -->",
        )
        for (text in cases + cases.map { it.replace("\n", "\r\n") }) assertEquals(listOf(NoteLink("Сад", null)), links(text), text)
    }

    @Test fun placesAndHeadings() {
        for ((text, expected) in listOf(
            "[[ Лес #Сосны| я ]]" to listOf("Лес", "я", "[[ Лес #Сосны| я ]]"),
            "а ![[Лес.png]] б" to listOf("Лес.png", "Лес.png", "![[Лес.png]]"),
            "[[#Сосны]]" to listOf("", "#Сосны", "[[#Сосны]]"),
            "а [ я ]( <Лес и сад.md#Сосны> 'Имя' ) б" to listOf("Лес и сад.md", "я", "[ я ]( <Лес и сад.md#Сосны> 'Имя' )"),
            "[](Лес.md#Сосны)" to listOf("Лес.md", "Лес.md#Сосны", "[](Лес.md#Сосны)"),
        )) {
            assertEquals(expected, parts(text), text)
        }
        for ((text, expected) in listOf(
            "[[Лес#Сосны|я]]" to "Сосны",
            "[[#^id]]" to "^id",
            "[я](Лес.md#Два%20дуба)" to "Два дуба",
            "[я](#Сосны)" to "Сосны",
            "[[Лес]]" to null,
            "[я](https://a.b/#c)" to null,
        )) {
            assertEquals(expected, textLinks(text).single().heading, text)
        }
        // Without a file it stays in the same text, or leads out of the app.
        for (text in listOf("[[#Сосны]]", "[я](#Сосны)", "[я](https://a.b/#c)")) assertNull(textLinks(text).single().link, text)
    }

    /** A target without < and > goes on to its own closing bracket, also behind blanks. */
    @Test fun bracketsOfPlainTargetsComeInPairs() {
        for ((text, expected) in listOf(
            "[я]( Лес(1).md)" to listOf("Лес(1).md"),
            "[я]( Лес(1).md \"Имя\")" to listOf("Лес(1).md"),
            "[я]( Лес\\).md)" to listOf("Лес\\).md"),
            "[я](Лес\\(.md)" to listOf("Лес\\(.md"),
            "[я](Лес((1)(2)).md)" to listOf("Лес((1)(2)).md"),
            "[я](Лес(1).md)[я](Сад.md)[я](Лук(2).md)" to listOf("Лес(1).md", "Сад.md", "Лук(2).md"),
            // A bracket that stays open spoils only its own link.
            "[я]( Лес(1.md)" to emptyList(),
            "[я](Лес(1)[я](Сад.md)" to listOf("Сад.md"),
        )) {
            assertEquals(expected, links(text).map { it.target }, text)
        }
    }
}
