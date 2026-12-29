package com.ifyou.axonory.presentation

import com.ifyou.axonory.knowledge.LinkForm
import com.ifyou.axonory.knowledge.NoteLink
import com.ifyou.axonory.presentation.MarkdownKind.BULLET
import com.ifyou.axonory.presentation.MarkdownKind.CHECK
import com.ifyou.axonory.presentation.MarkdownKind.CODE
import com.ifyou.axonory.presentation.MarkdownKind.HEADING
import com.ifyou.axonory.presentation.MarkdownKind.NUMBER
import com.ifyou.axonory.presentation.MarkdownKind.QUOTE
import com.ifyou.axonory.presentation.MarkdownKind.RULE
import com.ifyou.axonory.presentation.MarkdownKind.TEXT
import com.ifyou.axonory.views.MarkdownLink
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.measureTime

class MarkdownTest {
    private fun runs(text: String) = markdown(text).single().runs
    private fun wiki(target: String, alias: String? = null, heading: String? = null) = MarkdownLink(NoteLink(target, alias), heading)
    private fun way(target: String, alias: String?, heading: String? = null, embed: Boolean = false) =
        MarkdownLink(NoteLink(target, alias, LinkForm.MARKDOWN, embed), heading)

    @Test fun blocksStandOnLinesOfTheirOwn() {
        val blocks = markdown("# Кедр ##\nОдин\nдва\n\n> мысль\n> дальше\n***\n```kotlin\nval a = **1**\n\n```\nконец")
        assertEquals(listOf(HEADING, TEXT, QUOTE, RULE, CODE, TEXT), blocks.map { it.kind })
        assertEquals(listOf("Кедр", "Один\nдва", "мысль\nдальше", "", "val a = **1**\n", "конец"), blocks.map { it.text })
        assertEquals(1, blocks[0].level)
    }

    @Test fun emptyCodeBlockIsOmitted() {
        assertTrue(markdown("```\n```").isEmpty())
    }

    @Test fun itemsKnowTheirSignAndDepth() {
        val blocks = markdown("- a\n  - [x] b\n    1. c\n  - [ ] d\n* e\n\ttext\n2) f\n- [ ]\n1. [x] Step")
        assertEquals(listOf(BULLET, CHECK, NUMBER, CHECK, BULLET, NUMBER, CHECK, NUMBER), blocks.map { it.kind })
        assertEquals(listOf(0, 1, 2, 1, 0, 0, 0, 0), blocks.map { it.level })
        assertEquals(listOf(true, false, false), blocks.filter { it.kind == CHECK }.map { it.done })
        assertEquals("e\ntext", blocks[4].text)
        assertEquals(listOf("1.", "2)", "1."), blocks.filter { it.kind == NUMBER }.map { it.number })
        assertEquals("[x] Step", blocks.last().text)
    }

    @Test fun indentsResetAfterNonListBlocksEvenWithLeadingSpace() {
        val blocks = markdown("  - nested\n  # Heading\n  - fresh\n  > quote\n  - afterQuote\n\n  - afterBlank")
        assertEquals(listOf(BULLET, HEADING, BULLET, QUOTE, BULLET, BULLET), blocks.map { it.kind })
        assertEquals(listOf(0, 1, 0, 0, 0, 0), blocks.map { it.level })
    }

    @Test fun signsNest() {
        assertEquals(
            listOf(
                MarkdownRun("a "),
                MarkdownRun("b ", strong = true),
                MarkdownRun("c", strong = true, emphasis = true),
                MarkdownRun(" "),
                MarkdownRun("d", struck = true),
                MarkdownRun(" "),
                MarkdownRun("*e*", code = true),
            ),
            runs("a **b *c*** ~~d~~ `*e*`"),
        )
    }

    @Test fun linksShowTheirNames() {
        assertEquals(
            listOf(
                MarkdownRun("Пробы", link = wiki("Лес/Пробы", "Пробы")),
                MarkdownRun(" and "),
                MarkdownRun("Plan", link = wiki("Plan")),
                MarkdownRun(", "),
                MarkdownRun("site", strong = true, link = MarkdownLink(null, null)),
            ),
            runs("[[Лес/Пробы|Пробы]] and [[Plan]], [**site**](https://a.b)"),
        )
        val named = mapOf(
            "[[Лес#Сосны]]" to MarkdownRun("Лес#Сосны", link = wiki("Лес", heading = "Сосны")),
            "[[Лес#Сосны|там]]" to MarkdownRun("там", link = wiki("Лес", "там", "Сосны")),
            "[[#Сосны]]" to MarkdownRun("#Сосны", link = MarkdownLink(null, "Сосны")),
            "[там](#%D0%A1)" to MarkdownRun("там", link = MarkdownLink(null, "С")),
            "[там](<../Лес и сад.md#a b> \"Имя\")" to MarkdownRun("там", link = way("../Лес и сад.md", "там", "a b")),
            "[](Лес_(1).md)" to MarkdownRun("Лес_(1).md", link = way("Лес_(1).md", null)),
            "![[схема.png]]" to MarkdownRun("схема.png", link = MarkdownLink(NoteLink("схема.png", null, embed = true), null)),
            "[![я](схема.png)](Лес.md)" to MarkdownRun("я", link = way("Лес.md", "![я](схема.png)")),
        )
        for ((text, run) in named) assertEquals(listOf(run), runs(text), text)
    }

