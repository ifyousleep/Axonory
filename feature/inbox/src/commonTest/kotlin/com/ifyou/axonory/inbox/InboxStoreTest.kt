package com.ifyou.axonory.inbox

import com.ifyou.axonory.cards.CardStore
import com.ifyou.axonory.contract.Disk
import com.ifyou.axonory.contract.Forest
import com.ifyou.axonory.contract.Shelf
import com.ifyou.axonory.contract.TestWindow
import com.ifyou.axonory.forms.FormIntent
import com.ifyou.axonory.forms.FormKind
import com.ifyou.axonory.forms.FormStore
import com.ifyou.axonory.forms.PathFlaw
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.storage.WorkingFiles
import com.ifyou.axonory.storage.WorkingVault
import com.ifyou.axonory.trash.TrashIntent
import com.ifyou.axonory.trash.TrashStore
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.views.BoardController
import com.ifyou.axonory.views.BoardResult
import com.ifyou.axonory.window.Arrival
import com.ifyou.axonory.window.Browser
import com.ifyou.axonory.window.Door
import com.ifyou.axonory.window.Found
import com.ifyou.axonory.window.Pick
import com.ifyou.axonory.window.Place
import com.ifyou.axonory.window.Route
import com.ifyou.axonory.window.WindowIntent
import com.ifyou.axonory.workflow.Classification
import com.ifyou.axonory.workflow.RunsCommands
import com.ifyou.axonory.workflow.ThoughtDraft
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

class InboxStoreTest {
    private lateinit var window: TestWindow
    private lateinit var inbox: InboxStore
    private val labels = mutableListOf<InboxLabel>()
    private val state get() = inbox.state

    private fun open(columns: Boolean = true, fill: TestWindow.() -> Unit = {}) {
        window = TestWindow(columns).apply {
            project("Дом")
            project("Сад")
            fill()
            enter()
        }
        inbox = InboxStore(window.store)
        inbox.watch({}, { labels += it })
    }
    private fun send(intent: InboxIntent) {
        inbox.accept(intent)
        window.desk.settle()
    }
    private fun write(text: String) {
        send(InboxIntent.Compose(true))
        send(InboxIntent.Type(text))
        send(InboxIntent.Capture)
    }
    private val sorting get() = Sorting(window.state, state)

    @Test fun thoughtGoesToTheInboxBesideTheOpenNote() {
        open { note("а.md", "текст") }
        window.go(Route.Folder(""), Pick.Note("а.md"))
        window.desk.draft = "правка"
        write("полить")
        assertEquals(Thought(), state.thought)
        assertIs<InboxLabel.Captured>(labels.single())
        assertEquals("правка", window.desk.draft)
        assertEquals("а.md", window.desk.document?.id?.path)
        val id = window.board.inbox.single().expected.noteId
        assertEquals(id, window.state.captured)
        window.go(Route.Inbox)
        assertEquals(id, window.board.inbox.single().expected.noteId)
    }

    @Test fun refusedThoughtStaysAndIsSentOnce() {
        open()
        window.disk.full = true
        write("полить")
        assertEquals("полить", state.thought.text)
        assertTrue(state.thought.open && state.thought.repeating)
        assertEquals(1, state.thought.attempts)
        send(InboxIntent.Compose(false))
        send(InboxIntent.Capture)
        assertTrue(assertIs<InboxLabel.Uncaptured>(labels.last()).hidden)
        assertTrue(state.thought.open)
        window.disk.full = false
        send(InboxIntent.Capture)
        assertEquals(1, window.board.inbox.size)
        assertEquals(Thought(), state.thought)
    }

    @Test fun textTypedWhileTheThoughtIsSentStays() {
        open()
        send(InboxIntent.Type("первая"))
        inbox.accept(InboxIntent.Capture)
        inbox.accept(InboxIntent.Type("вторая"))
        window.desk.settle()
        assertEquals("вторая", state.thought.text)
        assertNull(state.thought.unsent)
    }

    @Test fun inboxIsLookedThroughBehindTheForm() {
        open()
        window.disk.full = true
        write("полить")
        send(InboxIntent.Check)
        assertTrue(state.thought.checking)
        window.disk.full = false
        send(InboxIntent.Capture) // not before the user is back
        assertEquals(0, window.board.inbox.size)
        send(InboxIntent.Checked)
        send(InboxIntent.Capture)
        assertEquals(1, window.board.inbox.size)
    }

