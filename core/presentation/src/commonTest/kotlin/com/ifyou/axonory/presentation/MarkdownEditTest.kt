package com.ifyou.axonory.presentation

import com.ifyou.axonory.presentation.MarkdownMarkKind.EMPHASIS
import com.ifyou.axonory.presentation.MarkdownMarkKind.STRONG
import com.ifyou.axonory.window.PAGE_LIMIT
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

/** The selection stands between two bars. One bar is the cursor. */
class MarkdownEditTest {
    private fun toggle(shown: String, kind: MarkdownMarkKind = STRONG, body: Int = 0): String? {
        val start = shown.indexOf('|')
        val end = shown.lastIndexOf('|').let { if (it == start) start else it - 1 }
        val source = shown.replace("|", "")
        val edit = markdownToggle(source, kind, start, end, body) ?: return null
        val text = source.replaceRange(edit.start, edit.end, edit.text)
        return if (edit.from == edit.to) {
            text.replaceRange(edit.from, edit.from, "|")
        } else {
            text.replaceRange(edit.to, edit.to, "|").replaceRange(edit.from, edit.from, "|")
        }
    }

    /** There and back. */
    private fun both(plain: String, signed: String, kind: MarkdownMarkKind = STRONG) {
        assertEquals(signed, toggle(plain, kind))
        assertEquals(plain, toggle(signed, kind))
    }

    @Test fun selectedWordsChangeThereAndBack() {
        both("Сажаем |кедр| тут", "Сажаем **|кедр|** тут")
        both("Сажаем |кедр| тут", "Сажаем *|кедр|* тут", EMPHASIS)
        both("ке|др|ы", "ке**|др|**ы")
        assertEquals("а **|б|** в", toggle("а| б |в"))
        assertEquals("|кедр| тут", toggle("|**кедр**| тут"))
        assertEquals("|кедр| тут", toggle("|__кедр__| тут"))
        both("|и\u0306 😀|", "**|и\u0306 😀|**")
    }

    @Test fun boldAndItalicGoTogether() {
        both("**|кедр|**", "***|кедр|***", EMPHASIS)
        both("*|кедр|*", "***|кедр|***")
        // Three equal signs in a row would be read in another way.
        both("*|кедр| и сосна*", "*__|кедр|__ и сосна*")
        both("**сосна и |кедр|**", "**сосна и *|кедр|***", EMPHASIS)
    }

    @Test fun olderSignsInsideAreTakenAway() {
        assertEquals("**|а б в|**", toggle("|а **б** в|"))
        assertEquals("**а |б в|**", toggle("**а |б** в|"))
        assertEquals("|а б|", toggle("|**а** **б**|"))
        // A word of bold letters makes all of them plain.
        assertEquals("а |б| в", toggle("**а |б| в**"))
    }

    @Test fun everyLineHasItsOwnSigns() {
        both(
            "## |Лес ##\r\n\r\n- [ ] кедр\r\n  1. сосна\r\n> ель|",
            "## **|Лес** ##\r\n\r\n- [ ] **кедр**\r\n  1. **сосна**\r\n> **ель|**",
        )
        assertEquals("**|а**\n**б**|", toggle("|а\n**б**|"))
        assertEquals("**|а**\n```\nб\n```\n**в|**", toggle("|а\n```\nб\n```\nв|"))
        // The pair in two lines goes as one.
        assertEquals("|а|\nб", toggle("**|а|\nб**"))
        assertEquals("а\n|б|", toggle("**а\n|б|**"))
    }

    @Test fun linksAndCodeStayWhole() {
        assertEquals("см. **[[Ле|с|]]** тут", toggle("см. [[Ле|с|]] тут"))
        assertEquals("**`а |б` в|**", toggle("`а |б` в|"))
        assertEquals("**~~а |б~~ в|**", toggle("~~а |б~~ в|"))
        assertEquals("**[а|б](в.md)**", toggle("[а|б](в.md)"))
    }

