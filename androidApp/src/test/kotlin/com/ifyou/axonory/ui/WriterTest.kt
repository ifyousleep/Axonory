package com.ifyou.axonory.ui

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.ifyou.axonory.TestAppStrings
import com.ifyou.axonory.android.storage.PrivateFiles
import com.ifyou.axonory.contract.Stage1OwnerBench
import com.ifyou.axonory.contract.Stage1OwnerContract
import com.ifyou.axonory.contract.Stage2OwnerContract
import com.ifyou.axonory.contract.WriterBench
import com.ifyou.axonory.contract.WriterContract
import com.ifyou.axonory.crypto.TinkPrimitives
import com.ifyou.axonory.files.Refusal
import com.ifyou.axonory.files.WorkingBrowser
import com.ifyou.axonory.files.checked
import com.ifyou.axonory.files.open
import com.ifyou.axonory.sample.Sample
import com.ifyou.axonory.storage.WorkingFiles
import com.ifyou.axonory.storage.WorkingVault
import com.ifyou.axonory.ui.notes.NoteController
import com.ifyou.axonory.ui.notes.NoteStatus
import com.ifyou.axonory.ui.notes.Phase
import com.ifyou.axonory.vault.Status
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.UUID
import kotlin.coroutines.CoroutineContext

/** The worker, detached IO and the main thread, run by hand. Whatever may happen between them can be put there. */
internal class Threads {
    private val main = ArrayDeque<Runnable>()
    private val worker = ArrayDeque<Runnable>()
    private val detached = ArrayDeque<Runnable>()
    val mainDispatcher: CoroutineDispatcher = object : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) = main.addLast(block)
    }
    val workerDispatcher: CoroutineDispatcher = object : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) = worker.addLast(block)
    }
    val ioDispatcher: CoroutineDispatcher = object : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) = detached.addLast(block)
    }
    val scope = CoroutineScope(mainDispatcher)
    val workerScope = CoroutineScope(SupervisorJob() + workerDispatcher)

    fun work() {
        while (worker.isNotEmpty()) worker.removeFirst().run()
    }
    fun show() {
        while (main.isNotEmpty()) main.removeFirst().run()
    }
    fun io() {
        while (detached.isNotEmpty()) detached.removeFirst().run()
    }
    fun settle() {
        while (worker.isNotEmpty() || main.isNotEmpty() || detached.isNotEmpty()) {
            work()
            show()
            io()
        }
    }
}

class WriterTest {
    @get:Rule val folder = TemporaryFolder()
    private val path = "Лес/План.md"
    private val threads = Threads()
    private val writer = Writer(threads.scope, threads.workerDispatcher, threads.workerScope, TestAppStrings)
    private val drafts = mutableListOf<String?>()
    private var refused: (String) -> Boolean = { false }
    private lateinit var store: WorkingBrowser

    @Before fun init() {
        val disk = PrivateFiles(folder.newFolder(UUID.randomUUID().toString()).canonicalFile)
        store = WorkingBrowser(
            WorkingVault(object : WorkingFiles by disk {
                override fun put(name: String, expected: String?, value: String?): Status {
                    if (name.endsWith(".draft")) drafts += value
                    return if (refused(name)) Status.ACCESS else disk.put(name, expected, value)
                }
            }),
        )
        store.vault.initialize(Sample).checked()
        val doc = store.open(path)
        writer.open(doc, TextFieldValue(doc.initial))
        drafts.clear()
    }

    private fun type(text: String) = writer.type(TextFieldValue(text, TextRange(text.length)))
    private fun stored() = store.open(path).initial

    @Test fun draftIsWrittenBeforeTheNextOperation() {
        type("Мой текст")
        assertEquals(Phase.CHANGED, writer.status.phase)
        var seen = ""
        writer.perform("Ошибка", { seen = stored() }) { writer.close() }
        assertTrue(writer.busy)
        threads.settle()
        assertEquals("Мой текст", seen)
        assertNull(writer.document)
        assertFalse(writer.busy)
        assertEquals(1, drafts.size)
    }

    @Test fun closingWindowDropsQueuedReadsButPersistsTheDraft() {
        var reads = 0
        writer.whenIdle {
            { _ ->
                reads++;
                { fail("stale idle result") }
            }
        }
        writer.aside {
            reads++;
            { fail("stale auxiliary result") }
        }
        threads.show()
        type("keep after close")
        threads.scope.cancel()
        threads.settle()
        assertEquals(0, reads)
        assertEquals("keep after close", stored())
    }

