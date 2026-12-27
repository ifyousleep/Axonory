package com.ifyou.axonory.inbox

import com.ifyou.axonory.presentation.Feature
import com.ifyou.axonory.vault.Reason
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.views.BoardResult
import com.ifyou.axonory.window.Blame
import com.ifyou.axonory.window.Column
import com.ifyou.axonory.window.FeatureSteps
import com.ifyou.axonory.window.FeatureWindow
import com.ifyou.axonory.window.Pick
import com.ifyou.axonory.window.Place
import com.ifyou.axonory.window.Relocated
import com.ifyou.axonory.window.Route
import com.ifyou.axonory.window.WindowLabel
import com.ifyou.axonory.window.WindowStore
import com.ifyou.axonory.window.engine
import com.ifyou.axonory.workflow.Capture
import com.ifyou.axonory.workflow.Classification
import com.ifyou.axonory.workflow.Delete
import com.ifyou.axonory.workflow.UndoTriage

/** Thoughts: writing them down and filing them from the Inbox. */
public class InboxStore(window: WindowStore) :
    Feature<InboxIntent, InboxState, InboxLabel>(
        window.engine(
            "Inbox",
            { port -> InboxState(port.thoughtDraft?.let { Thought(open = true, text = it) } ?: Thought()) },
            ::InboxSteps,
        ) {
            when (it) {
                is Noted.Thinks -> copy(thought = it.thought)

                is Noted.Reviewed -> copy(
                    reviews = if (it.review == null) reviews - it.id else reviews + (it.id to it.review),
                    receiver = it.receiver ?: receiver,
                )

                is Noted.Settled -> copy(filed = it.filed)

                is Noted.Entered -> InboxState(it.thought)
            }
        },
    ) {
    private val watch = window.watch({}) { label ->
        when (label) {
            // A deleted record needs its fields no more.
            is WindowLabel.Gone -> if (label.removed.done) {
                (label.command as? Delete)?.let { accept(InboxIntent.Edit(it.expected.noteId, null)) }
            }

            // Everything else that was filled in stays.
            is WindowLabel.Founded -> {
                val review = Sorting(window.state, state).review(label.entry)
                accept(InboxIntent.Edit(label.entry, review.copy(project = label.project)))
            }

            else -> Unit
        }
    }
    override fun close() {
        watch.stop()
        super.close()
    }
}

private sealed interface Noted {
    class Thinks(val thought: Thought) : Noted
    class Reviewed(val id: String, val review: Review?, val receiver: String? = null) : Noted
    class Settled(val filed: Filed?) : Noted
    class Entered(val thought: Thought) : Noted
}

private class InboxSteps(private val window: FeatureWindow) : FeatureSteps<InboxIntent, InboxState, Noted, InboxLabel>() {
    /** The text that the user has given up for another vault. */
    private var given: String? = null
    private val thought get() = state.thought
    private fun think(next: Thought) = dispatch(Noted.Thinks(next))

    override fun execute(intent: InboxIntent) = when (intent) {
        is InboxIntent.Compose -> think(thought.copy(open = intent.open))

        is InboxIntent.Type -> {
            if (intent.text != thought.text) {
                think(thought.copy(text = intent.text))
                if (given == null) window.keepThought(intent.text)
            }
            Unit
        }

        InboxIntent.Capture -> capture()

        InboxIntent.Check -> check()

        InboxIntent.Checked -> think(thought.copy(checking = false))

        InboxIntent.Drop -> {
            think(Thought())
            window.keepThought(null)
        }

        is InboxIntent.Edit -> dispatch(Noted.Reviewed(intent.id, intent.review))

        is InboxIntent.File -> file(intent.id)

        InboxIntent.Undo -> undo()

        InboxIntent.GiveUp -> given = thought.text
    }

    /** Another vault has an Inbox of its own. */
    override fun forget() {
        val gaveUp = given != null
        val typedAfterGiveUp = thought.text.takeUnless { given == null || it == given }.orEmpty()
        given = null
        val restored = if (gaveUp && window.sameVault) null else window.thoughtDraft
        val next = when {
            typedAfterGiveUp.isNotBlank() -> {
                window.transferThought(dropPrevious = gaveUp, text = typedAfterGiveUp)
                Thought(open = thought.open, text = typedAfterGiveUp)
            }

            restored != null -> {
                if (gaveUp) window.transferThought(dropPrevious = true, text = restored)
                Thought(open = true, text = restored)
            }

            else -> {
                if (gaveUp) window.transferThought(dropPrevious = true, text = null)
                Thought()
            }
        }
        dispatch(Noted.Entered(next))
    }