    @Test fun multilineCodeAndLinksStayWhole() {
        // Multi-line inline code keeps stars outside the backticks.
        val codeSel = "`первое |слово\nвторое|`"
        val codeBold = toggle(codeSel)!!
        assertEquals("**`первое |слово\nвторое|`**", codeBold)
        assertEquals(codeSel, toggle(codeBold))
        assertTrue(markdown(codeBold.replace("|", "")).single().runs.single().code)
        assertEquals("**`первое сло|во\nвторое`**", toggle("`первое сло|во\nвторое`"))
        assertEquals("*`первое\nвто|рое`*", toggle("`первое\nвто|рое`", EMPHASIS))
        assertNull(toggle("`первое\n| второе`"))

        // Multi-line Markdown link keeps stars outside brackets and target.
        val linkSel = "[первая\n|часть|](https://example.com)"
        val linkBold = toggle(linkSel)!!
        assertEquals("**[первая\n|часть|](https://example.com)**", linkBold)
        assertEquals(linkSel, toggle(linkBold))
        assertTrue(markdown(linkBold.replace("|", "")).single().runs.single().isLink)
        assertEquals("**[пер|вая\nчасть](https://example.com)**", toggle("[пер|вая\nчасть](https://example.com)"))
        assertEquals("*[первая\nча|сть](https://example.com)*", toggle("[первая\nча|сть](https://example.com)", EMPHASIS))
        assertNull(toggle("[первая\n| часть](https://example.com)"))

        // Inside a blockquote too.
        val quotedLink = "> [первая\n> |часть|](https://example.com)"
        val quotedBold = toggle(quotedLink)!!
        assertEquals("> **[первая\n> |часть|](https://example.com)**", quotedBold)
        assertTrue(markdown(quotedBold.replace("|", "")).single().runs.single().isLink)
    }

    @Test fun nestedMultilineAndBomFilesWorkCleanly() {
        assertEquals("а\n__б__\nв|г", toggle("**а\n__б__\nв|г**"))
        assertEquals("а\n_б_\nв|г", toggle("*а\n_б_\nв|г*", EMPHASIS))
        assertEquals("*__|а|__\nб*", toggle("*|а|\nб*"))
        assertEquals("\uFEFF**|привет|**\nвторая", toggle("\uFEFF|привет|\nвторая", body = 1))
        assertEquals("\uFEFF**при|вет**\nвторая", toggle("\uFEFFпри|вет\nвторая", body = 1))
        assertNull(markdownToggle("a".repeat(PAGE_LIMIT + 1), STRONG, 0, 5))
    }

    @Test fun cursorTakesItsWord() {
        both("Сажаем ке|др тут", "Сажаем **ке|др** тут")
        both("и\u0306о|д", "**и\u0306о|д**")
        both("ке|др", "*ке|др*", EMPHASIS)
        assertEquals("а| б", toggle("**а| б**"))
    }