    @Test fun filedThoughtGivesWayToTheNext() {
        for (columns in listOf(true, false)) {
            open(columns) {
                thought("полить")
                thought("купить")
            }
            val (first, second) = window.board.inbox.map { it.expected.noteId }
            window.go(Route.Inbox, Pick.Card(first))
            assertNull(sorting.command(first))
            send(InboxIntent.Edit(first, Review(project = "Сад", title = "Полить", priority = Priority.HIGH)))
            send(InboxIntent.File(first))
            assertEquals("Сад", window.board.note(first)?.project)
            assertEquals(Priority.HIGH, window.board.note(first)?.priority)
            assertEquals(Place(Route.Inbox, Pick.Card(second)), window.place)
            assertEquals(first, window.state.moved?.id)
            assertEquals("Сад", sorting.review(second).project)
            assertTrue(first !in state.reviews)
            assertTrue((labels.last() as InboxLabel.Filed).task)
        }
    }

    @Test fun oneLineBecomesATaskWithoutTyping() {
        for (columns in listOf(true, false)) {
            open(columns)
            window.go(Route.Inbox)
            repeat(3) { write("- [ ] Полить **ёлку**") }
            val texts = window.board.inbox.map { it.expected.noteId }
            window.go(Route.Inbox, Pick.Card(texts[0]))
            send(InboxIntent.Edit(texts[0], sorting.review(texts[0]).copy(project = "Сад")))
            // Every next entry takes one step: its title and project are there.
            repeat(3) {
                val id = window.place?.card!!
                assertEquals("Полить ёлку" to "Сад", sorting.review(id).let { review -> review.title to review.project })
                assertFalse(sorting.typed(id))
                send(InboxIntent.File(id))
            }
            assertEquals(Place(Route.Inbox), window.place)
            assertEquals(
                setOf("Сад — Полить ёлку.md", "Сад — Полить ёлку 2.md", "Сад — Полить ёлку 3.md"),
                texts.map { window.board.note(it)!!.path }.toSet(),
            )
            for (id in texts) {
                val path = window.board.note(id)!!.path
                assertTrue(window.vault.read(path).document!!.body.endsWith("- [ ] Полить **ёлку**"))
            }
        }
    }

    /** The lists are always read for some project, but one tap must not send an entry to a project that nobody chose. */
    @Test fun onlyAnOpenedProjectIsProposed() {
        for (columns in listOf(false, true)) {
            open(columns) { thought("полить") }
            val id = window.board.inbox.single().expected.noteId
            window.go(Route.Inbox, Pick.Card(id))
            assertNull(sorting.review(id).project)
            window.go(Route.Project("Сад"))
            window.go(Route.Inbox, Pick.Card(id))
            assertEquals("Сад", sorting.review(id).project)
            window.go(Route.Notes("Дом"))
            window.go(Route.Projects)
            window.go(Route.Inbox, Pick.Card(id))
            assertEquals("Дом", sorting.review(id).project)
        }
    }

    @Test fun chosenAndFiledProjectTakePrecedenceOverVisits() {
        for (columns in listOf(false, true)) {
            open(columns) {
                thought("полить")
                thought("купить")
            }
            val (first, second) = window.board.inbox.map { it.expected.noteId }
            window.go(Route.Inbox, Pick.Card(first))
            send(InboxIntent.Edit(first, sorting.review(first).copy(project = "Дом")))
            window.go(Route.Project("Сад"))
            window.go(Route.Inbox, Pick.Card(first))
            assertEquals("Дом", sorting.review(first).project)
            send(InboxIntent.File(first))
            assertEquals("Дом", state.receiver)
            assertEquals("Дом", sorting.review(second).project)

            // Both names exist in the other vault too.
            val other = Shelf(Disk())
            val next = TestWindow(columns, other).apply {
                project("Дом")
                project("Сад")
            }.thought("новое")
            window.enter(shelf = other)
            assertEquals(2, window.state.receivers.size)
            assertNull(sorting.review(next.noteId).project)
        }
    }

