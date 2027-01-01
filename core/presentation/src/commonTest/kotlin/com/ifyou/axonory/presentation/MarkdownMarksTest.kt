package com.ifyou.axonory.presentation

import com.ifyou.axonory.presentation.MarkdownMarkKind.BULLET
import com.ifyou.axonory.presentation.MarkdownMarkKind.CHECK
import com.ifyou.axonory.presentation.MarkdownMarkKind.CODE
import com.ifyou.axonory.presentation.MarkdownMarkKind.CODE_BLOCK
import com.ifyou.axonory.presentation.MarkdownMarkKind.EMPHASIS
import com.ifyou.axonory.presentation.MarkdownMarkKind.HEADING
import com.ifyou.axonory.presentation.MarkdownMarkKind.LINK
import com.ifyou.axonory.presentation.MarkdownMarkKind.NUMBER
import com.ifyou.axonory.presentation.MarkdownMarkKind.QUOTE
import com.ifyou.axonory.presentation.MarkdownMarkKind.RULE
import com.ifyou.axonory.presentation.MarkdownMarkKind.SIGN
import com.ifyou.axonory.presentation.MarkdownMarkKind.STRONG
import com.ifyou.axonory.presentation.MarkdownMarkKind.STRUCK
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MarkdownMarksTest {
    private fun marks(text: String) = markdownMarks(text).map { it.kind to text.substring(it.start, it.end) }

    @Test fun liveLinksKeepOnlyTheirOwnDestinations() {
        val url = "https://github.com/org/docs?q=test%20value#one"
        val text = "Private 🌲 [Guide](<$url> \"Title\") [Guide](http://example.org) " +
            "[bad](javascript:alert(1)) [local](../file.md) [[Note]] `[code](https://a.b)`"
        val links = markdownMarks(text).filter { it.web != null }
        assertEquals(listOf(url, "http://example.org"), links.map { it.web?.webUrl })
        assertEquals(listOf("Guide", "Guide"), links.map { text.substring(it.labelStart, it.labelEnd) })
        assertEquals(links.map { it.web }, markdown(text).flatMap { it.runs }.filter { it.text == "Guide" }.map { it.link })
    }

    @Test fun multilineWebLabelsOnlyCoverVisibleLettersOnTheirLine() {
        val url = "https://example.org/docs#part"
        for (newline in listOf("\n", "\r\n")) {
            for (label in listOf("one🌲\ntwo", "\none🌲\ntwo", "one🌲\ntwo\n", "\none🌲\ntwo\n")) {
                val text = "Before [$label]($url) after".replace("\n", newline)
                val links = markdownMarks(text).filter { it.web != null }
                for (mark in links) {
                    assertTrue(mark.start <= mark.labelStart && mark.labelStart < mark.labelEnd && mark.labelEnd <= mark.end, text)
                    assertEquals(url, mark.web?.webUrl)
                    assertEquals(text.indexOf('['), mark.webStart)
                    assertEquals(text.indexOf(')') + 1, mark.webEnd)
                }
                assertEquals(listOf("one🌲", "two"), links.map { text.substring(it.labelStart, it.labelEnd) })
            }
        }
    }

    @Test fun blocksShowTheirSigns() {
        assertEquals(listOf(HEADING to "## Кедр ##", SIGN to "## ", SIGN to " ##"), marks("## Кедр ##"))
        assertEquals(listOf(2, 0, 0), markdownMarks("## Кедр ##").map { it.level })
        assertEquals(listOf(QUOTE to "> а", SIGN to "> ", QUOTE to ">б", SIGN to ">"), marks("> а\r\n  >б\r\n"))
        assertEquals(listOf(RULE to "* * *"), marks("  * * * \n"))
        assertEquals(listOf(BULLET to "-", NUMBER to "12.", BULLET to "+"), marks("- а\n  12. б\n+ в"))
    }

    @Test fun checksKnowTheirBrackets() {
        val text = "- [ ] а\n\t* [x] б\n- [X]\n1. [x] в"
        assertEquals(listOf("[ ]", "[x]", "[X]"), marks(text).filter { it.first == CHECK }.map { it.second })
        assertEquals(listOf(false, true, true), markdownMarks(text).filter { it.kind == CHECK }.map { it.done })
    }

    @Test fun codeIsMarkedLineByLine() {
        assertEquals(
            listOf(
                CODE_BLOCK to "```kotlin", SIGN to "```kotlin", CODE_BLOCK to "**a** [[б]]", CODE_BLOCK to "# в", CODE_BLOCK to "```",
                SIGN to "```", STRONG to "**г**", SIGN to "**", SIGN to "**",
            ),
            marks("```kotlin\n**a** [[б]]\n\n# в\n```\n**г**"),
        )
        assertEquals(listOf(CODE_BLOCK to "~~~", SIGN to "~~~", CODE_BLOCK to "а"), marks("~~~\nа"))
    }

    @Test fun signsNest() {
        assertEquals(
            listOf(
                STRONG to "**b *c***", SIGN to "**", EMPHASIS to "*c*", SIGN to "*", SIGN to "*", SIGN to "**",
                STRUCK to "~~d~~", SIGN to "~~", SIGN to "~~", CODE to "`` *e* ``", SIGN to "`` ", SIGN to " ``", SIGN to "\\",
            ),
            marks("a **b *c*** ~~d~~ `` *e* `` \\*"),
        )
        for (text in listOf("2 * 3 * 4", "snake_case_name", "**open", "[ ] x", "#tag", "[а] (б)", "[[а]")) {
            assertEquals(emptyList(), marks(text), text)
        }
    }

    @Test fun linksStepBackBehindTheirNames() {
        assertEquals(listOf(LINK to "[[Лес|там]]", SIGN to "[[Лес|", SIGN to "]]"), marks("я [[Лес|там]]"))
        assertEquals(listOf(LINK to "![я](а.png)", SIGN to "![", SIGN to "](а.png)"), marks("![я](а.png)"))
        assertEquals(
            listOf(LINK to "[**я**](https://a.b)", SIGN to "[", STRONG to "**я**", SIGN to "**", SIGN to "**", SIGN to "](https://a.b)"),
            marks("[**я**](https://a.b)"),
        )
    }

    /** The signs of the quote in between belong to the quote. */
    @Test fun nothingLeavesItsLine() {
        assertEquals(
            listOf(
                QUOTE to "> **а",
                SIGN to "> ",
                STRONG to "**а",
                SIGN to "**",
                QUOTE to "> б** в",
                SIGN to "> ",
                STRONG to "б**",
                SIGN to "**",
            ),
            marks("> **а\r\n> б** в"),
        )
    }

    @Test fun quoteGoesOnWithoutItsSign() {
        assertEquals(listOf(QUOTE to "> а", SIGN to "> ", QUOTE to "б"), marks("> а\n  б\n\nв"))
    }

    /** Only a line feed ends a line. Other separators belong to the text and move nothing. */
    @Test fun otherSeparatorsMoveNothing() {
        for (end in listOf("\u2028", "\u2029", "\u0085", "\r\r\n", "\u2028б")) {
            assertEquals("[x]", marks("- [x] а$end").single { it.first == CHECK }.second)
            for (line in listOf("## **а**", "> **а**", "- **а**", "1. **а**")) {
                val found = marks(line + end)
                assertEquals(listOf("**а**"), found.filter { it.first == STRONG }.map { it.second }, line)
                assertEquals(listOf("**", "**"), found.filter { it.first == SIGN && '*' in it.second }.map { it.second }, line)
            }
        }
    }

    @Test fun headerHasNoMarks() {
        val header = "---\ntitle: \"[[а]]\"\n---\n"
        val text = "$header# б [[в]]"
        val body = markdownMarks(text.substring(header.length))
        val moved = body.map { it.copy(start = it.start + header.length, end = it.end + header.length) }
        assertEquals(moved, markdownMarks(text, header.length))
    }

    /** Without its signs the source says the same as the page, whatever was typed. */
    @Test fun marksAgreeWithThePage() {
        val random = Random(20261229)
        val pieces = listOf(
            "\n", "\r\n", "\n\n", "# ", " ##", "- ", "- [x] ", "1. ", "> ", "***\n", "```\n", "`", "``", "**", "*", "_", "~~", "[[", "]]",
            "|", "[", "](", ")", "!", "\\", "\t", " ", "    ", "слово", "a", "😀", "и\u0306",
        )
        val omitted = setOf(SIGN, BULLET, NUMBER, CHECK, RULE)
        repeat(20_000) {
            val text = (0..random.nextInt(24)).joinToString("") { pieces.random(random) }
            val marks = markdownMarks(text)
            val kept = text.toCharArray()
            for (mark in marks) {
                assertTrue(mark.start < mark.end && '\n' !in text.substring(mark.start, mark.end), text)
                if (mark.kind in omitted) kept.fill(' ', mark.start, mark.end)
                if (mark.hides) {
                    assertTrue(
                        mark.kind in omitted && mark.from <= mark.start && mark.end <= mark.to && mark.to <= text.length,
                        text,
                    )
                }
            }
            val blocks = markdown(text)
            assertEquals(blocks.joinToString("") { block -> block.text }.solid(), kept.concatToString().solid(), text)
            // A page and the editor find the same place by the beginnings of the blocks.
            for ((block, next) in blocks.zipWithNext()) assertTrue(block.start < next.start, text)
            for (block in blocks) {
                assertTrue(block.start == 0 || text[block.start - 1] == '\n', text)
                val end = blocks.find { next -> next.start > block.start }?.start ?: text.length
                val said = kept.concatToString(block.start, end).solid()
                assertEquals(block.text.solid(), said, text)
                var prevSource = -1
                for (pos in 0..block.text.length) {
                    val src = block.sourceOf(pos)
                    assertTrue(src in block.start..text.length, "$text pos=$pos src=$src start=${block.start}")
                    assertTrue(src >= prevSource, "$text pos=$pos src=$src prev=$prevSource")
                    prevSource = src
                }
                if (block.text.isNotEmpty()) {
                    var prevShown = -1
                    for (src in block.start..block.end) {
                        val pos = block.shownOf(src)
                        assertTrue(pos in 0..block.text.length, "$text src=$src pos=$pos")
                        assertTrue(pos >= prevShown, "$text src=$src pos=$pos prev=$prevShown")
                        prevShown = pos
                    }
                }
            }
            // The page finds the brackets of a check by its number.
            val checks = blocks.filter { block -> block.kind == MarkdownKind.CHECK }.map { block -> block.done }
            assertEquals(checks, marks.filter { mark -> mark.kind == CHECK }.map { mark -> mark.done }, text)
        }
    }

    @Test fun sourceAndShownOffsetsMatchAcrossLongWikiLinks() {
        val links = (1..6).joinToString(" ") { "[[Очень длинное имя целевой заметки номер $it для проверки смещения|с$it]]" }
        val phrase = "Целевая фраза в конце"
        val source = "$links $phrase"
        val block = markdown(source).single()
        val srcPhrase = source.indexOf(phrase)
        val shownPhrase = block.text.indexOf(phrase)
        assertTrue(srcPhrase >= 390, "srcPhrase=$srcPhrase")
        assertEquals(srcPhrase, block.sourceOf(shownPhrase))
        assertEquals(shownPhrase, block.shownOf(srcPhrase))
        // Quotes, escapes and CRLF code blocks keep exact offsets as well.
        val quoted = "> \\*а\\* [[Длинная цель|б]] в\r\n> г"
        val qBlock = markdown(quoted).single()
        assertEquals(quoted.indexOf('в'), qBlock.sourceOf(qBlock.text.indexOf('в')))
        assertEquals(quoted.indexOf('г'), qBlock.sourceOf(qBlock.text.indexOf('г')))
        val code = "```\r\nпервая\r\nвторая\r\n```"
        val cBlock = markdown(code).single()
        assertEquals(code.indexOf("вторая"), cBlock.sourceOf(cBlock.text.indexOf("вторая")))
        assertEquals(cBlock.text.indexOf("вторая"), cBlock.shownOf(code.indexOf("вторая")))
    }

    private fun String.solid() = filterNot { it.isWhitespace() }

    /** What is seen while the cursor is at ^ in the text: signs out of the way are left out. */
    private fun live(marked: String): String {
        val place = marked.indexOf('^')
        val text = if (place < 0) marked else marked.removeRange(place, place + 1)
        val kept = text.toCharArray()
        // Without a cursor nothing is touched.
        for (mark in markdownMarks(text)) if (if (place < 0) mark.hides else mark.hidden(place, place)) kept.fill('·', mark.start, mark.end)
        return kept.concatToString().replace("·", "")
    }

    @Test fun signsComeBackAtTheCursor() {
        assertEquals("а б в", live("а **б** *в*"))
        for (text in listOf("а ^**б** *в*", "а **б^** *в*", "а **б**^ *в*")) assertEquals("а **б** в", live(text), text)
        // An inner pair has its signs only when the cursor is at it.
        assertEquals("**б в**", live("**^б *в***"))
        assertEquals("**б *в***", live("**б *^в***"))
        assertEquals("я там и `к`", live("я [[Лес|там]] и `к^`"))
        assertEquals("я [[Лес|там]] и к", live("я [[Лес|т^ам]] и `к`"))
        assertEquals("[а](б.md) *", live("[а^](б.md) \\*"))
        assertEquals("а \\*", live("[а](б.md) \\^*"))
        assertEquals("Лес\n## Кедр ##", live("# Лес\n## Ке^др ##"))
        assertEquals("а\n> б", live("> а\n> б^"))
        // The whole line of an item shows no signs, only the place of the bullet does.
        assertEquals(" а\n  б", live("- а^\n- [ ] б"))
        assertEquals("- а\n  б", live("-^ а\n- [ ] б"))
        assertEquals(" а\n- [ ] б", live("- а\n- [ ]^ б"))
    }

    /** The signs of one text come and go together, on every line that it stands on, and so do both fences. */
    @Test fun signsBelongToTheWhole() {
        assertEquals("**а\nб**", live("**а\n^б**"))
        assertEquals("а\r\nб", live("> **а\r\n> б**"))
        assertEquals("```kt\nа\n\nб\n```\nв", live("```kt\nа\n^\nб\n```\nв"))
        assertEquals("\nа\n\nв", live("```kt\nа\n```\nв^"))
        assertEquals("```\nа\n\nб", live("```\nа\n\nб^"))
        assertEquals("\nа", live("```\nа"))
    }

    /** What would leave nothing to see stays. */
    @Test fun signsWithoutWordsStay() {
        for (text in listOf("# ", "## ##", "` `")) assertEquals(text, live(text), text)
    }

    @Test fun marksScaleLinearly() {
        for (pattern in listOf("**a ", "**a**\n", "[a](b) ", "> *a\n", "\\*", "- [ ] a `b`\n", "~~a\n", "*_")) {
            assertLinear(pattern, 64 * 1024) { markdownMarks(it) }
        }
    }
}
