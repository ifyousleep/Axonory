package com.ifyou.axonory.ui

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.ifyou.axonory.AppStringResolver
import com.ifyou.axonory.editor.EditorWrites
import com.ifyou.axonory.editor.TextChange
import com.ifyou.axonory.files.Refusal
import com.ifyou.axonory.notes.Document
import com.ifyou.axonory.notes.Outcome
import com.ifyou.axonory.texts.text
import com.ifyou.axonory.ui.notes.NoteStatus
import com.ifyou.axonory.window.Unread
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

private class DraftError : Exception()

// A dependency can cancel independently of the writer. Report the failed command to
// the active window and propagate cancellation on the worker after scheduling cleanup.
private inline fun <T> attempt(work: () -> T): Result<T> = try {
    Result.success(work())
} catch (failure: Exception) {
    Result.failure(failure)
}

/** Prepared on the main thread, read on the worker. Once go is false the reading returns null as soon as it can and starts
 * again later. What it returns in the end is run on the main thread. */
internal typealias Idling = () -> (go: () -> Boolean) -> (() -> Unit)?

/** What a system picker has asked for while the writer was busy. The order is that of their start. */
internal enum class Request { IMPORT, FOLDER, EXPORT, BACKUP }

/** The single writer of the window together with the text it must not lose.
 * Every operation runs on one worker, and the draft of the open note is written before it.
 * The state belongs to the main thread, that is to the scope. */