    @OptIn(RunsCommands::class)
    @Test
    fun removedProjectIsNoLongerProposed() {
        for (columns in listOf(false, true)) {
            open(columns) {
                project("Луг")
                task("Купить семена", "Сад")
                thought("полить")
            }
            val id = window.board.inbox.single().expected.noteId
            window.go(Route.Project("Сад"))
            window.go(Route.Inbox, Pick.Card(id))
            assertEquals("Сад", sorting.review(id).project)
            val project = requireNotNull(window.state.receiving("Сад"))
            assertEquals(Status.OK, window.vault.store.delete(project).status)
            window.send(WindowIntent.Reload)
            assertEquals(setOf("Дом", "Луг"), window.state.receivers.toSet())
            assertNull(window.state.recent)
            assertNull(sorting.review(id).project)
            assertNull(sorting.command(id))
        }
    }

    @Test fun lastEntryGivesWayToTheOneBefore() {
        open(columns = false) {
            thought("а")
            thought("б")
        }
        val (first, last) = window.board.inbox.map { it.expected.noteId }
        window.go(Route.Inbox, Pick.Card(last))
        send(InboxIntent.Edit(last, sorting.review(last).copy(project = "Сад")))
        send(InboxIntent.File(last))
        assertEquals(first, window.place?.card)
    }

    @Test fun proposedTitleGivesWayToTheTyped() {
        open { thought("полить") }
        val id = window.board.inbox.single().expected.noteId
        window.go(Route.Inbox, Pick.Card(id))
        assertEquals("полить", sorting.review(id).title)
        // A choice alone is nothing that could be lost.
        send(InboxIntent.Edit(id, sorting.review(id).copy(project = "Сад")))
        assertFalse(sorting.typed(id))
        send(InboxIntent.Edit(id, sorting.review(id).copy(title = "Полив")))
        window.go(Route.Project("Дом"))
        window.go(Route.Inbox, Pick.Card(id))
        assertEquals("Полив", sorting.review(id).title)
        assertTrue(sorting.typed(id))
        // An emptied title is a choice, too.
        send(InboxIntent.Edit(id, sorting.review(id).copy(title = "")))
        assertEquals("", sorting.review(id).title)
        assertNull(sorting.command(id))
    }

    @Test fun projectIsFoundedFromTheEntry() {
        for (columns in listOf(true, false)) {
            window = TestWindow(columns).apply {
                thought("полить")
                enter()
            }
            inbox = InboxStore(window.store)
            val forms = FormStore(window.store, CardStore(window.store), { null }, { "" })
            val id = window.board.inbox.single().expected.noteId
            window.go(Route.Inbox, Pick.Card(id))
            assertNull(sorting.command(id))
            send(InboxIntent.Edit(id, sorting.review(id).copy(title = "Полив", priority = Priority.HIGH)))
            fun submit(name: String) {
                forms.accept(FormIntent.Propose(FormKind.Project, "", null, null, entry = id))
                forms.accept(FormIntent.Edit(forms.state.form!!.copy(title = name)))
                forms.accept(FormIntent.Submit(forms.state.form!!))
                window.desk.settle()
            }
            // A refusal or a closed form changes nothing.
            window.disk.full = true
            submit("Сад")
            assertEquals("Сад", forms.state.form?.title)
            window.disk.full = false
            forms.accept(FormIntent.Close)
            assertEquals(Review(title = "Полив", priority = Priority.HIGH, proposed = "полить"), sorting.review(id))
            submit("Сад")
            assertNull(forms.state.form)
            assertEquals(Place(Route.Inbox, Pick.Card(id)), window.place)
            assertEquals(
                Review(project = "Сад", title = "Полив", priority = Priority.HIGH, proposed = "полить"),
                sorting.review(id),
            )
            assertEquals("полить", window.board.inbox.single().text)
            // One more project for the same entry takes the place of the first.
            submit("Дом")
            assertEquals("Дом", sorting.review(id).project)
            send(InboxIntent.File(id))
            assertEquals("Дом", window.board.note(id)?.project)
        }
    }

