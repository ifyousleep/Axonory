package com.ifyou.axonory.window

import com.ifyou.axonory.presentation.Attempt
import com.ifyou.axonory.presentation.Engine
import com.ifyou.axonory.presentation.FeatureModule
import com.ifyou.axonory.presentation.run
import com.ifyou.axonory.presentation.safely
import com.ifyou.axonory.presentation.store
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

    /** The place once its row has left the list. */
    fun without(place: Place): Place = now.without(place)
    fun quiet() = window.quiet()
    fun focus(column: Column) = window.focus(column)
    fun blame(blame: Blame?) = window.see(Seen.Blamed(blame))
    fun relocated(moved: Relocated) = window.see(Seen.Told(moved))
    fun captured(id: String) = window.see(Seen.Captured(id))

    /** Runs one command. The window moves to the next place only when it is confirmed. */
    fun run(change: WorkflowCommand, to: Place, done: (refused: BoardResult?) -> Unit) = window.commands.run(change, to, done = done)

    /** Reads the lists again, and the window stays where it is. */
    fun look(done: (BoardResult) -> Unit) {
        val reader = window.reader() ?: return
        val project = now.place?.project
        if (busy) return
        window.desk.run(Attempt.READ_LISTS, { reader.glance(project)!! }) { result ->
            window.see(Seen.Accepted(result))
            done(result)
        }
    }

    /** The command for a new thought. The same text gets the same key until it is confirmed. Null without a vault that takes one. */
    fun thought(text: String): Capture? = window.scenarios?.takeIf { now.place != null }?.capture(text)

    /** Writes the thought and leaves the window alone: the open note keeps its text, cursor and undo history. */
    fun capture(command: Capture, failed: () -> Unit, done: (captured: Boolean, result: BoardResult) -> Unit) {
        val scenarios = window.scenarios ?: return
        val reader = window.reader() ?: return
        val place = now.place ?: return
        val scope = now.scope
        val work = safely({
            val first = scenarios.show(place.project ?: scope, command)
            val files = (place.route as? Route.Folder)?.let { runCatching { reader.files(it.path) }.getOrNull() }
            Triple(first.captured, if (first.board == null) reader.glance(place.project)!! else first, files)
        }) { (captured, result, files) ->
            window.commands.beside(result, files)
            done(captured, result)
        }
        window.desk.beside(Attempt.CAPTURE, work, failed)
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
): Engine<Intent, State, Label> = Engine(store(name, start, { Hosted(this.steps, steps(FeatureWindow(this.steps))) }, { reduce(it) }))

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
}
