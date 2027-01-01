package com.ifyou.axonory.search

import com.ifyou.axonory.cards.CardIntent
import com.ifyou.axonory.cards.CardStore
import com.ifyou.axonory.contract.Disk
import com.ifyou.axonory.contract.Forest
import com.ifyou.axonory.contract.Shelf
import com.ifyou.axonory.contract.TestWindow
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.presentation.markdown
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.window.Pick
import com.ifyou.axonory.window.Place
import com.ifyou.axonory.window.Route
import com.ifyou.axonory.window.WindowIntent
import com.ifyou.axonory.window.run
import com.ifyou.axonory.workflow.Classification
import com.ifyou.axonory.workflow.Triage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SearchStoreTest {
    private fun setup(columns: Boolean = false): Pair<TestWindow, SearchStore> {
        val window = TestWindow(columns).apply {
            project("Forest")
            project("Garden")
            task("Plant cedar", "Forest")
            note("Soil.md", "---\ntype: note\ntitle: Soil notes\nproject: Forest\nstatus: filed\n---\nRich loam details\n")
            note("Loose.md", "---\ntype: note\ntitle: Loose thoughts\n---\nFloating note text\n")
            note("Broken.md", "---\ntype: task\nproject: Forest\nstatus: weird\n---\nFix me\n")
            thought("Buy watering can")
            enter()
        }
        val search = SearchStore(window.store)
        return window to search
    }

    @Test fun opensFiltersSortsClearsAndPreservesContextWithinVault() {
        val (window, search) = setup(columns = false)
        window.go(Route.Project("Forest"))
        search.accept(SearchIntent.Open)
        window.desk.settle()
        assertTrue(search.state.open)
        assertEquals("Forest", search.state.contextProject)
        assertTrue(search.state.hits.isNotEmpty())

        search.accept(SearchIntent.Type("cedar"))
        window.desk.settle()
        assertEquals(listOf("Plant cedar"), search.state.hits.map { it.title })

        search.accept(SearchIntent.Kind(SearchKind.PROJECT))
        window.desk.settle()
        assertTrue(search.state.hits.isEmpty())

        search.accept(SearchIntent.Kind(null))
        search.accept(SearchIntent.Project("Forest"))
        search.accept(SearchIntent.OpenOnly(true))
        search.accept(SearchIntent.Sort(SearchSort.TITLE))
        window.desk.settle()
        assertTrue(search.state.hasFilters)
        assertEquals(listOf("Plant cedar"), search.state.hits.map { it.title })

        search.accept(SearchIntent.Clear)
        window.desk.settle()
        assertEquals("", search.state.query)
        assertFalse(search.state.hasFilters)

        search.accept(SearchIntent.Type("soil"))
        window.desk.settle()
        search.accept(SearchIntent.Close)
        assertFalse(search.state.open)
        // Re-opening inside the same vault restores previous query.
        search.accept(SearchIntent.Open)
        window.desk.settle()
        assertEquals("soil", search.state.query)
        assertEquals(listOf("Soil notes"), search.state.hits.map { it.title })
    }

    @Test fun navigatesToEveryKindAndReturnsToOrigin() {
        val (window, search) = setup(columns = false)
        val origin = Place(Route.Project("Garden"))
        window.send(WindowIntent.Go(origin, null))
        window.desk.settle()

        val cases = listOf(
            "Forest" to Route.Project("Forest"),
            "Plant cedar" to Route.Project("Forest"),
            "Soil notes" to Route.Notes("Forest"),
            "Loose thoughts" to Route.Loose,
            "Buy watering can" to Route.Inbox,
        )
        for ((query, expectedRoute) in cases) {
            window.send(WindowIntent.Go(origin, null))
            window.desk.settle()
            search.accept(SearchIntent.Open)
            window.desk.settle()
            search.accept(SearchIntent.Type(query))
            window.desk.settle()
            val hit = search.state.hits.first { it.title.orEmpty().contains(query, ignoreCase = true) }
            search.accept(SearchIntent.Select(hit))
            window.desk.settle()
            assertFalse(search.state.open)
            assertEquals(expectedRoute, window.state.place?.route, "Failed for $query")
            assertEquals(origin, window.state.place?.from, "Back origin missing for $query")
        }

        // Invalid/broken note opens in its folder.
        search.accept(SearchIntent.Open)
        window.desk.settle()
        search.accept(SearchIntent.Type("Broken"))
        window.desk.settle()
        val broken = search.state.hits.first { it.path == "Broken.md" }
        search.accept(SearchIntent.Select(broken))
        window.desk.settle()
        assertEquals(Route.Folder(""), window.state.place?.route)
        assertEquals(Pick.Note("Broken.md"), window.state.place?.pick)
    }

    @Test fun reVerifiesStaleHitAndReportsStaleLabel() {
        val (window, search) = setup(columns = true)
        val labels = mutableListOf<SearchLabel>()
        val watch = search.watch({}, { labels += it })
        search.accept(SearchIntent.Open)
        window.desk.settle()
        search.accept(SearchIntent.Type("cedar"))
        window.desk.settle()
        val hit = search.state.hits.single()

        // Delete the note behind Search's back.
        assertEquals(Status.OK, window.vault.delete(hit.version).status)
        search.accept(SearchIntent.Select(hit))
        window.desk.settle()

        assertTrue(search.state.open)
        assertTrue(search.state.hits.isEmpty())
        assertEquals(listOf<SearchLabel>(SearchLabel.Stale(hit.path)), labels)
        watch.stop()
    }

    @Test fun delayedLongNoteSnippetCannotReplaceANewerAnswerOrCrossVaults() {
        val window = TestWindow(false)
        window.note("Log.md", "---\ntype: note\ntitle: Log\n---\n" + "padding ".repeat(8200) + "\nHidden beacon")
        window.enter()
        val search = SearchStore(window.store)
        assertEquals("Hidden beacon", window.found(search, "beacon").snippet)
        val pending = mutableListOf<() -> Unit>()
        window.desk.beside = pending
        search.accept(SearchIntent.Type("hidden"))
        window.desk.beside = null
        search.accept(SearchIntent.Type("absent"))
        assertTrue(pending.isNotEmpty())
        pending.forEach { it() }
        assertTrue(search.state.fresh)
        assertTrue(search.state.hits.isEmpty())

        pending.clear()
        window.desk.beside = pending
        search.accept(SearchIntent.Type("beacon"))
        window.desk.beside = null
        assertTrue(pending.isNotEmpty())
        window.enter(shelf = Shelf(Disk()).also { it.vault.initialize(Forest) })
        pending.forEach { it() }
        assertEquals(SearchState(), search.state)
    }

    @Test fun resetsOnVaultSwitchAndHandlesRapidTyping() {
        val (window, search) = setup(columns = true)
        search.accept(SearchIntent.Open)
        window.desk.settle()
        // Rapid consecutive intents without settling: only final query wins.
        search.accept(SearchIntent.Type("a"))
        search.accept(SearchIntent.Type("ab"))
        search.accept(SearchIntent.Type("soil"))
        window.desk.settle()
        assertEquals("soil", search.state.query)
        assertEquals(listOf("Soil notes"), search.state.hits.map { it.title })

        val other = Shelf(Disk()).also { it.vault.initialize(Forest) }
        window.enter(shelf = other)
        assertEquals(SearchState(), search.state)
        assertFalse(search.state.open)
    }

    @Test fun inboxEntryTriagedBeforeSelectionFollowsFreshNote() {
        val (window, search) = setup(columns = false)
        search.accept(SearchIntent.Open)
        window.desk.settle()
        search.accept(SearchIntent.Type("watering"))
        window.desk.settle()
        val hit = search.state.hits.single()
        val target = window.board.destinations.first { it.project == "Garden" }.version
        window.run(Triage(hit.version, target, Classification.TASK, "Buy watering can", null))
        window.desk.settle()

        search.accept(SearchIntent.Select(hit))
        window.desk.settle()
        assertFalse(search.state.open)
        assertEquals(Route.Project("Garden"), window.state.place?.route)
        assertNotNull(window.state.place?.card)
        assertNull(window.state.place?.source.takeIf { it == true })
    }

    @Test fun searchesDemoVaultSortsVerifiesMissingFileAndDisposes() {
        val window = TestWindow(columns = false)
        val demoFiles = linkedMapOf("Alpha.md" to "First demo", "Beta.md" to "Second demo")
        val demoNotes = object : com.ifyou.axonory.notes.Notes {
            override val identity = "demo"
            override fun list(folder: String) = com.ifyou.axonory.notes.VaultResult(
                Status.OK,
                items = if (folder.isEmpty()) demoFiles.keys.map { com.ifyou.axonory.vault.Item(it, false) } else emptyList(),
            )
            override fun folders(): List<String> = emptyList()
            override fun createFolder(path: String, parents: Boolean) = error(path)
            override fun read(path: String): com.ifyou.axonory.notes.VaultResult {
                val text = demoFiles[path] ?: return com.ifyou.axonory.notes.VaultResult(Status.FAILED)
                val id = checkNotNull(com.ifyou.axonory.vault.Paths.document(identity, path))
                val doc = object : com.ifyou.axonory.notes.Document {
                    override val id = id
                    override val version: com.ifyou.axonory.vault.Version? = null
                    override val source = false
                    override val body = text
                    override val initial = text
                    override val notice: com.ifyou.axonory.notes.OpenNotice? = null
                    override val conflict = false
                    override val missing = false
                    override val hasDraft = false
                    override fun describe(): com.ifyou.axonory.knowledge.KnowledgeNote? = null
                    override fun finished(value: String) = false
                    override fun checkpoint(value: String) = true
                    override fun save(value: String) =
                        com.ifyou.axonory.notes.Outcome(this, com.ifyou.axonory.notes.SaveReply.UNSUPPORTED, false)
                    override fun discard() = com.ifyou.axonory.notes.Outcome(this, com.ifyou.axonory.notes.SaveReply.UNSUPPORTED, false)
                    override fun acceptDisk() = com.ifyou.axonory.notes.Outcome(this, com.ifyou.axonory.notes.SaveReply.UNSUPPORTED, false)
                    override fun saveCopy(value: String) =
                        com.ifyou.axonory.notes.Outcome(this, com.ifyou.axonory.notes.SaveReply.UNSUPPORTED, false)
                }
                return com.ifyou.axonory.notes.VaultResult(Status.OK, document = doc)
            }
            override fun readSource(path: String) = read(path)
            override fun create(path: String, text: String) = com.ifyou.axonory.notes.VaultResult(Status.FAILED)
            override fun rename(version: com.ifyou.axonory.vault.Version, path: String) = com.ifyou.axonory.notes.VaultResult(Status.FAILED)
        }
        val browser = object : com.ifyou.axonory.window.Browser {
            override val key = "demo"
            override val label = "Demo"
            override val notes = demoNotes
            override val portable = false
        }
        window.send(
            com.ifyou.axonory.window.WindowIntent.Enter(
                object : com.ifyou.axonory.window.Door {
                    override fun open() = com.ifyou.axonory.window.Found(
                        com.ifyou.axonory.window.Arrival(
                            browser,
                            null,
                            Place(Route.Folder("")),
                            emptyList(),
                            emptySet(),
                            false,
                            null,
                        ),
                    )
                    override fun leaving() = Unit
                    override fun entered(arrival: com.ifyou.axonory.window.Arrival?, lists: com.ifyou.axonory.views.BoardResult?) = Unit
                    override fun failed() = Unit
                },
            ),
        )
        val search = SearchStore(window.store)
        val labels = mutableListOf<SearchLabel>()
        val watch = search.watch({}, { labels += it })
        search.accept(SearchIntent.Open)
        window.desk.settle()
        assertFalse(search.state.working)
        assertEquals(listOf("Alpha.md", "Beta.md"), search.state.hits.map { it.path })

        search.accept(SearchIntent.Sort(SearchSort.TITLE))
        window.desk.settle()
        assertEquals(listOf("Alpha.md", "Beta.md"), search.state.hits.map { it.path })
        search.accept(SearchIntent.Sort(SearchSort.PATH))
        window.desk.settle()
        assertEquals(listOf("Alpha.md", "Beta.md"), search.state.hits.map { it.path })

        search.accept(SearchIntent.Type("alp"))
        window.desk.settle()
        val alpha = search.state.hits.single()
        search.accept(SearchIntent.Select(alpha))
        window.desk.settle()
        assertFalse(search.state.open)
        assertEquals(Pick.Note("Alpha.md"), window.state.place?.pick)

        // Delete demo file and verify stale detection.
        search.accept(SearchIntent.Open)
        search.accept(SearchIntent.Type("beta"))
        window.desk.settle()
        val beta = search.state.hits.single()
        demoFiles.remove("Beta.md")
        search.accept(SearchIntent.Select(beta))
        window.desk.settle()
        assertTrue(search.state.open)
        assertTrue(labels.any { it is SearchLabel.Stale && it.path == "Beta.md" })

        watch.stop()
        search.close()
    }

    @Test fun selectingCurrentlyOpenItemDoesNotCreateBackSelfLoop() {
        val (window, search) = setup(columns = false)
        search.accept(SearchIntent.Open)
        window.desk.settle()
        search.accept(SearchIntent.Type("cedar"))
        window.desk.settle()
        val hit = search.state.hits.single()
        val taskPlace = Place(Route.Project("Forest"), Pick.Card(hit.version.noteId), from = Place(Route.Project("Garden")))
        window.send(WindowIntent.Go(taskPlace, null))
        window.desk.settle()

        search.accept(SearchIntent.Open)
        window.desk.settle()
        search.accept(SearchIntent.Select(hit))
        window.desk.settle()

        assertFalse(search.state.open)
        assertEquals(Place(Route.Project("Garden")), window.state.place?.from)
    }

    @Test fun externalDeleteWithoutDraftRemovesStaleHitWhileDraftRemainsOpenable() {
        val (window, search) = setup(columns = true)
        val labels = mutableListOf<SearchLabel>()
        val watch = search.watch({}, { labels += it })
        search.accept(SearchIntent.Open)
        window.desk.settle()
        search.accept(SearchIntent.Type("cedar"))
        window.desk.settle()
        val cedar = search.state.hits.single()

        // Remove the file directly on disk (bypassing vault.delete).
        window.outside(cedar.version) { null }
        search.accept(SearchIntent.Select(cedar))
        window.desk.settle()
        assertTrue(search.state.open)
        assertTrue(search.state.hits.none { it.version.noteId == cedar.version.noteId })
        assertTrue(labels.any { it is SearchLabel.Stale && it.path == cedar.path })

        // Now test a file with a saved draft removed directly on disk: stays openable for recovery.
        search.accept(SearchIntent.Type("soil"))
        window.desk.settle()
        val soil = search.state.hits.single()
        val doc = window.vault.read(soil.path).document!!
        assertTrue(doc.checkpoint("unsaved draft text"))
        window.outside(soil.version) { null }
        search.accept(SearchIntent.Select(soil))
        window.desk.settle()
        assertFalse(search.state.open)
        assertEquals(Route.Notes("Forest"), window.state.place?.route)
        watch.stop()
    }

    /** Sends [intents] while the answer to the last typed query is still on its way, then lets the answers come. */
    private fun TestWindow.beforeAnswer(search: SearchStore, vararg intents: SearchIntent) {
        val answers = mutableListOf<() -> Unit>()
        desk.beside = answers
        intents.forEach(search::accept)
        desk.settle()
        desk.beside = null
        answers.forEach { it() }
        desk.settle()
    }

    private fun TestWindow.found(search: SearchStore, query: String): SearchHit {
        search.accept(SearchIntent.Open)
        search.accept(SearchIntent.Type(query))
        desk.settle()
        return search.state.hits.single()
    }

    @Test fun previousAnswerIsNotOpenedForNewQuery() {
        val (window, search) = setup(columns = true)
        val cedar = window.found(search, "cedar")
        val before = window.state.place

        window.beforeAnswer(search, SearchIntent.Type("soil"), SearchIntent.Select(cedar))

        assertTrue(search.state.open)
        assertTrue(search.state.fresh)
        assertEquals(before, window.state.place)
        assertEquals(listOf("Soil notes"), search.state.hits.map { it.title })
    }

    @Test fun previousHitIsNotOpenedRightAfterNewAnswer() {
        val (window, search) = setup(columns = true)
        val cedar = window.found(search, "cedar")
        val before = window.state.place
        val soil = window.found(search, "soil")

        search.accept(SearchIntent.Select(cedar))
        window.desk.settle()

        assertTrue(search.state.open)
        assertEquals(before, window.state.place)
        assertEquals(listOf(soil), search.state.hits)
    }

    @Test fun hitThatStaysInNewAnswerOpensAfterIt() {
        val (window, search) = setup(columns = true)
        val cedar = window.found(search, "ceda")

        window.beforeAnswer(search, SearchIntent.Type("cedar"), SearchIntent.Select(cedar))

        assertFalse(search.state.open)
        assertEquals(cedar.version.noteId, window.state.place?.card)
    }

    @Test fun submitBeforeAnswerOpensFirstHitOfNewQuery() {
        val (window, search) = setup(columns = true)
        val cedar = window.found(search, "cedar")

        window.beforeAnswer(search, SearchIntent.Type("soil"), SearchIntent.Submit(cedar.version.noteId))

        assertFalse(search.state.open)
        assertEquals(Route.Notes("Forest"), window.state.place?.route)
    }

    @Test fun submitWithFreshAnswerOpensChosenHitOrFirst() {
        val (window, search) = setup(columns = true)
        search.accept(SearchIntent.Open)
        window.desk.settle()
        val chosen = search.state.hits.last { it.title == "Soil notes" }
        search.accept(SearchIntent.Submit(chosen.version.noteId))
        window.desk.settle()
        assertFalse(search.state.open)
        assertEquals(Route.Notes("Forest"), window.state.place?.route)

        window.found(search, "cedar")
        search.accept(SearchIntent.Submit(null))
        window.desk.settle()
        assertFalse(search.state.open)
        assertEquals(Route.Project("Forest"), window.state.place?.route)
    }

    @Test fun typingClosingOrEmptyAnswerTakesSubmitBack() {
        val (window, search) = setup(columns = true)
        window.found(search, "cedar")
        val before = window.state.place

        window.beforeAnswer(search, SearchIntent.Type("soil"), SearchIntent.Submit(null), SearchIntent.Type("loose"))
        assertTrue(search.state.open)
        assertEquals(listOf("Loose thoughts"), search.state.hits.map { it.title })

        window.beforeAnswer(search, SearchIntent.Type("nothing like this"), SearchIntent.Submit(null))
        assertTrue(search.state.open)
        assertTrue(search.state.hits.isEmpty())

        window.beforeAnswer(search, SearchIntent.Type("soil"), SearchIntent.Submit(null), SearchIntent.Close)
        assertFalse(search.state.open)
        assertEquals(before, window.state.place)
    }

    @Test fun singlePaneBackFromResultReopensSearchAndSecondBackReturnsToOrigin() {
        val (window, search) = setup(columns = false)
        val origin = Place(Route.Project("Garden"))
        window.send(WindowIntent.Go(origin, null))
        val cases = listOf("Forest", "Plant cedar", "Soil notes", "Loose thoughts", "Buy watering can", "Broken")
        for (query in cases) {
            search.accept(SearchIntent.Open)
            window.desk.settle()
            search.accept(SearchIntent.Type(query))
            window.desk.settle()
            val hit = search.state.hits.first {
                it.title.orEmpty().contains(query, ignoreCase = true) || it.path.contains(query, ignoreCase = true)
            }
            window.desk.pauseShow = true
            search.accept(SearchIntent.Select(hit))
            window.desk.settle()
            window.desk.flushShows()
            window.desk.settle()
            // While target loads, Search stays open so origin does not flash.
            assertTrue(search.state.open, "Search closed prematurely for $query")
            assertEquals(origin, window.state.place, "Origin changed prematurely for $query")
            window.desk.pauseShow = false
            window.desk.flushShows()
            window.desk.settle()

            assertFalse(search.state.open)
            assertNotNull(search.state.opened, "Expected search.opened for $query")
            window.back()
            assertTrue(search.state.open, "Back should reopen Search for $query")
            assertNull(search.state.opened)
            assertEquals(origin, window.state.place, "Back should return to origin for $query")
            assertEquals(query, search.state.query)
            search.accept(SearchIntent.Close)
            assertFalse(search.state.open)
            assertEquals(origin, window.state.place)
        }
    }

    @Test fun singlePaneRevealOrDeleteClearsSearchBehind() {
        val (window, search) = setup(columns = false)
        val cedar = window.found(search, "cedar")
        search.accept(SearchIntent.Select(cedar))
        window.desk.settle()
        assertNotNull(search.state.opened)

        window.send(WindowIntent.Reveal(cedar.path))
        assertNull(search.state.opened)
        assertFalse(search.state.open)

        val soil = window.found(search, "soil")
        search.accept(SearchIntent.Select(soil))
        window.desk.settle()
        assertNotNull(search.state.opened)

        val trash = com.ifyou.axonory.trash.TrashStore(window.store)
        trash.accept(com.ifyou.axonory.trash.TrashIntent.Ask(soil.version))
        window.desk.settle()
        trash.accept(com.ifyou.axonory.trash.TrashIntent.Delete)
        window.desk.settle()
        assertNull(search.state.opened)
        assertFalse(search.state.open)
        trash.close()
    }

    @Test fun backKeepsRankingUntilANewSearchAndRefreshesDeletedRows() {
        val (window, search) = setup()
        window.go(Route.Project("Garden"))
        search.accept(SearchIntent.Open)
        window.desk.settle()
        val before = search.state.hits
        val cedar = before.single { it.title == "Plant cedar" }
        assertTrue(before.indexOf(cedar) > 0)
        search.accept(SearchIntent.Select(cedar))
        window.desk.settle()
        window.back()
        assertTrue(search.state.open)
        assertEquals(before, search.state.hits)

        val soil = before.single { it.title == "Soil notes" }
        search.accept(SearchIntent.Select(soil))
        window.desk.settle()
        val loose = before.single { it.title == "Loose thoughts" }
        window.vault.delete(loose.version)
        window.back()
        assertEquals(before - loose, search.state.hits)
        assertEquals(before.size - 1, search.state.total)

        search.accept(SearchIntent.Close)
        search.accept(SearchIntent.Open)
        window.desk.settle()
        assertEquals(listOf(soil, cedar).map { it.path }, search.state.hits.take(2).map { it.path })
    }

    @Test fun singlePaneBackRefreshesSearchResultsAfterEdit() {
        val updated = afterCompletingTask(openOnly = false).hits.single()
        assertEquals(TaskStatus.DONE, updated.status)
    }

    @Test fun backDropsEditedResultThatNoLongerMatchesFilters() {
        val returned = afterCompletingTask(openOnly = true)
        assertTrue(returned.hits.isEmpty())
        assertEquals(0, returned.total)
    }

    private fun afterCompletingTask(openOnly: Boolean): SearchState {
        val (window, search) = setup(columns = false)
        search.accept(SearchIntent.Open)
        window.desk.settle()
        search.accept(SearchIntent.Type("cedar"))
        search.accept(SearchIntent.OpenOnly(openOnly))
        search.accept(SearchIntent.Project("Forest"))
        search.accept(SearchIntent.Sort(SearchSort.PATH))
        window.desk.settle()
        val request = search.state.answered
        val cedar = search.state.hits.single()
        search.accept(SearchIntent.Select(cedar))
        window.desk.settle()

        val cards = CardStore(window.store)
        val cedarNote = checkNotNull(window.board.note(cedar.version.noteId))
        cards.accept(CardIntent.Status(cedarNote, TaskStatus.DONE))
        window.desk.settle()
        cards.close()

        window.back()
        assertTrue(search.state.open)
        assertTrue(search.state.fresh)
        assertEquals(request, search.state.answered)
        return search.state
    }

    @Test fun independentSearchFromCardReturnsThroughSearch() {
        val (window, search) = setup(columns = false)
        val id = window.found(search, "cedar").version.noteId
        search.accept(SearchIntent.Close)
        window.go(Route.Project("Forest"), Pick.Card(id))
        val origin = window.state.place
        assertNotNull(origin?.card)
        val result = window.found(search, "soil")
        search.accept(SearchIntent.Select(result))
        window.desk.settle()
        assertNotNull(search.state.opened)
        window.back()
        assertTrue(
            search.state.open,
            "Back from search result must reopen search before the origin card: actual=${window.state.place}, origin=$origin, opened=${search.state.opened}",
        )
        assertEquals(origin, window.state.place)
    }

    @Test fun linkedCardAboveSearchResultReturnsToResultBeforeSearchAndOrigin() {
        val (window, search) = setup(columns = false)
        val cedar = window.found(search, "cedar").version.noteId
        search.accept(SearchIntent.Close)
        val linked = window.note(
            "Linked task.md",
            "---\ntype: task\nproject: Forest\nstatus: open\n---\n# Linked task\n[[Plant cedar]]",
        )
        window.go(Route.Project("Forest"), Pick.Card(cedar))
        val origin = window.state.place
        search.accept(SearchIntent.Select(window.found(search, "Linked task")))
        window.desk.settle()
        assertEquals(linked.noteId, window.state.place?.card)
        val link = markdown(requireNotNull(window.state.details).text).flatMap { it.runs }.firstNotNullOf { it.link }
        window.send(WindowIntent.Follow(link))
        assertEquals(cedar, window.state.place?.card)
        window.back()
        assertEquals(linked.noteId, window.state.place?.card)
        assertFalse(search.state.open)
        window.back()
        assertTrue(search.state.open)
        assertEquals(origin, window.state.place)
    }
}
