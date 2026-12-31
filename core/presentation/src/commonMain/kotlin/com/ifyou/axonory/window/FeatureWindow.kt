package com.ifyou.axonory.window

import com.ifyou.axonory.presentation.Attempt
import com.ifyou.axonory.presentation.Engine
import com.ifyou.axonory.presentation.FeatureModule
import com.ifyou.axonory.presentation.run
import com.ifyou.axonory.presentation.safely
import com.ifyou.axonory.presentation.store
import com.ifyou.axonory.views.Backlog
import com.ifyou.axonory.views.BoardResult
import com.ifyou.axonory.workflow.Capture
import com.ifyou.axonory.workflow.WorkflowCommand
import kotlin.native.HiddenFromObjC

/** What a feature may ask of its window. The window itself knows no feature by name.
 * Commands go through the only writer here, so a feature cannot change a vault behind the lists. */
@FeatureModule
@HiddenFromObjC
class FeatureWindow internal constructor(private val window: WindowSteps) {
    val now: WindowState get() = window.now

    /** A step is running, and another one would be dropped. */
    val busy: Boolean get() = window.desk.busy

    /** The open text differs from its file, or a conflict waits for a choice. */
    val locked: Boolean get() = window.desk.locked

    /** Unsent capture text restored from device-private storage when the active vault opened. */
    val thoughtDraft: String? get() = window.services?.thoughtDraft

    /** True while parting from and re-entering the same vault. */
    val sameVault: Boolean
        get() = window.previousServices?.vault?.key != null &&
            window.previousServices?.vault?.key == window.services?.vault?.key

    private fun enqueueThoughtKeep(nextScenarios: com.ifyou.axonory.views.BoardController?, value: String?) {
        val drops = window.pendingThoughtDrops.toList()
        if (drops.isEmpty() && nextScenarios == null) return
        window.desk.keep(
            safely({
                val cleared = drops.filter { it.keepThoughtDraft(null) }
                nextScenarios?.keepThoughtDraft(value)
                cleared
            }) { cleared ->
                if (cleared.isNotEmpty()) window.pendingThoughtDrops.removeAll { candidate -> cleared.any { it === candidate } }
            },
        )
    }

    /** Stores or clears (when null or blank) the unsent capture text for the active vault on the writer queue. */
    fun keepThought(text: String?) {
        val services = window.services ?: return
        val scenarios = services.scenarios ?: return
        val value = text?.takeIf { it.isNotBlank() }
        services.thoughtDraft = value
        enqueueThoughtKeep(scenarios, value)
    }

    /** Clears the previous vault's draft (when asked) and stores or clears the current vault's draft in a single queued write.
     * Pending drops stay attached to every coalesced keep until a write actually confirms clearing them. */
    fun transferThought(dropPrevious: Boolean, text: String?) {
        val prev = window.previousServices.takeIf { dropPrevious }
        val current = window.services
        val value = text?.takeIf { it.isNotBlank() }
        if (current?.scenarios != null) current.thoughtDraft = value
        if (prev != null && prev !== current) prev.thoughtDraft = null
        val dropPrev = prev?.scenarios?.takeIf { prev !== current }
        if (dropPrev != null && window.pendingThoughtDrops.none { it === dropPrev }) {
            window.pendingThoughtDrops += dropPrev
        }
        enqueueThoughtKeep(current?.scenarios, value)
    }

    /** The place once its row has left the list. The neighbour is next, even when a row takes the whole window. */
    fun after(place: Place): Place = now.without(place, neighbour = true)
    fun quiet() = window.quiet()
    fun focus(column: Column) = window.focus(column)
    fun blame(blame: Blame?) = window.see(Seen.Blamed(blame))
    fun relocated(moved: Relocated) = window.see(Seen.Told(moved))
    fun captured(id: String) = window.see(Seen.Captured(id))

    /** Runs one command. The window moves to the next place only when it is confirmed.
     * Proof finds in the lists what an unconfirmed command has done after all. */
    fun run(change: WorkflowCommand, to: Place, proof: (Backlog) -> Boolean = { false }, done: (refused: BoardResult?) -> Unit) =
        window.commands.run(change, to, proof = proof, done = done)

    /** Reads the lists again, and the window stays where it is. */
    fun look(done: (BoardResult) -> Unit) {
        val services = window.services ?: return
        val reader = window.reader() ?: return
        val project = now.place?.project
        if (busy) return
        window.desk.run(Attempt.READ_LISTS, { checkNotNull(reader.glance(project)) }) { result ->
            if (window.services !== services) return@run
            window.see(Seen.Accepted(result))
            done(result)
        }
    }