@Stable
internal class Writer(
    private val uiScope: CoroutineScope,
    private val workerDispatcher: CoroutineDispatcher,
    private val workerScope: CoroutineScope,
    val strings: AppStringResolver,
) {
    var document by mutableStateOf<Document?>(null)
        private set

    /** Single source of truth for the open note's text, selection, and IME composition. */
    var draftState by mutableStateOf(TextFieldState())
        private set

    /** Snapshot projection of [draftState] for callers and tests reading [TextFieldValue]. */
    val draft: TextFieldValue
        get() = TextFieldValue(draftState.text.toString(), draftState.selection)

    /** Text already handed to a save or checkpoint, even if the field has not notified us yet. */
    private class Submission(val text: String)
    private var submitted by mutableStateOf(Submission(""))

    var status by mutableStateOf(NoteStatus.empty())
        private set

    private class Said(val text: String, val good: Boolean)
    private var said by mutableStateOf(Said("", good = false))

    /** What the window has to say. A text that is set here asks for attention. */
    var message: String
        get() = said.text
        set(value) {
            said = Said(value, good = false)
        }

    /** The message tells that something has been done, and nothing is wrong. */
    val good get() = said.good

    fun report(text: String) {
        said = Said(text, good = true)
    }

    var busy by mutableStateOf(false)
        private set

    /** Typing stays possible while a save runs. */
    var saving by mutableStateOf(false)
        private set

    /** A newer number makes a draft that still waits for the worker obsolete. */
    @Volatile private var revision = 0

    @Volatile private var keptRevision = 0

    /** The session a running save leads to. Used on the worker only. */
    private val writes = EditorWrites()

    /** Reading that nobody waits for. */
    private var idle: Idling? = null
    private var reading: Job? = null

    /** Somebody waits for the worker. */
    @Volatile private var wanted = false
    private val requests = sortedMapOf<Request, () -> Unit>()

    fun open(doc: Document, value: TextFieldValue) {
        document = doc
        draftState = TextFieldState(initialText = value.text, initialSelection = value.selection)
        submitted = Submission(value.text)
        status = NoteStatus.opened(doc)
    }

    /** The open note was read again with the text that the running step has written. The field goes on with its cursor, its keyboard
     * and everything that was typed meanwhile. False when the text is another one. */
    fun adopt(doc: Document): Boolean {
        val open = document?.takeIf { it.version != null && it.version?.noteId == doc.version?.noteId } ?: return false
        if (open.source != doc.source || doc.initial != submitted.text) return false
        document = doc
        status = NoteStatus.opened(doc)
        return true
    }

    /** A barrier for ownership changes. Survives cancellation of the window. */
    fun <T> archive(io: CoroutineDispatcher, work: suspend () -> T) = workerScope.async(io) { work() }

    val dispatcher get() = workerDispatcher

    fun afterWrites(work: () -> Unit) {
        workerScope.launch(workerDispatcher) { work() }
    }

    fun close() {
        document = null
        draftState = TextFieldState()
        submitted = Submission("")
        status = NoteStatus.empty()
    }

    /** The picker returns after the process may have been recreated, so a busy writer finishes first. */
    fun later(request: Request, action: () -> Unit) {
        requests[request] = action
    }

    /** Keep writes the draft of the open note first and refuses to go on without it. */
    fun <T> perform(error: String, work: () -> T, failed: () -> Unit = {}, keep: Boolean = true, apply: (T) -> Unit) {
        if (busy) return
        val doc = document.takeIf { keep }
        val value = draftState.text.toString()
        if (doc != null) submitted = Submission(value)
        busy = true
        message = ""
        revision++
        wanted = true
        workerScope.launch(workerDispatcher) {
            val result = attempt {
                writes.begin()
                if (doc != null && !writes.checkpoint(doc, value, duringWrite = false)) throw DraftError()
                work()
            }
            uiScope.launch {
                busy = false
                saving = false
                if (doc != null) {
                    status = if (result.exceptionOrNull() is DraftError) {
                        status.rejected(leaving = true)
                    } else {
                        status.checkpointed(doc, value)
                    }
                }
                result.fold(apply) {
                    val problem = (it as? Unread)?.result?.problem
                    message = when {
                        it is DraftError -> ""

                        // the editor explains it together with the choices
                        it is Refusal -> it.message.orEmpty()

                        problem != null -> "$error ${problem.text}"

                        else -> error
                    }
                    failed()
                }
                for (request in Request.entries) if (!busy) requests.remove(request)?.invoke()
                rest()
            }
            (result.exceptionOrNull() as? CancellationException)?.let { throw it }
        }
    }

    /** The work runs whenever the worker is free. A newer work replaces it, null only stops it. */
    fun whenIdle(work: Idling?) {
        idle = work
        wanted = true
        reading?.cancel()
        rest()
    }

    /** Reads belong to the window. Only writes need to survive its destruction. */
    private fun rest() {
        val work = idle ?: return
        if (busy || reading != null || !uiScope.isActive) return
        wanted = false
        val read = work()
        // Enqueue before returning. Otherwise a command issued in the same UI turn
        // could overtake the read and leave its prepared state unfinished.
        uiScope.launch(start = CoroutineStart.UNDISPATCHED) {
            reading = coroutineContext.job
            try {
                val result = withContext(workerDispatcher) { attempt { read { isActive && !wanted } } }
                val end = result.getOrDefault {}
                if (end != null && !busy && idle === work) {
                    idle = null
                    end()
                }
                (result.exceptionOrNull() as? CancellationException)?.let { throw it }
            } finally {
                reading = null
                rest()
            }
        }
    }

    /** Auxiliary reads are cancelled with the UI, including queued results. */
    fun aside(work: () -> () -> Unit) = uiScope.launch(start = CoroutineStart.UNDISPATCHED) {
        val end = withContext(workerDispatcher) { work() }
        end()
    }

    /** Runs the latest durable background write on the worker without blocking typing, surviving window close. */
    fun keepAside(work: () -> (() -> Unit)?) {
        val version = ++keptRevision
        wanted = true
        workerScope.launch(workerDispatcher) {
            if (version != keptRevision) return@launch
            val end = attempt(work).getOrNull()
            if (end != null) uiScope.launch { if (version == keptRevision) end() }
        }
    }

    /** From the worker to the window. */
    fun show(change: () -> Unit) {
        uiScope.launch { change() }
    }

    /** Delivers [change] on the UI scope, or invokes [closed] once if the UI scope is already cancelled. */
    fun showOrClose(change: () -> Unit, closed: () -> Unit) {
        val settled = AtomicBoolean(false)
        val job = uiScope.launch {
            if (settled.compareAndSet(false, true)) change()
        }
        job.invokeOnCompletion { cause ->
            if (cause != null && settled.compareAndSet(false, true)) closed()
        }
    }

    /** Calls [onClosed] if the UI scope is cancelled before the returned handle is disposed. */
    fun onUiClosed(onClosed: () -> Unit): DisposableHandle {
        val job = uiScope.coroutineContext[Job] ?: return DisposableHandle {}
        return job.invokeOnCompletion { cause ->
            if (cause != null) onClosed()
        }
    }

    suspend fun observeEdits(field: TextFieldState) {
        // A -> B -> A can be one snapshot. Saving B still makes the final A a new draft.
        // Each submission has its own identity, even when two saves contain the same text.
        snapshotFlow {
            submitted.takeIf { field === draftState && (!busy || saving) && field.text.toString() != it.text }
        }.collect { pending ->
            if (pending != null && pending === submitted) onTextEdited()
        }
    }

    /** One-way notification after [draftState] is mutated directly by the text field. */
    fun onTextEdited() {
        val doc = document ?: return
        val current = draftState.text.toString()
        if (current == submitted.text) return
        if (busy && !saving) return
        message = ""
        status = status.typed()
        keep(doc)
    }

    fun type(value: TextFieldValue) {
        val doc = document ?: return
        val currentText = draftState.text.toString()
        if (value.text == currentText) {
            val max = draftState.text.length
            val safe = TextRange(value.selection.start.coerceIn(0, max), value.selection.end.coerceIn(0, max))
            if (draftState.selection != safe) {
                draftState.edit { selection = safe }
            }
            return
        }
        if (busy && !saving) return
        draftState.edit {
            replace(0, length, value.text)
            selection = TextRange(value.selection.start.coerceIn(0, length), value.selection.end.coerceIn(0, length))
        }
        message = ""
        status = status.typed()
        keep(doc)
    }

    fun retry() {
        val doc = document ?: return
        if (!busy) keep(doc)
    }

    /** Next is read on the worker after the save. Done gets it after a refusal, too: the core knows by then what is on the disk,
     * and a later check would find nothing new to tell the window. */
    fun <T> save(next: (Outcome) -> T, done: (Outcome, T) -> Unit) {
        val doc = document ?: return
        val value = draftState.text.toString()
        if (busy || doc.conflict || value == doc.body) return
        submitted = Submission(value)
        saving = true
        status = status.saving()
        perform(strings.writeFailed, {
            val outcome = writes.save(doc, value)
            outcome to next(outcome)
        }, keep = false, failed = { keep(doc) }) { (outcome, result) ->
            val current = draftState.text.toString()
            val latest = current == value
            status = status.finished(outcome, latest)
            if (outcome.success) {
                document = outcome.document
                // From now on the field shows the date of the save, and a date in it is what the user wants.
                val saved = if (latest) outcome.document.initial else outcome.document.rebase(current)
                if (current != saved) {
                    val change = TextChange(current, saved)
                    draftState.edit {
                        val (start, end) = selection.let { change.moved(it.start) to change.moved(it.end) }
                        replace(change.start, change.start + change.removed, change.added)
                        selection = TextRange(start, end)
                    }
                    submitted = Submission(saved)
                }
            }
            done(outcome, result)
            // A recovered save may leave nothing to write except the draft that is no longer needed.
            if (!latest || (!outcome.success && value == outcome.document.body)) keep(outcome.document)
        }
    }

    /** Back to the saved text. It is given up even when it could not be written as a draft. */
    fun <T> discard(work: (Outcome) -> T, settled: (Outcome, T) -> Unit) {
        val doc = document ?: return
        perform(strings.couldNotCompleteAction, {
            val result = writes.discard(doc)
            result to work(result)
        }, keep = false, failed = { keep(doc) }) { (outcome, next) ->
            settled(outcome, next)
            // The text stays, and writing it again shows a conflict that was found on the way.
            if (!outcome.success) keep(doc)
        }
    }

    /** One of the choices in a conflict. The text is not written before it, the choice itself decides about the draft. */
    fun <T> settle(work: (Outcome) -> T, copy: Boolean, settled: (Outcome, T) -> Unit) {
        val doc = document ?: return
        val value = draftState.text.toString()
        perform(strings.couldNotCompleteAction, {
            val result = writes.resolve(doc, value, keepMine = copy)
            result to work(result)
        }, keep = false, failed = { keep(doc) }) { (outcome, next) ->
            if (!outcome.removed && !outcome.success) status = status.settled(outcome, value.takeIf { copy })
            settled(outcome, next)
        }
    }

    private fun keep(opened: Document) {
        val value = draftState.text.toString()
        submitted = Submission(value)
        val version = ++revision
        val waiting = saving
        wanted = true
        workerScope.launch(workerDispatcher) {
            if (version != revision) return@launch
            val doc = writes.target(opened, waiting)
            fun report(next: () -> NoteStatus) {
                uiScope.launch { if (revision == version) status = next() }
            }
            report { status.writing() }
            val success = writes.checkpoint(opened, value, waiting)
            report { if (success) status.checkpointed(doc, value) else status.rejected() }
        }
    }
}