    @Test fun supersededReadingCannotDeliverItsResult() {
        val events = mutableListOf<String>()
        writer.whenIdle {
            { _ ->
                {
                    events += "old"
                }
            }
        }
        threads.show()
        threads.work()
        writer.whenIdle {
            { _ ->
                {
                    events += "new"
                }
            }
        }
        threads.settle()
        assertEquals(listOf("new"), events)
    }

    @Test fun onlyTheLatestTextIsWritten() {
        listOf("П", "По", "Поход").forEach(::type)
        threads.work()
        assertEquals(1, drafts.size)
        threads.show()
        assertEquals(Phase.DRAFT, writer.status.phase)
        assertEquals("Поход", stored())
    }

    @Test fun lateReportSaysNothingAboutNewerText() {
        type("Первый")
        threads.work()
        type("Второй")
        threads.show()
        assertEquals(Phase.CHANGED, writer.status.phase)
        threads.settle()
        assertEquals(Phase.DRAFT, writer.status.phase)
        assertEquals("Второй", stored())
    }

    @Test fun unwrittenDraftStopsTheOperation() {
        refused = { it.endsWith(".draft") }
        type("Мой текст")
        var worked = false
        var failed = false
        writer.perform("Ошибка", { worked = true }, failed = { failed = true }) { fail() }
        threads.settle()
        assertFalse(worked)
        assertTrue(failed)
        assertEquals("Мой текст", writer.draft.text)
        assertTrue(writer.status.unwritten && writer.status.leaving)
        assertEquals("", writer.message)

        // The user may still give the text up.
        writer.perform("Ошибка", { }, keep = false) { writer.close() }
        threads.settle()
        assertNull(writer.document)
    }

    @Test fun failureKeepsTheNoteAndNamesTheReason() {
        type("Мой текст")
        writer.perform("Ошибка.", { throw Refusal("Папка занята") }) { fail() }
        threads.settle()
        assertEquals("Папка занята", writer.message)
        assertEquals("Мой текст", writer.draft.text)
        assertEquals(Phase.DRAFT, writer.status.phase)
        writer.perform("Ошибка.", { error("внутренняя") }) { fail() }
        assertEquals("", writer.message)
        threads.settle()
        assertEquals("Ошибка.", writer.message)
    }

    @Test fun cancelledCommandReleasesWriterAndPreservesDraft() {
        type("keep")
        var released = false
        writer.perform("cancelled", { throw CancellationException() }, failed = { released = true }) { fail() }
        threads.settle()
        assertTrue(released)
        assertFalse(writer.busy)
        assertEquals("cancelled", writer.message)
        assertEquals("keep", stored())
        var resumed = false
        writer.perform("unexpected", { true }) { resumed = it }
        threads.settle()
        assertTrue(resumed)
    }

    @Test fun busyWriterTakesNeitherOperationsNorText() {
        var done = 0
        writer.perform("Ошибка", { }) { done++ }
        writer.perform("Ошибка", { }) { done += 10 }
        val before = writer.draft.text
        type("Поздно")
        assertEquals(before, writer.draft.text)
        writer.save({ }) { _, _ -> done += 100 }
        threads.settle()
        assertEquals(1, done)
    }

    @Test fun textTypedDuringTheSaveBecomesTheDraftOfTheNewSession() {
        type("Сохранить")
        threads.settle()
        val first = writer.document
        writer.save({ it.document }) { _, next -> assertSame(writer.document, next) }
        assertTrue(writer.busy && writer.saving)
        type("Сохранить и дописать")
        threads.settle()
        assertFalse(writer.busy || writer.saving)
        assertNotSame(first, writer.document)
        assertEquals("Сохранить", store.open(path).body)
        assertEquals("Сохранить и дописать", stored())
        assertEquals(Phase.DRAFT, writer.status.phase)
        assertEquals("Сохранить и дописать", writer.draft.text)
    }

    @Test fun textTypedDuringTheSaveSurvivesTheEndOfTheProcess() {
        type("Сохранить")
        writer.save({ }) { _, _ -> }
        type("Сохранить и дописать")
        threads.work()
        // The main thread never learns about the save.
        val doc = store.open(path)
        assertEquals("Сохранить", doc.body)
        assertEquals("Сохранить и дописать", doc.initial)
        assertFalse(doc.conflict)
    }

    @Test fun draftReportDoesNotHideTheSave() {
        type("Мой текст")
        threads.work()
        writer.save({ }) { _, _ -> }
        threads.show()
        assertEquals(Phase.SAVING, writer.status.phase)
        threads.settle()
        assertEquals(NoteStatus.empty(), writer.status)
    }