    /** The command for a new thought. The same text gets the same key until it is confirmed. Null without a vault that takes one. */
    fun thought(text: String): Capture? = window.scenarios?.takeIf { now.place != null }?.capture(text)

    /** Writes the thought and leaves the window alone: the open note keeps its text, cursor and undo history. */
    fun capture(command: Capture, failed: () -> Unit, done: (captured: Boolean, result: BoardResult) -> Unit) {
        val services = window.services ?: return
        val scenarios = services.scenarios ?: return
        val reader = window.reader() ?: return
        val place = now.place ?: return
        val scope = now.scope
        val known = now.folders - ""
        val work = safely({
            val recorded = scenarios.keepThoughtDraft(command)
            if (!recorded && scenarios.thoughtDraft() != null) error("draft")
            val first = scenarios.show(place.project ?: scope, command)
            if (first.captured) scenarios.keepThoughtDraft(null)
            val result = if (first.board == null) checkNotNull(reader.glance(place.project)) else first
            val listed = runCatching { reader.listed(place, reader.retained(known, result.board)) }.getOrNull()
            Triple(first.captured, result, listed)
        }) { (captured, result, listed) ->
            if (window.services !== services) return@safely
            if (captured) {
                scenarios.acknowledgeCapture(command.noteId)
                services.thoughtDraft = null
            }
            // Nobody waits for a thought, so the window may be elsewhere by now.
            window.commands.beside(result, listed.takeIf { now.place?.folders == place.folders })
            done(captured, result)
        }
        window.desk.beside(Attempt.CAPTURE, work) {
            if (window.services === services) failed()
        }
    }
}

/** Carries out the intents of a feature. What it has learned goes to its reducer as a message. */
@FeatureModule
@HiddenFromObjC
abstract class FeatureSteps<Intent : Any, State : Any, Message : Any, Label : Any> {
    private lateinit var callbacks: Callbacks<State, Message, Label>
    protected val state: State get() = callbacks.now
    protected fun dispatch(message: Message) = callbacks.take(message)
    protected fun publish(label: Label) = callbacks.tell(label)
    abstract fun execute(intent: Intent)

    /** Another vault comes, or none. What was begun in this one ends here. */
    abstract fun forget()

    /** Entering another vault failed or was cancelled; the active vault stays. */
    open fun stayed() = Unit

    internal fun attach(callbacks: Callbacks<State, Message, Label>) {
        this.callbacks = callbacks
    }

    internal interface Callbacks<State : Any, Message : Any, Label : Any> {
        val now: State
        fun take(message: Message)
        fun tell(label: Label)
    }
}

/** The library that runs the stores stays behind this function. */
@FeatureModule
@HiddenFromObjC
fun <Intent : Any, State : Any, Message : Any, Label : Any> WindowStore.engine(
    name: String,
    start: State,
    steps: (FeatureWindow) -> FeatureSteps<Intent, State, Message, Label>,
    reduce: State.(Message) -> State,
): Engine<Intent, State, Label> = engine(name, { start }, steps, reduce)

@FeatureModule
@HiddenFromObjC
fun <Intent : Any, State : Any, Message : Any, Label : Any> WindowStore.engine(
    name: String,
    start: (FeatureWindow) -> State,
    steps: (FeatureWindow) -> FeatureSteps<Intent, State, Message, Label>,
    reduce: State.(Message) -> State,
): Engine<Intent, State, Label> = FeatureWindow(this.steps).let { port ->
    Engine(store(name, start(port), { Hosted(this.steps, steps(port)) }, { reduce(it) }))
}

private class Hosted<Intent : Any, State : Any, Message : Any, Label : Any>(
    window: WindowSteps,
    private val feature: FeatureSteps<Intent, State, Message, Label>,
) : VaultSteps<Intent, State, Message, Label>(window),
    FeatureSteps.Callbacks<State, Message, Label> {
    init {
        feature.attach(this)
    }

    override val now get() = state
    override fun take(message: Message) = dispatch(message)
    override fun tell(label: Label) = publish(label)
    override fun executeIntent(intent: Intent) = feature.execute(intent)
    override fun forget() = feature.forget()
    override fun stayed() = feature.stayed()
}