    @Test fun fieldsStayWhenFilingIsRefused() {
        open { thought("полить") }
        val id = window.board.inbox.single().expected.noteId
        window.go(Route.Inbox, Pick.Card(id))
        val review = Review(Classification.NOTE, "Сад", "Полить")
        send(InboxIntent.Edit(id, review))
        window.disk.full = true
        send(InboxIntent.File(id))
        assertEquals(review, state.reviews[id])
        assertEquals(id, window.state.trouble?.id)
        val unfiled = assertIs<InboxLabel.Unfiled>(labels.last())
        assertFalse(unfiled.gone || unfiled.unread)
    }

    @OptIn(RunsCommands::class) // another window
    @Test
    fun thoughtFiledElsewhereLeavesItsForm() {
        open { thought("полить") }
        val id = window.board.inbox.single().expected.noteId
        window.go(Route.Inbox, Pick.Card(id))
        send(InboxIntent.Edit(id, Review(project = "Сад", title = "Полить")))
        assertTrue(BoardController(window.vault.store).show(null, sorting.command(id)!!.copy(kind = Classification.NOTE)).confirmed)
        send(InboxIntent.File(id))
        assertEquals("note", window.board.note(id)?.type)
        assertTrue(assertIs<InboxLabel.Unfiled>(labels.last()).gone)
        assertTrue(id !in state.reviews)
        assertEquals(Place(Route.Inbox), window.place)
    }

    @Test fun projectAndNameAreCheckedWithTheLists() {
        open {
            thought("полить")
            note("Занято.md", "текст")
        }
        val row = window.board.inbox.single()
        val id = row.expected.noteId
        send(InboxIntent.Edit(id, Review(project = "Нет такого", title = "Полить")))
        assertNull(sorting.review(id).project)
        send(InboxIntent.Edit(id, Review(Classification.NOTE, "Сад", "Полить", name = "занято")))
        assertEquals(PathFlaw.TAKEN, sorting.flaw(row))
        assertNull(sorting.command(id))
        send(InboxIntent.Edit(id, sorting.review(id).copy(name = "свободно")))
        assertEquals("свободно.md", sorting.command(id)?.path)
    }

    @Test fun anotherVaultKeepsOnlyWhatWasTypedLater() {
        open()
        send(InboxIntent.Compose(true))
        send(InboxIntent.Type("мысл"))
        send(InboxIntent.Edit("a", Review()))
        send(InboxIntent.GiveUp)
        send(InboxIntent.Type("мысль"))
        window.enter()
        assertEquals(InboxState(Thought(true, "мысль")), state)
        send(InboxIntent.GiveUp)
        window.enter()
        assertEquals(InboxState(), state)
        // Nobody was asked, so nothing may reach another vault.
        val other = Shelf(Disk()).also { it.vault.initialize(Forest) }
        send(InboxIntent.Compose(true))
        send(InboxIntent.Type("мысль"))
        window.enter(shelf = other)
        assertEquals(InboxState(), state)
    }

    @Test fun closedVaultTakesTheThoughtAlong() {
        open()
        send(InboxIntent.Compose(true))
        send(InboxIntent.Type("мысль"))
        send(InboxIntent.Edit("a", Review(title = "Полив")))
        window.send(WindowIntent.Leave)
        assertEquals(InboxState(), state)
    }

    @Test fun vaultThatDoesNotOpenLeavesTheThought() {
        open()
        send(InboxIntent.Type("мысль"))
        window.send(
            WindowIntent.Enter(object : Door {
                override fun open(): Found = error("gone")
                override fun leaving() = fail("The vault has not changed")
                override fun entered(arrival: Arrival?, lists: BoardResult?) = Unit
                override fun failed() = Unit
            }),
        )
        assertEquals("мысль", state.thought.text)
    }

    /** The window goes on without a function that was closed before it. */
    @Test fun closedInboxIsForgottenByItsWindow() {
        open()
        send(InboxIntent.Type("мысль"))
        inbox.close()
        window.send(WindowIntent.Leave)
        assertEquals("мысль", state.thought.text)
    }

    @Test fun deletedThoughtNeedsItsFieldsNoMore() {
        open { thought("полить") }
        val row = window.board.inbox.single().expected
        send(InboxIntent.Edit(row.noteId, Review(title = "Полив")))
        val trash = TrashStore(window.store)
        trash.accept(TrashIntent.Ask(row))
        window.desk.settle()
        trash.accept(TrashIntent.Delete)
        window.desk.settle()
        assertEquals(emptyMap(), state.reviews)
    }

