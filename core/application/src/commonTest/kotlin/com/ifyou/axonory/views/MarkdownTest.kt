package com.ifyou.axonory.views

import com.ifyou.axonory.views.MarkdownKind.BULLET
import com.ifyou.axonory.views.MarkdownKind.CHECK
import com.ifyou.axonory.views.MarkdownKind.CODE
import com.ifyou.axonory.views.MarkdownKind.HEADING
import com.ifyou.axonory.views.MarkdownKind.NUMBER
import com.ifyou.axonory.views.MarkdownKind.QUOTE
import com.ifyou.axonory.views.MarkdownKind.RULE
import com.ifyou.axonory.views.MarkdownKind.TEXT
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MarkdownTest {
    private fun runs(text: String) = markdown(text).single().runs

    @Test fun blocksStandOnLinesOfTheirOwn() {
        val blocks = markdown("# Кедр ##\nОдин\nдва\n\n> мысль\n> дальше\n***\n```kotlin\nval a = **1**\n\n```\nконец")
        assertEquals(listOf(HEADING, TEXT, QUOTE, RULE, CODE, TEXT), blocks.map { it.kind })
        assertEquals(listOf("Кедр", "Один\nдва", "мысль\nдальше", "", "val a = **1**\n", "конец"), blocks.map { it.text })
        assertEquals(1, blocks[0].level)
    }

    @Test fun itemsKnowTheirSignAndDepth() {
        val blocks = markdown("- a\n  - [x] b\n    1. c\n  - [ ] d\n* e\n\ttext\n2) f")
        assertEquals(listOf(BULLET, CHECK, NUMBER, CHECK, BULLET, NUMBER), blocks.map { it.kind })
        assertEquals(listOf(0, 1, 2, 1, 0, 0), blocks.map { it.level })
        assertEquals(listOf(true, false), blocks.filter { it.kind == CHECK }.map { it.done })
        assertEquals("e\ntext", blocks[4].text)
        assertEquals(listOf("1.", "2)"), blocks.filter { it.kind == NUMBER }.map { it.number })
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
                MarkdownRun("Пробы", link = true),
                MarkdownRun(" and "),
                MarkdownRun("Plan", link = true),
                MarkdownRun(", "),
                MarkdownRun("site", strong = true, link = true),
            ),
            runs("[[Лес/Пробы|Пробы]] and [[Plan]], [**site**](https://a.b)"),
        )
    }

    @Test fun unknownAndUnpairedSignsStay() {
        val texts = listOf("2 * 3 * 4", "snake_case_name", "**open", "a ` b", "| a | b |", "<b>x</b>", "[ ] x", "#tag", "[a] (b)", "a ****")
        for (text in texts) {
            assertEquals(listOf(MarkdownRun(text)), runs(text), text)
        }
        assertEquals("*a*", markdown("\\*a\\*").single().text)
    }

    @Test fun anythingCanBeRead() {
        assertTrue(markdown("").isEmpty())
        assertEquals("a", markdown("```\na").single().text)
        assertEquals("тест", markdown("тест\r\n").single().text)
        for (sign in listOf("*", "**a ", "[", "`", "``a`", "> ", "*_", "- ", "\\", "~~")) markdown(sign.repeat(4000 / sign.length))
    }
}