    /** The place of a link in the source is another one than on the page. */
    @Test fun linksAreFoundInEveryBlock() {
        val text = "я **\\* [[а]]** ~~[[б|*в*]]~~ [г](д.md)"
        val expected = runs(text)
        assertEquals(listOf("а", "в", "г"), expected.filter { it.link != null }.map { it.text })
        assertTrue(expected.single { it.text == "в" }.let { it.struck && it.emphasis })
        for (mark in listOf("## ", "- ", "  12. ", "- [x] ", "> ", "  ", "- а\n  ", "> а\n> ")) {
            for (end in listOf("\n", "\r\n")) {
                val block = markdown("[[х]]\n\n$mark$text\n\n[[х]]".replace("\n", end))[1]
                val shown = block.runs.dropWhile { !it.strong }
                assertEquals(expected.dropWhile { !it.strong }, shown, mark)
            }
        }
        assertEquals("г\nд", runs("[г\n  д](е.md)").single().text)
    }

    /** The index of the vault does not count these, so the page does not offer them. */
    @Test fun literalTextHasNoLinks() {
        for (text in listOf("`[[а]]`", "\\[[а]]", "<!-- [[а]] -->", "```\n[[а]]\n```", "[а]()", "[а](б в.md)", "[[а]")) {
            assertTrue(markdown(text).flatMap { it.runs }.none { it.link != null }, text)
        }
    }

    @Test fun sectionsAreFoundByTheirWords() {
        val blocks = markdown("текст\n## Первый шаг\n### Итог\n## Second: *step*!\n### Итог\n")
        fun at(heading: String) = section(blocks, "Моя задача", heading)
        for ((heading, place) in listOf(
            "Первый шаг" to 1, "первый-шаг" to 1, "Итог" to 2, "Second step#Итог" to 4, "second-step" to 3, "Моя задача" to 0,
            "Моя задача#Итог" to 2, "Итог#Первый шаг" to null, "Нет" to null, "^абзац" to null, "Итог#^абзац" to null, "" to null,
            "#" to null,
        )) {
            assertEquals(place, at(heading), heading)
        }
    }

    @Test fun unknownAndUnpairedSignsStay() {
        val texts = listOf(
            "2 * 3 * 4",
            "snake_case_name",
            "**open",
            "a ` b",
            "| a | b |",
            "<b>x</b>",
            "[ ] x",
            "#tag",
            "[a] (b)",
            "a ****",
            "[unclosed",
            "[a](https://a.b (oops",
            "[a](https://a.b\n)",
            "[a](https://a.b \"unterminated",
            "[a](https://a.b \"ok\" extra)",
            "[a](https://a.b(oops \"Title\")",
            "[a](https://a.b\nx)",
        )
        for (text in texts) {
            assertEquals(listOf(MarkdownRun(text)), runs(text), text)
        }
        assertEquals("*a*", markdown("\\*a\\*").single().text)
        assertEquals("a b", runs("`` a b ``").single().text)
        assertEquals(
            listOf(
                MarkdownRun("[a](foo"),
                MarkdownRun("b", link = way("bar", "b")),
            ),
            runs("[a](foo[b](bar)"),
        )
        assertEquals(
            listOf(
                MarkdownRun("[a](foo"),
                MarkdownRun("b", link = way("bar", "b")),
            ),
            runs("[a](foo[b](bar \"Title\")"),
        )
        assertEquals(
            listOf(MarkdownRun("Docs", link = MarkdownLink(null, null))),
            runs("[Docs](https://en.wikipedia.org/wiki/Rust_(lang) \"Title\")"),
        )
        assertEquals(
            listOf(MarkdownRun("`"), MarkdownRun("a", code = true)),
            runs("\\``a`"),
        )
    }

    @Test fun anythingCanBeReadInLinearTime() {
        assertTrue(markdown("").isEmpty())
        assertEquals("a", markdown("```\na").single().text)
        assertEquals("тест", markdown("тест\r\n").single().text)
        for (sign in listOf("*", "**a ", "[", "`", "``a`", "> ", "*_", "- ", "\\", "~~", "_a ")) {
            val repeated = sign.repeat(50_000 / sign.length)
            markdown(repeated)
        }
        for ((adjacent, expected) in listOf("![a](x)" to "a", "**a**__b__" to "ab", "[a](x)" to "a")) {
            val count = 50_000 / adjacent.length
            val blocks = markdown(adjacent.repeat(count))
            assertEquals(expected.repeat(count), blocks.single().text, adjacent)
            assertEquals(1, blocks.single().runs.size, adjacent)
        }
        val backticks = (1..200).joinToString(" ") { "`".repeat(it) }
        assertEquals(backticks, markdown(backticks).single().text)
    }

    @Test fun unclosedLinksScaleLinearly() {
        markdown("[a](".repeat(64))
        val targetSize = 128 * 1024
        val patterns = listOf("[a](", "[a](https://example.com", "[a]((x)", "![a](", "[a](x \"t ", "[[a")
        for (pattern in patterns) {
            val source = pattern.repeat(targetSize / pattern.length)
            var blocks = emptyList<MarkdownBlock>()
            val elapsed = measureTime { blocks = markdown(source) }
            assertEquals(source.trim(), blocks.single().text, "Pattern '$pattern' altered literal text")
            assertTrue(elapsed < 500.milliseconds, "Pattern '$pattern' took $elapsed")
        }
    }
}