    @Test fun failedSaveKeepsTheTextAsDraft() {
        type("Мой текст")
        threads.settle()
        refused = { !it.endsWith(".draft") }
        writer.save({ }) { outcome, _ -> assertFalse(outcome.success) }
        threads.settle()
        assertEquals("Мой текст", writer.draft.text)
        assertNotNull(writer.status.failure)
        refused = { false }
        assertEquals("Мой текст", stored())
    }

    @Test fun cursorAloneWritesNothing() {
        writer.type(writer.draft.copy(selection = TextRange(2)))
        threads.settle()
        assertEquals(TextRange(2), writer.draft.selection)
        assertEquals(NoteStatus.empty(), writer.status)
        assertTrue(drafts.isEmpty())
    }

    @Test fun rapidDirectEditsCheckpointFinalTextWithoutLoss() {
        writer.draftState.edit {
            replace(0, length, "")
            append("a")
        }
        writer.draftState.edit { append("b") }
        writer.draftState.edit { append("c") }
        writer.onTextEdited()
        threads.settle()
        assertEquals("abc", writer.draftState.text.toString())
        assertEquals("abc", stored())
        assertEquals(Phase.DRAFT, writer.status.phase)
    }

    @Test fun immediateSaveReadsDirectDraftStateBeforeAsyncNotification() {
        writer.draftState.edit {
            replace(0, length, "Sync save")
        }
        // Save runs synchronously before onTextEdited() or snapshotFlow notifies Writer.
        writer.save({ it.document }) { outcome, _ -> assertTrue(outcome.success) }
        threads.settle()
        assertEquals("Sync save", store.open(path).body)
        assertEquals("Sync save", writer.draftState.text.toString())
    }

    @Test fun revertingAfterImmediateSaveSurvivesProcessDeath() {
        val previous = writer.draft.text
        writer.draftState.edit { replace(0, length, "Saved before notification") }
        writer.save({ }) { outcome, _ -> assertTrue(outcome.success) }
        threads.settle()
        writer.draftState.edit { replace(0, length, previous) }
        writer.onTextEdited()
        threads.work()

        val reopened = store.open(path)
        assertEquals("Saved before notification", reopened.body)
        assertEquals(previous, reopened.initial)
        assertFalse(reopened.conflict)
    }

    @Test fun coalescedEditsStillCheckpointTheRevertedText() {
        val observer = threads.scope.launch { writer.observeEdits(writer.draftState) }
        threads.show()
        try {
            val previous = writer.draft.text
            writer.draftState.edit { replace(0, length, "Intermediate") }
            writer.save({ }) { _, _ -> }
            threads.settle()
            writer.draftState.edit { replace(0, length, previous) }
            Snapshot.sendApplyNotifications()
            threads.settle()
            assertEquals("Intermediate", store.open(path).body)
            assertEquals(previous, stored())
            assertEquals(Phase.DRAFT, writer.status.phase)
        } finally {
            observer.cancel()
            threads.show()
        }
    }

    @Test fun delayedNotificationOfSavedTextDoesNotQueueAnotherDraft() {
        writer.draftState.edit { replace(0, length, "Already saved") }
        writer.save({ }) { _, _ -> }
        threads.settle()
        writer.onTextEdited()
        assertEquals(Phase.SAVED, writer.status.phase)
    }

    @Test fun directEditDuringSavePreservesNewTextAndCheckpointsIt() {
        writer.draftState.edit { replace(0, length, "First") }
        writer.save({ it.document }) { outcome, _ -> assertTrue(outcome.success) }
        assertTrue(writer.busy && writer.saving)
        writer.draftState.edit { append(" + more") }
        threads.settle()
        assertEquals("First", store.open(path).body)
        assertEquals("First + more", writer.draftState.text.toString())
        assertEquals("First + more", stored())
        assertEquals(Phase.DRAFT, writer.status.phase)
    }

    @Test fun saveWithIdenticalTextDoesNotRewriteDraftStateSelection() {
        val stateBefore = writer.draftState
        stateBefore.edit {
            replace(0, length, "Keep cursor")
            selection = TextRange(4)
        }
        writer.onTextEdited()
        writer.save({ it.document }) { outcome, _ -> assertTrue(outcome.success) }
        threads.settle()
        assertSame(stateBefore, writer.draftState)
        assertEquals("Keep cursor", writer.draftState.text.toString())
        assertEquals(TextRange(4), writer.draftState.selection)
        assertEquals("Keep cursor", store.open(path).body)
    }

