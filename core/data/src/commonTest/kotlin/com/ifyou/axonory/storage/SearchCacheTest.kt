package com.ifyou.axonory.storage

import com.ifyou.axonory.search.SearchQuery
import com.ifyou.axonory.search.SearchSort
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.views.BoardController
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SearchCacheTest {
    private class DeviceFiles :
        WorkingFiles,
        StampedFiles,
        SearchFiles {
        override val identity = "11111111-1111-4111-8111-111111111111"
        override val visible = true
        val files = mutableMapOf<String, String>()
        var cache: String? = null
        val parts = mutableMapOf<Int, String>()
        val searchCache get() = parts.values.joinToString("\n")
        val written = mutableListOf<Int>()
        var full = false
        var stuck = false
        var fetches = 0
        var onRead: () -> Unit = {}

        override fun mkdir(path: String) = Status.OK
        override fun digest(text: String) = text.hashCode().toUInt().toString(16) + ":" + text.length
        override fun fetch(name: String): FileValue {
            if (name.startsWith("/")) {
                fetches++
                onRead()
            }
            return FileValue(files[name])
        }

        override fun put(name: String, expected: String?, value: String?): Status {
            if (files[name] != expected) return Status.CONFLICT
            if (value == null) files.remove(name) else files[name] = value
            return Status.OK
        }

        override fun stamps(names: List<String>) = names.mapNotNull { n -> files[n]?.let { n to digest(it) } }.toMap()
        override fun drafts() = emptyList<String>()
        override fun recall() = cache
        override fun remember(data: String) {
            cache = data
        }

        override fun recallSearch(part: Int) = parts[part]
        override fun rememberSearch(part: Int, data: String): Boolean {
            check(!full)
            if (stuck) return false
            written += part
            parts[part] = data
            return true
        }
    }

    @Test fun findsSnippetBeyondWarmPrefix() {
        val disk = DeviceFiles()
        val vault = WorkingVault(disk)
        assertEquals(Status.OK, vault.initialize(null).status)
        val text = "---\ntype: note\ntitle: Дневник\n---\n" + "строка.\n".repeat(9000) + "На краю маяк 🌊"
        assertEquals(Status.OK, vault.create("long.md", text).status)
        val board = BoardController(vault.store)
        assertTrue(board.show(null, null).confirmed)
        assertTrue(board.indexSearch { _, _ -> true })
        val hit = board.search(SearchQuery("МАЯК")).hits.single()
        assertEquals("long.md", hit.path)
        assertEquals("На краю маяк 🌊", hit.snippet)
    }

    @Test fun exactTailPhraseReplacesPartialLeadInGlobalSearch() {
        val disk = DeviceFiles()
        val vault = WorkingVault(disk)
        assertEquals(Status.OK, vault.initialize(null).status)
        val text = "polar nearby\n" + "padding\n".repeat(9000) + "A polar star appears"
        assertEquals(Status.OK, vault.create("sky.md", text).status)
        val board = BoardController(vault.store)
        assertTrue(board.show(null, null).confirmed)
        assertTrue(board.indexSearch { _, _ -> true })

        val before = disk.fetches
        val hit = board.search(SearchQuery("polar star")).hits.single()
        assertEquals("A polar star appears", hit.snippet)
        assertEquals(before + 1, disk.fetches)
    }

    @Test fun exactLeadDoesNotConsumeTheBudgetForPartialLeadsOrChangeRanking() {
        val vault = WorkingVault(DeviceFiles())
        assertEquals(Status.OK, vault.initialize(null).status)
        val header = "---\ntype: note\ntitle: Sky\n---\n"
        assertEquals(Status.OK, vault.create("a.md", header + "Polar Star above").status)
        repeat(26) { i ->
            assertEquals(Status.OK, vault.create("b$i.md", header + "polar nearby\nA polar star appears").status)
        }
        val board = BoardController(vault.store)
        assertTrue(board.show(null, null).confirmed)
        assertTrue(board.indexSearch { _, _ -> true })
        val query = SearchQuery("polar star", sort = SearchSort.PATH)
        val preliminary = board.search(query) { false }
        val answer = board.search(query)

        assertEquals("Polar Star above", answer.hits.first().snippet)
        assertEquals(25, answer.hits.count { it.snippet == "A polar star appears" })
        assertEquals("polar nearby", answer.hits.last().snippet)
        assertEquals(preliminary.hits.map { it.copy(snippet = null) }, answer.hits.map { it.copy(snippet = null) })
    }

    @Test fun coldAndWarmPreferTheFirstExactPhraseAcrossTheUnicodeBoundary() {
        val disk = DeviceFiles()
        val files = RowFiles(disk)
        val start = "полярная рядом\n"
        val body = start.padEnd(65_535) + "🌊\n🌲 Полярная звезда!\nдругая полярная звезда"
        val source = "---\ntitle: Полярная звезда\n---\n$body"
        val row = Entry("id", "1", "md", disk.digest(source), "", "long.md")
        disk.files["/long.md"] = source
        val cache = SearchCache(files)
        fun find(phrase: String) = cache.snippets(listOf(row), listOf(row.id), phrase.split(' '), phrase)[row.id]

        repeat(2) {
            assertEquals("🌲 Полярная звезда!", find("полярная звезда"))
            assertEquals("полярная рядом", find("рядом"))
        }
        assertEquals(2, disk.fetches)
    }

    @Test fun rejectsChangedAndMissingTailsUntilTheIndexCatchesUp() {
        val disk = DeviceFiles()
        val vault = WorkingVault(disk)
        assertEquals(Status.OK, vault.initialize(null).status)
        val prefix = "first\n" + "padding ".repeat(8200) + "\n"
        assertEquals(Status.OK, vault.create("log.md", prefix + "old beacon").status)
        val board = BoardController(vault.store)
        assertTrue(board.show(null, null).confirmed)
        assertTrue(board.indexSearch { _, _ -> true })
        val query = SearchQuery("beacon")
        val id = board.search(query).hits.single().version.noteId
        fun snippet() = vault.store.bodySnippets(listOf(id), listOf("beacon"), "beacon")[id]

        disk.files["/log.md"] = prefix + "new beacon"
        assertNull(snippet())
        assertTrue(board.show(null, null).confirmed)
        val updated = board.search(query).hits.single()
        assertEquals("new beacon", updated.snippet)
        val saved = disk.files.remove("/log.md")
        assertNull(snippet())
        disk.files["/log.md"] = assertNotNull(saved)
        assertEquals(Status.OK, vault.delete(updated.version).status)
        assertTrue(board.search(query).hits.isEmpty())
    }

    @Test fun cancellationAndVaultRetirementStopFurtherReads() {
        val disk = DeviceFiles()
        val files = RowFiles(disk)
        val cache = SearchCache(files)
        val source = "padding ".repeat(8200) + "\nbeacon"
        val rows = listOf("a", "b").map { id ->
            disk.files["/$id.md"] = source
            cache.record(id, disk.digest(source), source)
            Entry(id, "1", "md", disk.digest(source), "", "$id.md")
        }
        fun snippets() = cache.snippets(rows, rows.map { it.id }, listOf("beacon"), "beacon")

        disk.onRead = { throw CancellationException() }
        assertFailsWith<CancellationException> { snippets() }
        assertEquals(1, disk.fetches)
        var current = true
        disk.onRead = { current = false }
        assertTrue(cache.snippets(rows, rows.map { it.id }, listOf("beacon"), "beacon") { current }.isEmpty())
        assertEquals(2, disk.fetches)
        disk.onRead = { files.retired = true }
        assertTrue(snippets().isEmpty())
        assertTrue(snippets().isEmpty())
        assertEquals(3, disk.fetches)
    }

    @Test fun persistsAndRecoversAcrossRestartAndIgnoresCorruptCache() {
        val disk = DeviceFiles()
        val vault = WorkingVault(disk)
        assertEquals(Status.OK, vault.initialize(null).status)
        val created = vault.create("Plan.md", "---\ntype: note\ntitle: Весенний план\nproject: Forest\n---\nКупить саженцы кедра\n")
        assertEquals(Status.OK, created.status)
        assertTrue(vault.store.indexBodies())

        // Corrupt cache must be ignored gracefully and rebuilt without errors.
        val (part, good) = disk.parts.entries.single()
        fun decode(vault: String, part: Int, data: String) = SearchPart.decode(vault, part, disk::digest, data)
        assertEquals(setOf("купить", "саженцы", "кедра"), decode(disk.identity, part, good)?.values?.single()?.second?.toSet())
        assertNull(decode(disk.identity, part, "corrupted"))
        assertNull(decode("other-vault", part, good))
        assertNull(decode(disk.identity, part + 1, good))
        val old = good.substringAfter('\n').replaceFirst("SBS3", "SBS2")
        assertNull(decode(disk.identity, part, disk.digest(old) + "\n" + old))

        disk.parts[part] = "broken\nSBS3"
        val restarted = WorkingVault(disk)
        val board = BoardController(restarted.store)
        assertTrue(board.show(null, null).confirmed)
        val partial = board.search(SearchQuery("кедра"))
        assertEquals(listOf("Plan.md"), partial.hits.map { it.path })
        assertTrue(partial.hits.single().snippet?.contains("кедра") == true)
    }

    @Test fun indexesIncrementallySupportsCancellationAndEvictsPurgedNotes() {
        val disk = DeviceFiles()
        val vault = WorkingVault(disk)
        assertEquals(Status.OK, vault.initialize(null).status)
        repeat(60) { i ->
            assertEquals(
                Status.OK,
                vault.create("n$i.md", "---\ntype: note\ntitle: Запись $i\n---\nСекретное слово-$i\n").status,
            )
        }
        val restarted = WorkingVault(disk)
        var calls = 0
        val stopped = restarted.store.indexBodies { _, _ ->
            calls++
            calls <= 1
        }
        assertFalse(stopped)
        assertTrue(restarted.store.indexBodies())

        val board = BoardController(restarted.store)
        assertTrue(board.show(null, null).confirmed)
        val found = board.search(SearchQuery("секретное слово-42"))
        assertEquals(listOf("n42.md"), found.hits.map { it.path })
        assertFalse(found.partial)

        // Purge removes note tokens from memory and persisted search.cache immediately.
        val version = found.hits.single().version
        assertEquals(Status.OK, restarted.delete(version).status)
        val trashed = board.trash().items!!.single { it.version.noteId == version.noteId }
        assertEquals(Status.OK, restarted.purge(trashed.version).status)
        assertFalse(disk.searchCache.contains("слово-42"))
        assertTrue(board.search(SearchQuery("слово-42")).hits.isEmpty())
    }

    @Test fun keystrokesDoNotScanAllFilesAndStaleExternalEditSkipsSnippet() {
        val disk = DeviceFiles()
        val vault = WorkingVault(disk)
        assertEquals(Status.OK, vault.initialize(null).status)
        assertEquals(Status.OK, vault.create("a.md", "---\ntype: note\ntitle: Первая\n---\nРедкий токен альфа\n").status)
        assertEquals(Status.OK, vault.create("b.md", "---\ntype: note\ntitle: Вторая\n---\nОбычный текст\n").status)
        val board = BoardController(vault.store)
        assertTrue(board.show(null, null).confirmed)
        assertTrue(board.indexSearch { _, _ -> true })

        // Multiple searches must hit in-memory inverted index & LRU body cache with zero disk fetches.
        val before = disk.fetches
        repeat(5) { _ ->
            val answer = board.search(SearchQuery("альфа"))
            assertEquals(listOf("a.md"), answer.hits.map { it.path })
        }
        assertEquals(before, disk.fetches)

        // Modified file on disk invalidates snippet until rescan.
        disk.files["/a.md"] = "совсем другой текст"
        val restarted = WorkingVault(disk)
        val restartedBoard = BoardController(restarted.store)
        restartedBoard.show(null, null)
        // Update index cache scenario: after rescan, new content is indexed and old token disappears.
        assertTrue(restartedBoard.search(SearchQuery("альфа")).hits.isEmpty())
        assertEquals(listOf("a.md"), restartedBoard.search(SearchQuery("совсем другой")).hits.map { it.path })
    }

    @Test fun encodeAndDecodeRoundTripWithUnicodeAndLongBody() {
        val disk = DeviceFiles()
        val longBody = "слово ".repeat(15_000)
        val vault = WorkingVault(disk)
        assertEquals(Status.OK, vault.initialize(null).status)
        assertEquals(Status.OK, vault.create("long.md", "---\ntype: note\ntitle: Длинная\n---\n$longBody\n").status)
        assertTrue(vault.store.indexBodies())
        val board = BoardController(vault.store)
        assertTrue(board.show(null, null).confirmed)
        val answer = board.search(SearchQuery("слово"))
        assertEquals(listOf("long.md"), answer.hits.map { it.path })
        assertNotNull(answer.hits.single().snippet)
    }

    @Test fun handlesCrossFieldPartialMatchAndCompactionAfterManyUpdates() {
        val disk = DeviceFiles()
        val vault = WorkingVault(disk)
        assertEquals(Status.OK, vault.initialize(null).status)
        assertEquals(Status.OK, vault.create("p.md", "---\ntype: project\nproject: Сад\n---\n# Сад\n").status)
        assertEquals(Status.OK, vault.create("t.md", "---\ntype: note\ntitle: Полив\nproject: Сад\n---\nКупить шланг\n").status)
        val board = BoardController(vault.store)
        assertTrue(board.show(null, null).confirmed)
        assertTrue(board.indexSearch { _, _ -> true })

        val cross = board.search(SearchQuery("сад шланг"))
        assertEquals(listOf("t.md"), cross.hits.map { it.path })

        // Repeated updates trigger compaction safely without losing searchability.
        var doc = vault.read("t.md").document!!
        repeat(70) { i ->
            val res = doc.save("---\ntype: note\ntitle: Полив\nproject: Сад\n---\nКупить шланг версия$i\n")
            assertTrue(res.success)
            doc = res.document
        }
        assertEquals(listOf("t.md"), board.search(SearchQuery("версия69")).hits.map { it.path })
        assertTrue(board.search(SearchQuery("версия0")).hits.isEmpty())
    }

    @Test fun fetchesSnippetsFromDiskUsesLruAndIntersectsSmallestPostingFirst() {
        val disk = DeviceFiles()
        val vault = WorkingVault(disk)
        assertEquals(Status.OK, vault.initialize(null).status)
        repeat(5) { i ->
            assertEquals(Status.OK, vault.create("common-$i.md", "---\ntype: note\n---\nобщий термин текст\n").status)
        }
        assertEquals(Status.OK, vault.create("target.md", "---\ntype: note\ntitle: Цель\n---\nпервая строка\nобщий редкийтокен\n").status)
        assertTrue(vault.store.indexBodies())

        // Restart so bodyLru is cold while search.cache is warm: exercises snippets() disk fetch & getBody() LRU hit.
        val restarted = WorkingVault(disk)
        val board = BoardController(restarted.store)
        assertTrue(board.show(null, null).confirmed)
        val first = board.search(SearchQuery("общий редкийтокен"))
        assertEquals(listOf("target.md"), first.hits.map { it.path })
        assertTrue(first.hits.single().snippet?.contains("редкийтокен") == true)

        val fetchesBeforeLru = disk.fetches
        val second = board.search(SearchQuery("общий редкийтокен"))
        assertEquals(listOf("target.md"), second.hits.map { it.path })
        assertEquals(fetchesBeforeLru, disk.fetches)

        // Modified body after index causes getBody/snippet hash check to skip stale snippet.
        disk.files["/target.md"] = "совсем другое содержимое"
        val afterExternal = board.search(SearchQuery("редкийтокен"))
        assertEquals(listOf("target.md"), afterExternal.hits.map { it.path })

        // Unscanned vault still answers snippets cleanly from ledger fallback.
        val coldDisk = DeviceFiles()
        coldDisk.files.putAll(disk.files)
        coldDisk.cache = disk.cache
        coldDisk.parts.putAll(disk.parts)
        val coldVault = WorkingVault(coldDisk)
        assertTrue(coldVault.store.matchBodies(listOf("общий"), emptyMap()).matchedIds.isNotEmpty())
        assertTrue(coldVault.store.bodySnippets(listOf(first.hits.single().version.noteId), listOf("общий"), "").isEmpty())
        // Also cover reversed smallest-posting intersection (second term has fewer matches than first).
        assertEquals(
            listOf("target.md"),
            coldVault.store.matchBodies(listOf("общий", "редкийтокен"), emptyMap()).matchedIds
                .mapNotNull { id -> board.search(SearchQuery("")).hits.find { it.version.noteId == id }?.path },
        )
    }

    @Test fun matchesMultiLinePunctuatedBodyQueriesAndPurgesIndexedTokens() {
        val disk = DeviceFiles()
        val vault = WorkingVault(disk)
        assertEquals(Status.OK, vault.initialize(null).status)
        assertEquals(
            Status.OK,
            vault.create(
                "report.md",
                "---\ntype: note\ntitle: Отчёт\n---\nКраткая сводка\nДата 2026-04-01 секретныйтокен слово-42 чай и кофе\n",
            ).status,
        )
        val board = BoardController(vault.store)
        assertTrue(board.show(null, null).confirmed)
        assertTrue(board.indexSearch { _, _ -> true })

        assertEquals(listOf("report.md"), board.search(SearchQuery("2026-04-01")).hits.map { it.path })
        assertEquals(listOf("report.md"), board.search(SearchQuery("слово-42")).hits.map { it.path })
        assertEquals(listOf("report.md"), board.search(SearchQuery("чай и кофе")).hits.map { it.path })
        assertTrue(disk.searchCache.contains("секретныйтокен"))

        val version = board.search(SearchQuery("секретныйтокен")).hits.single().version
        assertEquals(Status.OK, vault.delete(version).status)
        val trashed = board.trash().items!!.single { it.version.noteId == version.noteId }
        assertEquals(Status.OK, vault.purge(trashed.version).status)
        assertFalse(disk.searchCache.contains("секретныйтокен"))
        assertTrue(board.search(SearchQuery("секретныйтокен")).hits.isEmpty())
    }

    @Test fun editingOneNoteAfterRestartPreservesPersistedSearchCache() {
        val disk = DeviceFiles()
        val vault = WorkingVault(disk)
        assertEquals(Status.OK, vault.initialize(null).status)
        assertEquals(Status.OK, vault.create("keep.md", "---\ntype: note\ntitle: Первая\n---\nПервая строка\nУникальныйякорь\n").status)
        assertEquals(Status.OK, vault.create("edit.md", "---\ntype: note\ntitle: Вторая\n---\nВторая строка\nСтарыймаркер\n").status)
        val firstBoard = BoardController(vault.store)
        assertTrue(firstBoard.show(null, null).confirmed)
        assertTrue(firstBoard.indexSearch { _, _ -> true })

        // Warm restart: notes.cache is populated, SearchCache.recalled starts false.
        val restarted = WorkingVault(disk)
        val board = BoardController(restarted.store)
        assertTrue(board.show(null, null).confirmed)
        val doc = restarted.read("edit.md").document!!
        assertTrue(doc.save("---\ntype: note\ntitle: Вторая\n---\nВторая строка\nНовыймаркер\n").success)
        assertTrue(board.show(null, null).confirmed)

        // Persisted cache must still contain keep.md's token after another restart.
        assertTrue(disk.searchCache.contains("уникальныйякорь"))
        val reopened = WorkingVault(disk)
        val reopenedBoard = BoardController(reopened.store)
        assertTrue(reopenedBoard.show(null, null).confirmed)
        assertEquals(listOf("keep.md"), reopenedBoard.search(SearchQuery("уникальныйякорь")).hits.map { it.path })
        assertEquals(listOf("edit.md"), reopenedBoard.search(SearchQuery("новыймаркер")).hits.map { it.path })
    }

    /** A cache over [count] notes, each with a word of its own, that has just been written and read again. */
    private fun reopened(disk: DeviceFiles, count: Int): Pair<SearchCache, List<Entry>> {
        val rows = List(count) { i ->
            val text = "общее слово$i."
            disk.files["/$i.md"] = text
            Entry("note-$i", "1", "md", disk.digest(text), "", "$i.md")
        }
        assertTrue(SearchCache(RowFiles(disk)).indexMissing(rows, null))
        disk.written.clear()
        return SearchCache(RowFiles(disk)) to rows
    }

    @Test fun deletionWritesOnlyThePartOfTheNoteAndLeavesNoneOfItsWords() {
        val disk = DeviceFiles()
        val (cache, rows) = reopened(disk, 200)
        val gone = rows[42]
        assertTrue("слово42" in disk.searchCache)

        cache.trim(Index(rows - gone))
        assertEquals(listOf(SearchPart.of(gone.id)), disk.written)
        assertFalse("слово42" in disk.searchCache)
        // The trash is emptied later. Nothing is left to erase then.
        cache.evict(gone.id)
        assertEquals(1, disk.written.size)
        cache.evict(rows[7].id)
        assertEquals(listOf(gone, rows[7]).map { SearchPart.of(it.id) }, disk.written)
        assertFalse("слово7." in disk.searchCache || "6:слово7" in disk.searchCache)

        val left = rows - gone - rows[7]
        val again = SearchCache(RowFiles(disk)).match(left, listOf("общее"), emptyMap())
        assertTrue(again.complete)
        assertEquals(left.mapTo(HashSet()) { it.id }, again.matchedIds)
    }

    @Test fun deletionIsTriedAgainAfterAFailedWrite() {
        val disk = DeviceFiles()
        val (cache, rows) = reopened(disk, 100)
        disk.full = true
        cache.trim(Index(rows.drop(1)))
        assertTrue("6:слово0" in disk.searchCache)
        disk.full = false
        cache.trim(Index(rows.drop(1)))
        assertFalse("6:слово0" in disk.searchCache)
        assertEquals(listOf(SearchPart.of(rows[0].id)), disk.written)
    }

    /** The device can neither write the new part nor remove the old one, and says so without an exception. */
    @Test fun deletionIsTriedAgainUntilTheDeviceConfirmsIt() {
        val disk = DeviceFiles()
        val (cache, rows) = reopened(disk, 100)
        val (first, second) = rows
        disk.stuck = true
        cache.evict(first.id)
        cache.trim(Index(rows - first))
        assertTrue("6:слово0" in disk.searchCache)
        assertEquals(emptyList(), disk.written)
        disk.stuck = false
        // Any later deletion finishes the one before it.
        cache.evict(second.id)
        assertFalse("6:слово0" in disk.searchCache || "6:слово1" in disk.searchCache)
        assertEquals(setOf(SearchPart.of(first.id), SearchPart.of(second.id)), disk.written.toSet())
        disk.written.clear()
        cache.trim(Index(rows - first - second))
        assertEquals(emptyList(), disk.written)
    }

    @Test fun unreadablePartIsWrittenAgainWithoutTheOthers() {
        val disk = DeviceFiles()
        val (cache, rows) = reopened(disk, 200)
        // Left by an older version: one file with the words of all notes, those removed since then included.
        disk.parts[0] = "old\n4:SBS2 давноудалённое"
        val lost = rows.count { SearchPart.of(it.id) == 0 }
        assertEquals(rows.size - lost, cache.match(rows, listOf("общее"), emptyMap()).indexed)
        cache.trim(Index(rows))
        assertEquals(listOf(0), disk.written)
        assertFalse("давноудалённое" in disk.searchCache)
        assertTrue(cache.indexMissing(rows, null))
        assertEquals(listOf(0, 0), disk.written)
        assertTrue(SearchCache(RowFiles(disk)).match(rows, listOf("общее"), emptyMap()).complete)
    }

    /** The files stay on the device, so another version of the app must look for a note in the same one. */
    @Test fun partOfANoteNeverChangesAndNotesAreSpreadEvenly() {
        assertEquals(PINNED, PINNED.mapValues { (id, _) -> SearchPart.of(id) })
        val sizes = (0 until 10_000).groupingBy {
            SearchPart.of("${it.toString().padStart(8, '0')}-0000-4000-8000-000000000000")
        }.eachCount()
        assertEquals(VaultFolder.SEARCH_PARTS, sizes.size)
        assertTrue(sizes.values.max() < 2 * 10_000 / VaultFolder.SEARCH_PARTS, "$sizes")
    }

    @Test fun singleCharacterWordsNarrowBodyMatches() {
        val disk = DeviceFiles()
        val vault = WorkingVault(disk)
        assertEquals(Status.OK, vault.initialize(null).status)
        assertEquals(Status.OK, vault.create("one.md", "---\ntype: note\ntitle: Первая\n---\nСводка\nверсия 1\n").status)
        assertEquals(Status.OK, vault.create("two.md", "---\ntype: note\ntitle: Вторая\n---\nСводка\nверсия 2\n").status)
        assertEquals(Status.OK, vault.create("letter.md", "---\ntype: note\ntitle: Третья\n---\nСводка\nверсия Б\n").status)
        assertTrue(vault.store.indexBodies())
        val board = BoardController(vault.store)
        assertTrue(board.show(null, null).confirmed)

        fun paths(query: String) = board.search(SearchQuery(query)).hits.map { it.path }
        assertEquals(listOf("two.md"), paths("версия 2"))
        assertEquals(listOf("one.md"), paths("версия 1"))
        assertEquals(listOf("letter.md"), paths("версия б"))
        assertTrue(paths("версия 3").isEmpty())
        // The title answers one word, the body has to answer the single character.
        assertEquals(listOf("two.md"), paths("вторая 2"))
        assertTrue(paths("первая 2").isEmpty())
        // The first typed letter alone does not list every body.
        assertTrue(paths("2").isEmpty())
    }

    private companion object {
        val PINNED = mapOf(
            "" to 25,
            "note-0" to 14,
            "11111111-1111-4111-8111-111111111111" to 0,
            "f47ac10b-58cc-4372-a567-0e02b2c3d479" to 5,
        )
    }
}