    override fun stayed() {
        if (given == null) return
        given = null
        if (thought.text.isNotBlank()) window.keepThought(thought.text)
    }

    private fun capture() {
        if (window.busy || thought.blank || thought.checking) return
        val command = window.thought(thought.text) ?: return
        window.quiet()
        window.capture(command, failed = { refuse(command, null) }) { captured, result ->
            if (!captured) return@capture refuse(command, result)
            // Only the text that was sent goes away.
            if (thought.text == command.text) {
                think(Thought())
            } else {
                think(thought.copy(unsent = null))
                window.keepThought(thought.text)
            }
            window.captured(command.noteId)
            publish(InboxLabel.Captured)
        }
    }

    private fun refuse(command: Capture, result: BoardResult?) {
        val hidden = !thought.open
        val unsent = Unsent(command.text, result, present = result?.board?.note(command.noteId) != null)
        think(thought.copy(open = true, unsent = unsent, attempts = thought.attempts + 1))
        if (thought.text.isNotBlank()) window.keepThought(thought.text)
        publish(InboxLabel.Uncaptured(hidden))
    }

    private fun check() = window.look { result ->
        think(if (result.board != null) thought.copy(checking = true) else thought.copy(unsent = Unsent(thought.text, result, false)))
    }

    /** Files the thought and moves on to the next one. */
    private fun file(id: String) {
        val now = window.now
        val place = now.place ?: return
        val sorting = Sorting(now, state)
        val command = sorting.command(id) ?: return
        val canFile = !window.busy && !window.locked && place.route == Route.Inbox && place.card == id
        if (!canFile) return
        val task = command.kind == Classification.TASK
        val review = sorting.review(id)
        val project = checkNotNull(review.project)
        window.blame(null)
        window.quiet()
        window.run(command, to = window.after(place)) { refused ->
            if (refused == null) {
                dispatch(Noted.Reviewed(id, null, receiver = project))
                val moved = Relocated(id, project, task, bare = false)
                val filed = window.now.board?.note(id)?.version
                dispatch(Noted.Settled(filed?.let { Filed(UndoTriage(it, command.expected.address.path), review, moved) }))
                window.relocated(moved)
                window.focus(if (window.now.place?.pick == null) Column.LIST else Column.DETAIL)
                return@run publish(InboxLabel.Filed(task, project))
            }
            val unread = window.now.failure != null
            val gone = !unread && window.now.place?.card != id
            if (gone) {
                dispatch(Noted.Reviewed(id, null))
                window.focus(Column.LIST)
            } else if (!unread) {
                window.blame(Blame(id, refused.refusal))
                window.focus(Column.DETAIL)
            }
            publish(InboxLabel.Unfiled(gone, unread))
        }
    }

    /** Lists that could not be read tell only about the note that is in their way. A later attempt meets the rest. */
    private fun changed(refused: BoardResult, expected: Version): Boolean {
        val board = refused.board ?: return refused.problem.let {
            it?.path == expected.address.path && (it.reason == Reason.FILE_CHANGED || it.reason == Reason.FILE_MISSING)
        }
        return board.note(expected.noteId)?.version != expected
    }

    /** The entry comes back with its fields, so that the mistake can be corrected at once. */
    private fun undo() {
        val filed = state.filed ?: return
        if (window.busy || window.locked || !state.undoes(window.now.moved)) return
        val expected = filed.command.expected
        val id = expected.noteId
        window.blame(null)
        window.run(
            filed.command,
            to = Place(Route.Inbox, Pick.Card(id)),
            proof = { board -> board.inbox.any { it.expected.noteId == id } },
        ) { refused ->
            window.quiet()
            if (refused == null) {
                dispatch(Noted.Settled(null))
                dispatch(Noted.Reviewed(id, filed.review))
                window.focus(Column.DETAIL)
                val path = window.now.board?.note(id)?.path
                return@run publish(InboxLabel.Returned(path?.takeIf { it != filed.command.path }))
            }
            val again = !changed(refused, expected)
            // The notice comes anew with its action. Without a chance it would only repeat the refusal.
            val moved = filed.moved.run { Relocated(id, project, task, bare) }
            dispatch(Noted.Settled(if (again) Filed(filed.command, filed.review, moved) else null))
            if (again) window.relocated(moved)
            publish(InboxLabel.Unreturned(refused, again))
        }
    }
}
