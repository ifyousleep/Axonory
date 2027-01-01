package com.ifyou.axonory.storage

import com.ifyou.axonory.contract.LargeVault
import com.ifyou.axonory.search.SearchQuery
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.views.BoardController
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.DurationUnit
import kotlin.time.TimeSource

/** Synthetic 10,000-note search scale verification: zero full scans per keystroke, fast results, Cyrillic & disambiguation. */
class SearchScaleTest {
    private class MemoryVaultFiles(override val identity: String) :
        WorkingFiles,
        StampedFiles,
        SearchFiles {
        override val visible = true
        val files = HashMap<String, String>(20_000)
        var noteCache: String? = null
        val search = HashMap<Int, String>()
        var fetchCalls = 0

        override fun mkdir(path: String) = Status.OK
        override fun digest(text: String) = text.hashCode().toUInt().toString(16) + ":" + text.length
        override fun fetch(name: String): FileValue {
            if (name.startsWith("/")) fetchCalls++
            return FileValue(files[name])
        }

        override fun put(name: String, expected: String?, value: String?): Status {
            if (files[name] != expected) return Status.CONFLICT
            if (value == null) files.remove(name) else files[name] = value
            return Status.OK
        }

        override fun stamps(names: List<String>) = names.mapNotNull { n -> files[n]?.let { n to digest(it) } }.toMap()
        override fun drafts() = emptyList<String>()
        override fun recall() = noteCache
        override fun remember(data: String) {
            noteCache = data
        }

        override fun recallSearch(part: Int) = search[part]
        override fun rememberSearch(part: Int, data: String): Boolean {
            search[part] = data
            return true
        }
    }

    @Test fun readsOnlyRequestedLongNotesAndKeepsThePrefixBounded() {
        val disk = MemoryVaultFiles("22222222-2222-4222-8222-222222222222")
        val cache = SearchCache(RowFiles(disk))
        val text = "startword\n" + ("padding ".repeat(15) + "filler!\n").repeat(8192) + "last tailword"
        val rows = List(100) { i ->
            disk.files["/$i.md"] = text
            Entry("$i", "1", "md", disk.digest(text), "", "$i.md")
        }
        fun snippets(term: String) = cache.snippets(rows, listOf("7", "42", "7"), listOf(term), term)

        val expected = mapOf("7" to "last tailword", "42" to "last tailword")
        val start = TimeSource.Monotonic.markNow()
        assertEquals(expected, snippets("tailword"))
        val cold = start.elapsedNow()
        assertEquals(2, disk.fetchCalls)
        assertEquals(2, snippets("startword").size)
        assertEquals(2, disk.fetchCalls)
        val warmStart = TimeSource.Monotonic.markNow()
        assertEquals(expected, snippets("tailword"))
        assertEquals(4, disk.fetchCalls)
        println("SearchScaleTest(two 1 MiB tails): cold=$cold warm=${warmStart.elapsedNow()}")
    }

    @Test fun searchesTenThousandSyntheticNotesWithoutRescanningOnEachKeystroke() {
        val disk = MemoryVaultFiles("22222222-2222-4222-8222-222222222222")
        disk.files.putAll(LargeVault(10_000).files(disk.identity, disk::digest))
        val vault = WorkingVault(disk)
        assertEquals(
            Status.OK,
            vault.create(
                "Проект 000/Уникальная.md",
                "---\ntype: task\ntitle: Общий заголовок\nproject: Проект 000\nstatus: open\npriority: P1\n---\n" +
                    "Уникальныймаркер полярнаязвезда\n",
            ).status,
        )
        assertEquals(
            Status.OK,
            vault.create(
                "Проект 001/Дубликат.md",
                "---\ntype: task\ntitle: Общий заголовок\nproject: Проект 001\nstatus: open\n---\nсад лес река\n",
            ).status,
        )

        val board = BoardController(vault.store)
        val scanStart = TimeSource.Monotonic.markNow()
        assertTrue(board.show(null, null).confirmed)
        val scanMs = scanStart.elapsedNow().toDouble(DurationUnit.MILLISECONDS)

        val beforeSearchFetches = disk.fetchCalls
        val coldStart = TimeSource.Monotonic.markNow()
        val cyrillic = board.search(SearchQuery("ПОЛЯРНАЯЗВЕЗДА"))
        val coldMs = coldStart.elapsedNow().toDouble(DurationUnit.MILLISECONDS)
        assertEquals(1, cyrillic.hits.size)
        assertEquals("Проект 000/Уникальная.md", cyrillic.hits.single().path)
        assertTrue(cyrillic.hits.single().snippet?.contains("полярнаязвезда") == true)
        assertFalse(cyrillic.partial)

        val warmBodyStart = TimeSource.Monotonic.markNow()
        assertEquals(1, board.search(SearchQuery("ПОЛЯРНАЯЗВЕЗДА")).hits.size)
        val warmBodyMs = warmBodyStart.elapsedNow().toDouble(DurationUnit.MILLISECONDS)

        val titleStart = TimeSource.Monotonic.markNow()
        val ambiguous = board.search(SearchQuery("Общий заголовок"))
        val titleMs = titleStart.elapsedNow().toDouble(DurationUnit.MILLISECONDS)
        assertEquals(2, ambiguous.total)

        val fetchesAfterTitle = disk.fetchCalls
        repeat(5) {
            assertTrue(board.search(SearchQuery("общ")).hits.isNotEmpty())
        }
        assertEquals(fetchesAfterTitle, disk.fetchCalls)
        assertTrue(fetchesAfterTitle - beforeSearchFetches <= 5)

        val bodyStart = TimeSource.Monotonic.markNow()
        val commonBody = board.search(SearchQuery("лес река"))
        val bodyMs = bodyStart.elapsedNow().toDouble(DurationUnit.MILLISECONDS)
        assertTrue(commonBody.total >= 100)

        println(
            "SearchScaleTest(10k): scan=${scanMs}ms coldFirst=${coldMs}ms warmBodyUnique=${warmBodyMs}ms " +
                "warmTitle=${titleMs}ms warmBodyCommon=${bodyMs}ms keystrokeFetches=${disk.fetchCalls - fetchesAfterTitle} " +
                "cacheChars=${disk.search.values.sumOf { it.length }}",
        )
        assertTrue(warmBodyMs < 250.0, "Warm body query took too long: ${warmBodyMs}ms")
        assertTrue(titleMs < 250.0, "Warm title query took too long: ${titleMs}ms")
    }
}