    @Test fun unsentThoughtSurvivesRestartAndClearsOnCaptureOrDrop() {
        open()
        send(InboxIntent.Compose(true))
        send(InboxIntent.Type("незаписанная мысль 🌱"))
        val reopened = window.restart()
        val restoredInbox = InboxStore(reopened.store)
        assertEquals(Thought(open = true, text = "незаписанная мысль 🌱"), restoredInbox.state.thought)

        // Confirming capture removes the draft and leaves exactly one Inbox entry after restart.
        restoredInbox.accept(InboxIntent.Capture)
        reopened.desk.settle()
        assertEquals(1, reopened.board.inbox.size)
        assertNull(reopened.disk.files["thought.draft"])
        val afterCapture = reopened.restart()
        assertEquals(Thought(), InboxStore(afterCapture.store).state.thought)

        // Explicit drop removes the draft without creating an Inbox entry.
        val droppedInbox = InboxStore(afterCapture.store)
        droppedInbox.accept(InboxIntent.Compose(true))
        droppedInbox.accept(InboxIntent.Type("отменить"))
        afterCapture.desk.settle()
        assertEquals("отменить", afterCapture.vault.store.thoughtDraft()?.text)
        droppedInbox.accept(InboxIntent.Drop)
        afterCapture.desk.settle()
        assertEquals(1, afterCapture.board.inbox.size)
        assertNull(afterCapture.disk.files["thought.draft"])
        val afterDrop = afterCapture.restart()
        assertEquals(Thought(), InboxStore(afterDrop.store).state.thought)

        // Clearing the text to blank also removes the draft.
        val blankedInbox = InboxStore(afterDrop.store)
        blankedInbox.accept(InboxIntent.Compose(true))
        blankedInbox.accept(InboxIntent.Type("черновик"))
        afterDrop.desk.settle()
        blankedInbox.accept(InboxIntent.Type("   "))
        afterDrop.desk.settle()
        assertNull(afterDrop.disk.files["thought.draft"])
        val afterBlank = afterDrop.restart()
        assertEquals(Thought(), InboxStore(afterBlank.store).state.thought)
    }

    @Test fun thoughtDraftIsIsolatedPerVault() {
        open()
        val firstShelf = Shelf(window.disk)
        val secondShelf = Shelf(Disk()).also { it.vault.initialize(Forest) }
        send(InboxIntent.Compose(true))
        send(InboxIntent.Type("мысль из первого"))
        window.enter(shelf = secondShelf)
        assertEquals(Thought(), state.thought)
        send(InboxIntent.Compose(true))
        send(InboxIntent.Type("мысль из второго"))
        window.enter(shelf = firstShelf)
        assertEquals(Thought(open = true, text = "мысль из первого"), state.thought)
        window.enter(shelf = secondShelf)
        assertEquals(Thought(open = true, text = "мысль из второго"), state.thought)
    }

    @Test fun thoughtDraftSurvivesRefusedCaptureAndIsSavedWhenWritable() {
        open()
        send(InboxIntent.Compose(true))
        window.disk.full = true
        send(InboxIntent.Type("не потерять"))
        send(InboxIntent.Capture)
        assertEquals("не потерять", state.thought.text)
        assertNull(window.disk.files["thought.draft"])
        window.disk.full = false
        send(InboxIntent.Capture)
        assertEquals(1, window.board.inbox.size)
        assertNull(window.disk.files["thought.draft"])

        // Existing draft stays when capture itself fails.
        send(InboxIntent.Compose(true))
        send(InboxIntent.Type("сохранена в черновике"))
        assertEquals("сохранена в черновике", window.vault.store.thoughtDraft()?.text)
        window.disk.full = true
        send(InboxIntent.Capture)
        assertEquals("сохранена в черновике", window.vault.store.thoughtDraft()?.text)
        val reopened = window.restart()
        assertEquals(Thought(open = true, text = "сохранена в черновике"), InboxStore(reopened.store).state.thought)
    }