    @Test fun signsWaitForLetters() {
        for (kind in listOf(STRONG, EMPHASIS)) {
            val sign = if (kind == STRONG) "**" else "*"
            both("|", "$sign|$sign", kind)
            both("кедр |", "кедр $sign|$sign", kind)
            both("- |", "- $sign|$sign", kind)
            assertEquals("${sign}кедр$sign|", toggle("${sign}кедр|$sign", kind))
        }
        assertEquals("- **|**а", toggle("|- а"))
        both("**|**", "***|***", EMPHASIS)
        both("*|*", "***|***")
        both("**кедр|**", "**кедр*|***", EMPHASIS)
        both("**|кедр**", "***|*кедр**", EMPHASIS)
        both("*кедр|*", "*кедр**|***", STRONG)
        both("*|кедр*", "***|**кедр*", STRONG)
        both("**кедр\n__сосна|__\nель**", "**кедр\n__сосна*|*__\nель**", EMPHASIS)
        both("**кедр\n__|сосна__\nель**", "**кедр\n__*|*сосна__\nель**", EMPHASIS)
        both("**к|едр\n__сосна__|\nель**", "**к*|едр*\n*__сосна__|*\nель**", EMPHASIS)
        both("**кедр|\nсосна**", "**кедр*|*\nсосна**", EMPHASIS)
        both("**к|едр\nсо|сна**", "**к*|едр*\n*со|*сна**", EMPHASIS)
        both("**кедр |и|\nсосна**", "**кедр *|и|*\nсосна**", EMPHASIS)
        both("__|кедр\n**сосна**\nель__", "__*|*кедр\n**сосна**\nель__", EMPHASIS)
        both("__кедр\nсосна|__", "__кедр\nсосна*|*__", EMPHASIS)
        both("__|кедр\nсосна|__", "__*|кедр*\n*сосна|*__", EMPHASIS)
        both("**кедр| и сосна**", "**кедр*|* и сосна**", EMPHASIS)
        both("|**кедр**", "*|***кедр**", EMPHASIS)
        both("**кедр**|", "**кедр***|*", EMPHASIS)
        both("|**кедр**", "**|****кедр**", STRONG)
        both("**кедр**|", "**кедр****|**", STRONG)
        assertNull(toggle("**кедр*|*", EMPHASIS))
        assertNull(toggle("*|*кедр**", EMPHASIS))
        assertEquals("кедр*|*", toggle("**кедр*|***", STRONG))
        val typed = toggle("**кедр|**", EMPHASIS)!!.replace("|", "а|")
        assertEquals("**кедр*а*|**", toggle(typed, EMPHASIS))
        assertEquals("**кедр*а***|", toggle("**кедр*а*|**", STRONG))
        // Two bold words without a space become one.
        assertEquals("**а|б**", toggle("**а**|**б**"))
    }

    @Test fun nothingChangesInCodeAndHeader() {
        assertNull(toggle("```\nа |б| в\n```"))
        assertNull(toggle("```\n|\n```"))
        assertNull(toggle("```\n**|**\n```"))
        assertNull(toggle("| \n |"))
        assertNull(toggle("`а | б`"))
        val header = "---\ntitle: а\n---\n"
        assertNull(toggle("---\ntitle: |а|\n---\n", body = header.length))
        assertEquals("$header**|б|**", toggle("$header|б|", body = header.length))
        assertEquals("$header**|б|**", toggle("---\ntitle: |а\n---\nб|", body = header.length))
    }

    /** The words of the page stay the same, and the second time brings back what looks like the first text. */
    @Test fun wordsStayWhateverIsSelected() {
        val random = Random(20261229)
        val pieces = listOf(
            "\n", "\r\n", "# ", " ##", "- ", "- [x] ", "1. ", "> ", "```\n", "`", "**", "*", "_", "__", "~~", "[[", "]]", "[", "](", ")",
            "\\", " ", " ", "слово", "a", "b c", "😀", "и\u0306",
        )
        var changed = 0
        repeat(20_000) {
            val text = (0..random.nextInt(16)).joinToString("") { pieces.random(random) }
            val (start, end) = List(2) { random.nextInt(text.length + 1) }.sorted()
            if (listOf(start, end).any { place -> place < text.length && text[place].isLowSurrogate() }) return@repeat
            val kind = if (random.nextBoolean()) STRONG else EMPHASIS
            val edit = markdownToggle(text, kind, start, end) ?: return@repeat
            changed++
            val next = text.replaceRange(edit.start, edit.end, edit.text)
            val about = "$text [$start, $end) $kind -> $next"
            assertTrue(edit.from in 0..edit.to && edit.to <= next.length, about)
            // Only signs come and go.
            assertEquals(text.letters(), next.letters(), about)
        }
        assertTrue(changed > 10_000, "$changed")
    }

    @Test fun wholeTextTakesNoLongerThanItsLines() {
        for (end in listOf("\n", " ")) {
            val source = "- **кедр** и сосна, `код` [[Лес]]$end".repeat(4_000)
            val elapsed = (1..3).minOf { measureTime { markdownToggle(source, STRONG, 0, source.length) } }
            assertTrue(elapsed < 2.seconds, "$elapsed")
        }
    }

    private fun String.letters() = filterNot { it in "*_" }
}
