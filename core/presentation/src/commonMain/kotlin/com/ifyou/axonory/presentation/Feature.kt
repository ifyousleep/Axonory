package com.ifyou.axonory.presentation

import com.arkivanov.mvikotlin.core.rx.Disposable
import com.arkivanov.mvikotlin.core.rx.observer
import com.arkivanov.mvikotlin.core.store.Executor
import com.arkivanov.mvikotlin.core.store.Reducer
import com.arkivanov.mvikotlin.core.store.Store
import com.arkivanov.mvikotlin.main.store.DefaultStoreFactory
import kotlin.native.HiddenFromObjC

/** What a watcher gets back. Once it has stopped, neither states nor labels come and nothing holds the watcher. */
class Watch internal constructor(private vararg val parts: Disposable) {
    fun stop() = parts.forEach { it.dispose() }
}

/** One function of the window. A screen reads the state and sends intents, only the reducer changes the state.
 * A label happens once and is not kept. Everything here belongs to the main thread. */
abstract class Feature<Intent : Any, State : Any, Label : Any> internal constructor(private val store: Store<Intent, State, Label>) {
    /** For the store of a feature module. See engine(). */
    @FeatureModule
    protected constructor(engine: Engine<Intent, State, Label>) : this(engine.store)

    val state: State get() = store.state
    fun accept(intent: Intent) = store.accept(intent)

    /** The present state comes at once, before this returns. */
    fun watch(state: (State) -> Unit, label: (Label) -> Unit) =
        Watch(store.states(observer(onNext = state)), store.labels(observer(onNext = label)))

    /** Its window is gone. Every watcher is let go, and a step that is still on its way changes nothing here. */
    open fun close() = store.dispose()
}

/** A store that is ready to run, without the types of its library. */
@FeatureModule
@HiddenFromObjC
class Engine<Intent : Any, State : Any, Label : Any> internal constructor(internal val store: Store<Intent, State, Label>)

/** Carries out intents. What it has learned goes to the reducer as a message. */
internal abstract class Steps<Intent : Any, State : Any, Message : Any, Label : Any> : Executor<Intent, Nothing, State, Message, Label> {
    private lateinit var callbacks: Executor.Callbacks<State, Message, Nothing, Label>
    protected val state get() = callbacks.state
    protected fun dispatch(message: Message) = callbacks.onMessage(message)
    protected fun publish(label: Label) = callbacks.onLabel(label)

    final override fun init(callbacks: Executor.Callbacks<State, Message, Nothing, Label>) {
        this.callbacks = callbacks
    }
    final override fun executeAction(action: Nothing) = Unit
    override fun dispose() = Unit
}

internal fun <Intent : Any, State : Any, Message : Any, Label : Any> store(
    name: String,
    start: State,
    steps: () -> Steps<Intent, State, Message, Label>,
    reducer: Reducer<State, Message>,
): Store<Intent, State, Label> = DefaultStoreFactory().create<Intent, Nothing, Message, State, Label>(
    name = name,
    initialState = start,
    executorFactory = steps,
    reducer = reducer,
)