    @Test fun rapidThoughtTypingWritesOnlyLatestText() {
        open()
        send(InboxIntent.Compose(true))
        inbox.accept(InboxIntent.Type("а"))
        inbox.accept(InboxIntent.Type("аб"))
        inbox.accept(InboxIntent.Type("абв"))
        // Before settling, nothing has been overwritten; after settling, only the latest text is stored.
        window.desk.settle()
        assertEquals("абв", window.vault.store.thoughtDraft()?.text)
        val reopened = window.restart()
        assertEquals(Thought(open = true, text = "абв"), InboxStore(reopened.store).state.thought)
    }

    @Test fun textTypedDuringCaptureBecomesNewThoughtDraft() {
        open()
        send(InboxIntent.Compose(true))
        send(InboxIntent.Type("первая"))
        inbox.accept(InboxIntent.Capture)
        inbox.accept(InboxIntent.Type("вторая"))
        window.desk.settle()
        assertEquals(1, window.board.inbox.size)
        assertEquals("первая", window.board.inbox.single().text)
        assertEquals("вторая", window.vault.store.thoughtDraft()?.text)
        val reopened = window.restart()
        assertEquals(Thought(open = true, text = "вторая"), InboxStore(reopened.store).state.thought)
    }

    private fun openWithFiles(files: WorkingFiles, disk: Disk): TestWindow {
        val vault = WorkingVault(files)
        vault.initialize(Forest)
        val browser = object : Browser {
            override val key = files.identity
            override val label = "vault"
            override val notes = vault
            override val portable = true
        }
        return TestWindow(columns = true, shelf = Shelf(disk)).also { w ->
            w.send(
                WindowIntent.Enter(object : Door {
                    override fun open() = Found(
                        Arrival(browser, vault.store, Place(Route.Inbox), emptyList(), emptySet(), whole = false, greeting = null),
                    )
                    override fun leaving() = Unit
                    override fun entered(arrival: Arrival?, lists: BoardResult?) = Unit
                    override fun failed() = Unit
                }),
            )
        }
    }

    @Test fun crashAfterCaptureBeforeDraftCleanupDoesNotReopenOrDuplicate() {
        val disk = Disk()
        var blockDelete = true
        val files = object : WorkingFiles by disk {
            override fun put(name: String, expected: String?, value: String?) =
                if (name == "thought.draft" && value == null && blockDelete) Status.ACCESS else disk.put(name, expected, value)
        }
        window = openWithFiles(files, disk)
        inbox = InboxStore(window.store)
        send(InboxIntent.Compose(true))
        send(InboxIntent.Type("мысль до падения"))
        send(InboxIntent.Capture)
        assertEquals(1, window.board.inbox.size)
        assertTrue(disk.files["thought.draft"] != null)

        blockDelete = false
        val reopened = window.restart()
        val restoredInbox = InboxStore(reopened.store)
        assertEquals(1, reopened.board.inbox.size)
        assertEquals(Thought(), restoredInbox.state.thought)
        assertNull(reopened.disk.files["thought.draft"])
    }

    @Test fun crashBeforeDraftCleanupWhileReadOnlyStillDoesNotReopen() {
        val disk = Disk()
        val blockDelete = true
        val files = object : WorkingFiles by disk {
            override fun put(name: String, expected: String?, value: String?) =
                if (name == "thought.draft" && value == null && blockDelete) Status.ACCESS else disk.put(name, expected, value)
        }
        window = openWithFiles(files, disk)
        inbox = InboxStore(window.store)
        send(InboxIntent.Compose(true))
        send(InboxIntent.Type("мысль на диске"))
        send(InboxIntent.Capture)
        assertEquals(1, window.board.inbox.size)
        assertTrue(disk.files["thought.draft"] != null)

        disk.full = true
        val reopened = window.restart()
        assertEquals(Thought(), InboxStore(reopened.store).state.thought)
    }