    /** The same promises as on macOS, whatever comes between the worker and the main thread. */
    @Test fun writerKeepsTheContract() = WriterContract.verify {
        val threads = Threads()
        val session = Session(Writer(threads.scope, threads.workerDispatcher, threads.workerScope, TestAppStrings))
        val notes = NoteController(session)
        object : WriterBench {
            override val window = session.window
            override val desk = session.desk
            override val stuck get() = notes.status.unwritten
            override fun type(text: String) = notes.edit(notes.opened, TextFieldValue(text, TextRange(text.length)))
            override fun save() = notes.save()
            override fun settle(mine: Boolean) = if (mine) notes.saveCopy() else notes.acceptDisk()
            override fun discard() = notes.discard()
            override fun work() = threads.work()
            override fun show() = threads.show()

            // The worker belongs to the process and writes everything that it has been given.
            override fun quit() = threads.work()
        }
    }

    @Test fun stage1KeepsTheSingleWriterContract() = Stage1OwnerContract.verify(::driveBench)

    @Test fun stage2KeepsTheSingleWriterContract() = Stage2OwnerContract.verify(TinkPrimitives(), ::driveBench)

    private fun driveBench(): Stage1OwnerBench {
        val threads = Threads()
        val writer = Writer(threads.scope, threads.workerDispatcher, threads.workerScope, TestAppStrings)
        val session = Session(writer)
        val notes = NoteController(session)
        val stage1Owner = AndroidStage1Owner(writer, session.desk, threads.ioDispatcher)
        return object : Stage1OwnerBench {
            override val window = session.window
            override val desk = session.desk
            override val owner = stage1Owner
            override val stuck get() = notes.status.unwritten
            override fun type(text: String) = notes.edit(notes.opened, TextFieldValue(text, TextRange(text.length)))
            override fun save() = notes.save()
            override fun settle(mine: Boolean) = if (mine) notes.saveCopy() else notes.acceptDisk()
            override fun discard() = notes.discard()
            override fun work() = threads.work()
            override fun show() = threads.show()
            override fun network() = threads.io()
            override fun quit() = threads.work()
        }
    }

    @Test fun stage1CommitsAndReleasesStateWhenWindowClosesDuringDetachedIo() {
        val localThreads = Threads()
        val localWriter = Writer(localThreads.scope, localThreads.workerDispatcher, localThreads.workerScope, TestAppStrings)
        val session = Session(localWriter)
        val owner = AndroidStage1Owner(localWriter, session.desk, localThreads.ioDispatcher)
        val events = mutableListOf<String>()
        owner.detached(
            work = { events += "work" },
            commit = { events += "commit" },
            deliver = { events += "deliver" },
            closed = { events += "closed" },
        )
        localThreads.scope.cancel()
        localThreads.settle()
        assertEquals(listOf("work", "commit", "closed"), events)
    }

    @Test fun stage1AbortsWhenWindowClosesDuringEnter() {
        val localThreads = Threads()
        val localWriter = Writer(localThreads.scope, localThreads.workerDispatcher, localThreads.workerScope, TestAppStrings)
        val session = Session(localWriter)
        val owner = AndroidStage1Owner(localWriter, session.desk, localThreads.ioDispatcher)
        val events = mutableListOf<String>()
        owner.enter(
            work = { events += "work" },
            done = { events += "done" },
            failed = { events += "failed:$it" },
            closed = { events += "closed" },
        )
        localThreads.scope.cancel()
        localThreads.settle()
        assertTrue("closed" in events)
        assertFalse("done" in events)
        assertFalse(events.any { it.startsWith("failed") })
    }

    @Test fun stage1ReportsFailedOnNonDraftEnterError() {
        val localThreads = Threads()
        val localWriter = Writer(localThreads.scope, localThreads.workerDispatcher, localThreads.workerScope, TestAppStrings)
        val session = Session(localWriter)
        val owner = AndroidStage1Owner(localWriter, session.desk, localThreads.ioDispatcher)
        val events = mutableListOf<String>()
        owner.enter(
            work = { error("unexpected") },
            done = { events += "done" },
            failed = { events += "failed:$it" },
            closed = { events += "closed" },
        )
        localThreads.settle()
        assertEquals(listOf("failed:failed"), events)
    }

    @Test fun requestsWaitForTheWriterAndGoOneByOne() {
        val order = mutableListOf<String>()
        fun ask(request: Request, name: String) {
            if (writer.busy) return writer.later(request) { ask(request, name) }
            writer.perform("Ошибка", { order += name }) { }
        }
        writer.perform("Ошибка", { order += "первая" }) { }
        ask(Request.EXPORT, "экспорт")
        ask(Request.FOLDER, "старая папка")
        ask(Request.FOLDER, "папка")
        ask(Request.IMPORT, "импорт")
        threads.settle()
        assertEquals(listOf("первая", "импорт", "папка", "экспорт"), order)
        assertFalse(writer.busy)
    }
}
