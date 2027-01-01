package com.ifyou.axonory.views

import com.ifyou.axonory.knowledge.FileRef
import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.knowledgeIndex
import com.ifyou.axonory.notes.textLinks
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Version
import kotlin.test.Test
import kotlin.test.assertEquals

class LinkWaysTest {
    private val notes = knowledgeIndex(
        listOf("Лес/План.md", "Лес/Сад.md", "Лес/Лук.md", "Дом/Лук.md").map {
            KnowledgeNote(Version(Paths.document("test", it)!!, "id $it", "1"), emptyMap(), false, emptyList())
        },
    )
    private var files = listOf(FileRef("рис", "Лес/план.png"))
    private var reads = 0
    private val paths = Pathfinder {
        reads++
        files
    }

    /** What becomes of the only link of the text. */
    private fun way(text: String) = textLinks(text).single().let {
        paths.ways(notes, text, "Лес/План.md").way(MarkdownLink(it.link, it.heading, it.externalTarget))
    }

    @Test fun everyLinkHasItsWay() {
        for ((text, state) in listOf(
            "[[Сад]]" to LinkState.NOTE,
            "[я](Сад.md#Сосны)" to LinkState.NOTE,
            "![[план.png]]" to LinkState.ATTACHMENT,
            "[[Нет]]" to LinkState.MISSING,
            "[я](../../Сад.md)" to LinkState.MISSING,
            "[[Лук]]" to LinkState.AMBIGUOUS,
            "[[#Сосны]]" to LinkState.SECTION,
            "[я](https://a.b)" to LinkState.WEB,
            "[я](//a.b)" to LinkState.EXTERNAL,
            "[я](file:///tmp/x)" to LinkState.EXTERNAL,
            "[я](%2e%2e/%2e%2e/Сад.md)" to LinkState.MISSING,
        )) {
            assertEquals(state, way(text).state, text)
        }
        assertEquals("id Лес/Сад.md", way("[[Сад]]").note)
        assertEquals(null, way("[[Лук]]").note)
        assertEquals(listOf("Дом/Лук.md", "Лес/Лук.md"), way("[[Лук]]").paths)
    }

    @Test fun onlyAbsoluteWebAddressesLeaveTheApp() {
        assertEquals("https://a/?q=a%7Cb", webAddress("https://a/?q=a|b"))
        assertEquals("https://a/%5E%7B%7D%22%60?q=%7C#x", webAddress("https://a/^{}\"`?q=%7C#x"))
        assertEquals("https://пример.рф/путь", webAddress("https://пример.рф/путь"))
        assertEquals(LinkState.WEB, way("[сайт](https://пример.рф/?q=a|b)").state)
        val rest = "github.com/owner/repo?q=a%20b#часть"
        assertEquals("https://$rest", webAddress("HtTpS://$rest"))
        for (url in listOf("http://localhost:8080/a", "https://[::1]:443/", "https://example.org.")) {
            assertEquals(url, webAddress(url))
        }
        for (url in listOf(
            "https:", "https:///x", "http://?q", "https://#x", "https://a b", "https://a\\b", "https://a/%xx",
            "https://a:0", "https://a:65536", "https://a:bad", "https://a:", "https://a@b", "https://%61", "https://a..b",
            "https://a/\u0000", "https://[bad]", "https://[::1", "https://-a", "https://a-", "https://a_b",
            "//host", "../x", "https%3A//host", "file:///x", "content://x", "intent://x", "javascript:alert(1)", "data:text/plain,x",
        )) {
            assertEquals(null, webAddress(url), url)
        }
        assertEquals(LinkState.EXTERNAL, way("![image](https://host/path)").state)
        assertEquals(LinkState.MISSING, way("[[https://host/path]]").state)
    }

    @Test fun filesAloneAreEnough() {
        val all = listOf("Лес/План.md", "Лес/Сад.md", "Лес/Лук.md", "Дом/Лук.md")
        fun plain(text: String) = textLinks(text).single().let {
            plainWays(text, "Лес/План.md") { all }.way(MarkdownLink(it.link, it.heading, it.externalTarget))
        }
        val garden = plain("[[Сад#Сосны|сад]]")
        assertEquals(LinkState.NOTE to listOf("Лес/Сад.md"), garden.state to garden.paths)
        assertEquals(LinkState.MISSING, plain("[[Нет]]").state)
        val onion = plain("[[Лук]]")
        assertEquals(LinkState.AMBIGUOUS to listOf("Дом/Лук.md", "Лес/Лук.md"), onion.state to onion.paths)
        assertEquals(LinkState.SECTION, plain("[[#Сосны]]").state)
        // Nobody lists the files for a text without links.
        plainWays("Только текст.", "Лес/План.md") { error("read") }
    }

    /** A link that has not been looked up is not opened. */
    @Test fun unknownLinksAreMissing() {
        assertEquals(LinkState.MISSING, LinkWays().way(MarkdownLink(textLinks("[[Сад]]").single().link, null)).state)
    }

    @Test fun otherFilesAreSeenAtOnce() {
        paths.ways(notes, "Только текст.", "Лес/План.md")
        assertEquals(0, reads)
        assertEquals(LinkState.MISSING, way("![[новое.png]]").state)
        files = files + FileRef("новое", "новое.png")
        assertEquals(LinkState.ATTACHMENT, way("![[новое.png]]").state)
    }
}