    @Test fun failedCaptureReusesOperationIdAcrossRestart() {
        val disk = Disk()
        var blockNotes = true
        val files = object : WorkingFiles by disk {
            override fun put(name: String, expected: String?, value: String?) =
                if (blockNotes && name != "thought.draft") Status.ACCESS else disk.put(name, expected, value)
        }
        val seedVault = WorkingVault(disk).also { it.initialize(Forest) }
        val browser = object : Browser {
            override val key = disk.identity
            override val label = "vault"
            override val notes = seedVault
            override val portable = true
        }
        val guardedVault = WorkingVault(files)
        val guardedBrowser = object : Browser {
            override val key = disk.identity
            override val label = "vault"
            override val notes = guardedVault
            override val portable = true
        }
        window = TestWindow(columns = true, shelf = Shelf(disk)).also { w ->
            w.send(
                WindowIntent.Enter(object : Door {
                    override fun open() = Found(
                        Arrival(
                            guardedBrowser,
                            guardedVault.store,
                            Place(Route.Inbox),
                            emptyList(),
                            emptySet(),
                            whole = false,
                            greeting = null,
                        ),
                    )
                    override fun leaving() = Unit
                    override fun entered(arrival: Arrival?, lists: BoardResult?) = Unit
                    override fun failed() = Unit
                }),
            )
        }
        inbox = InboxStore(window.store)
        send(InboxIntent.Compose(true))
        send(InboxIntent.Type("повтор после перезапуска"))
        send(InboxIntent.Capture)
        val persistedId = guardedVault.store.thoughtDraft()?.noteId
        assertTrue(persistedId != null)
        assertEquals("повтор после перезапуска", state.thought.text)

        blockNotes = false
        val reopened = TestWindow(columns = true, shelf = Shelf(disk)).also { w ->
            w.send(
                WindowIntent.Enter(object : Door {
                    override fun open() = Found(
                        Arrival(browser, seedVault.store, Place(Route.Inbox), emptyList(), emptySet(), whole = false, greeting = null),
                    )
                    override fun leaving() = Unit
                    override fun entered(arrival: Arrival?, lists: BoardResult?) = Unit
                    override fun failed() = Unit
                }),
            )
        }
        val restoredInbox = InboxStore(reopened.store)
        assertEquals(Thought(open = true, text = "повтор после перезапуска"), restoredInbox.state.thought)
        restoredInbox.accept(InboxIntent.Capture)
        reopened.desk.settle()
        assertEquals(1, reopened.board.inbox.size)
        assertEquals(persistedId, reopened.board.inbox.single().expected.noteId)
        assertNull(reopened.disk.files["thought.draft"])
    }

    @OptIn(RunsCommands::class)
    @Test
    fun flushImmediatelyAfterCaptureDoesNotResurrectSentThought() {
        open()
        send(InboxIntent.Compose(true))
        send(InboxIntent.Type("перед выходом"))
        window.desk.pauseShow = true
        inbox.accept(InboxIntent.Capture)
        window.desk.settle()
        assertTrue(window.store.keepThought(state.thought.text))
        assertNull(window.disk.files["thought.draft"])
        assertEquals(1, window.vault.store.let { BoardController(it).show(null, null).board!!.inbox.size })
        window.desk.pauseShow = false
        window.desk.flushShows()
        val reopened = window.restart()
        assertEquals(1, reopened.board.inbox.size)
        assertEquals(Thought(), InboxStore(reopened.store).state.thought)
        assertNull(reopened.disk.files["thought.draft"])
    }

    @Test fun failedVaultSwitchAfterGiveUpRestoresDraftPersistence() {
        open()
        send(InboxIntent.Compose(true))
        send(InboxIntent.Type("первая"))
        send(InboxIntent.GiveUp)
        window.send(
            WindowIntent.Enter(object : Door {
                override fun open(): Found = error("gone")
                override fun leaving() = Unit
                override fun entered(arrival: Arrival?, lists: BoardResult?) = Unit
                override fun failed() = Unit
            }),
        )
        window.desk.settle()
        send(InboxIntent.Type("после отказа"))
        assertEquals("после отказа", window.vault.store.thoughtDraft()?.text)
    }

    @Test fun corruptedNonUuidNoteIdInThoughtDraftDoesNotBrickOpen() {
        val disk = Disk()
        val vault = WorkingVault(disk).also { it.initialize(Forest) }
        disk.files["thought.draft"] = "SBT1 bad-id 5\nмысль"
        assertNull(vault.store.thoughtDraft())
        assertTrue(vault.store.keepThoughtDraft(com.ifyou.axonory.workflow.ThoughtDraft("новая")))
        assertEquals("новая", vault.store.thoughtDraft()?.text)
    }
}
