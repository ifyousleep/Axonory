package com.ifyou.axonory.presentation

import com.ifyou.axonory.presentation.MarkdownKind.BULLET
import com.ifyou.axonory.presentation.MarkdownKind.CHECK
import com.ifyou.axonory.presentation.MarkdownKind.CODE
import com.ifyou.axonory.presentation.MarkdownKind.HEADING
import com.ifyou.axonory.presentation.MarkdownKind.NUMBER
import com.ifyou.axonory.presentation.MarkdownKind.QUOTE
import com.ifyou.axonory.presentation.MarkdownKind.RULE
import com.ifyou.axonory.presentation.MarkdownKind.TEXT
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.measureTime

class MarkdownTest {
    private fun runs(text: String) = markdown(text).single().runs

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

    @Test fun linksKeepTheirTargetsAndAllowBalancedParens() {
        val wiki = MarkdownLink.Wiki("Лес/Пробы")
        val plan = MarkdownLink.Wiki("Plan")
        val site = MarkdownLink.External("https://a.b")
        val rust = MarkdownLink.External("https://en.wikipedia.org/wiki/Rust_(programming_language)")
        val titled = MarkdownLink.External("https://example.com")
        assertEquals(
            listOf(
                MarkdownRun("Пробы", link = wiki),
                MarkdownRun(" and "),
                MarkdownRun("Plan", link = plan),
                MarkdownRun(", "),
                MarkdownRun("site", strong = true, link = site),
                MarkdownRun(" "),
                MarkdownRun("Rust", link = rust),
                MarkdownRun(" "),
                MarkdownRun("Docs", link = titled),
            ),
            runs(
                "[[Лес/Пробы|Пробы]] and [[Plan]], [**site**](https://a.b) " +
                    "[Rust](https://en.wikipedia.org/wiki/Rust_(programming_language)) " +
                    "[Docs](https://example.com \"Title\")",
            ),
        )
        assertTrue(runs("[[Plan]]").single().isLink)
    }

    @Test fun imagesAreNotLinks() {
        assertEquals(listOf(MarkdownRun("alt")), runs("![alt](img.png)"))
        assertEquals(listOf(MarkdownRun("img.png")), runs("![](img.png)"))
        assertEquals(listOf(MarkdownRun("photo.png")), runs("![[photo.png]]"))
        assertEquals(listOf(MarkdownRun("Sunset")), runs("![[photo.png|Sunset]]"))
        assertTrue(markdown("![]()").single().runs.isEmpty())
        assertEquals(listOf(MarkdownRun("bang!")), runs("bang!"))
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
            "[](https://a.b)",
            "[a](https://a.b (oops",
            "[a](https://a.b\n)",
            "[a](https://a.b \"unterminated",
            "[a](https://a.b \"ok\" extra)",
            "[a](https://a.b 'bad')",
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
                MarkdownRun("b", link = MarkdownLink.External("bar")),
            ),
            runs("[a](foo[b](bar)"),
        )
        assertEquals(
            listOf(
                MarkdownRun("[a](foo"),
                MarkdownRun("b", link = MarkdownLink.External("bar")),
            ),
            runs("[a](foo[b](bar \"Title\")"),
        )
        assertEquals(
            listOf(MarkdownRun("Docs", link = MarkdownLink.External("https://en.wikipedia.org/wiki/Rust_(lang)"))),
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
