package com.ifyou.axonory.storage

import com.ifyou.axonory.vault.Status
import java.security.MessageDigest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.measureTime

/** What the search index of notes of a usual length costs. The words of LargeVault are too few to show it. */
class SearchMemoryTest {
    private class Disk :
        WorkingFiles,
        SearchFiles {
        override val identity = "33333333-3333-4333-8333-333333333333"
        override val visible = true
        val search = HashMap<Int, String>()
        var written = 0L
        override fun mkdir(path: String) = Status.OK
        override fun digest(text: String) = MessageDigest.getInstance("SHA-256").digest(text.encodeToByteArray()).toHexString()
        override fun fetch(name: String) = FileValue(null)
        override fun put(name: String, expected: String?, value: String?) = Status.FAILED
        override fun recallSearch(part: Int) = search[part]
        override fun rememberSearch(part: Int, data: String): Boolean {
            search[part] = data
            written += data.length
            return true
        }
    }

    private fun used(): Long {
        repeat(4) {
            System.gc()
            Thread.sleep(50)
        }
        return Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }
    }

    private fun text(random: Random): String {
        val words = HashSet<Int>()
        while (words.size < WORDS) words += random.nextInt(VOCABULARY)
        return words.joinToString(" ") { "слов" + it.toString().padStart(5, '0') }
    }

    private fun fill(disk: Disk, rows: List<Entry>): Duration {
        val random = Random(7)
        val cache = SearchCache(RowFiles(disk))
        for (row in rows) cache.record(row.id, row.hash, text(random))
        return measureTime { assertTrue(cache.indexMissing(rows, null)) }
    }

    @Test fun tenThousandNotesOfThreeHundredWordsFitIntoAHundredMegabytes() {
        val disk = Disk()
        val rows = List(NOTES) { i ->
            Entry("${i.toString().padStart(8, '0')}-0000-4000-8000-000000000000", "1", "md", disk.digest("$i"), "", "$i.md")
        }
        val write = fill(disk, rows)
        val whole = disk.written
        val before = used()
        val cache = SearchCache(RowFiles(disk))
        val load = measureTime { assertEquals(NOTES, cache.match(rows, listOf("слов00001"), emptyMap()).indexed) }
        val index = (used() - before) / 1_000_000
        val query = measureTime { assertEquals(NOTES, cache.match(rows, listOf("слов0", "слов1"), emptyMap()).matchedIds.size) }

        disk.written = 0
        val removed = rows.take(10)
        val evict = removed.map { measureTime { cache.evict(it.id) } }.sorted()[removed.size / 2]
        val share = disk.written / removed.size
        println(
            "SearchMemoryTest(10k x 300): index=${index}MB chars=$whole write=$write load=$load query=$query evict=$evict evictChars=$share",
        )
        assertTrue(index in 1..100, "The index takes $index MB")
        assertTrue(share < whole / 16, "$share of $whole characters were written again to erase one note")
    }

    private companion object {
        const val NOTES = 10_000
        const val WORDS = 300
        const val VOCABULARY = 40_000
    }
}
