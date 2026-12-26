package com.ifyou.axonory.inbox

import com.ifyou.axonory.forms.CardRules
import com.ifyou.axonory.forms.PathFlaw
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.presentation.Attempt
import com.ifyou.axonory.presentation.Feature
import com.ifyou.axonory.presentation.run
import com.ifyou.axonory.presentation.safely
import com.ifyou.axonory.presentation.store
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.views.BoardResult
import com.ifyou.axonory.views.InboxRow
import com.ifyou.axonory.window.Blame
import com.ifyou.axonory.window.Column
import com.ifyou.axonory.window.Relocated
import com.ifyou.axonory.window.Route
import com.ifyou.axonory.window.Seen
import com.ifyou.axonory.window.VaultSteps
import com.ifyou.axonory.window.WindowLabel
import com.ifyou.axonory.window.WindowState
import com.ifyou.axonory.window.WindowSteps
import com.ifyou.axonory.window.WindowStore
import com.ifyou.axonory.window.rows
import com.ifyou.axonory.window.without
import com.ifyou.axonory.workflow.Capture
import com.ifyou.axonory.workflow.Classification
import com.ifyou.axonory.workflow.Delete
import com.ifyou.axonory.workflow.Triage

/** An unconfirmed capture. The text stays in the form. */
class Unsent(
    val text: String,
    /** The lists after the attempt. Null when it could not be made at all. */
    val result: BoardResult?,
    /** The Inbox already holds a note with the key of this thought. */
    val present: Boolean,
)

/** A thought that is being written. It lives in memory only and outlasts its form. */
data class Thought(
    val open: Boolean = false,
    val text: String = "",
    val unsent: Unsent? = null,
    /** The user looks through the Inbox before another attempt. */
    val checking: Boolean = false,
    val attempts: Int = 0,
) {
    val blank get() = text.isBlank()

    /** The same text goes again under the same key, so it cannot become a duplicate. */
    val repeating get() = unsent != null && unsent.text == text
}

/** How a thought should be filed. */
data class Review(
    val kind: Classification = Classification.TASK,
    val project: String? = null,
    val title: String = "",
    val priority: Priority? = null,
    /** The file name typed by the user. Until then it follows the title. */
    val name: String? = null,
)

data class InboxState(
    val thought: Thought = Thought(),
    /** Kept for every row until it leaves the Inbox. */
    val reviews: Map<String, Review> = emptyMap(),
    /** The project of the previous record is the likely one for the next. */
    val receiver: String? = null,
)

sealed interface InboxIntent {
    class Compose(val open: Boolean) : InboxIntent
    class Type(val text: String) : InboxIntent
    data object Capture : InboxIntent

    /** Reads the Inbox behind the form. */
    data object Check : InboxIntent
    data object Checked : InboxIntent

    /** The thought is given up. */
    data object Drop : InboxIntent

    /** Null forgets the fields. */
    class Edit(val id: String, val review: Review?) : InboxIntent
    class File(val id: String) : InboxIntent

    /** The user has chosen another vault and gives up the present text. What is typed until the vault opens stays. */
    data object GiveUp : InboxIntent
}

sealed interface InboxLabel {
    data object Captured : InboxLabel

    /** Hidden: the form was closed meanwhile and comes back. */
    class Uncaptured(val hidden: Boolean) : InboxLabel
    class Filed(val task: Boolean, val project: String) : InboxLabel

    /** Gone: another program or window was faster. */
    class Unfiled(val gone: Boolean, val unread: Boolean) : InboxLabel
}

/** The rows of the Inbox with what the user has chosen for them. */
class Sorting(private val window: WindowState, private val inbox: InboxState) {
    fun review(id: String): Review {
        val known = window.receivers
        val likely = inbox.receiver?.takeIf { it in known } ?: window.scope?.takeIf { it in known } ?: known.singleOrNull()
        val review = inbox.reviews[id] ?: Review(project = likely)
        return if (review.project == null || review.project in known) review else review.copy(project = null)
    }

    /** The name that the file will have. */
    fun name(row: InboxRow): String = review(row.expected.noteId).let {
        it.name ?: CardRules.filedName(it.title, it.project.takeIf { _ -> it.kind == Classification.TASK }, row.expected, window.board)
    }

    fun flaw(row: InboxRow): PathFlaw? = CardRules.nameFlaw(name(row), row.expected, window.vault?.portable == true, window.board)

    /** Null while something is missing. */
    fun command(id: String): Triage? {
        val review = review(id)
        val row = window.board?.inbox?.find { it.expected.noteId == id } ?: return null
        val project = review.project?.let { window.receiving(it) } ?: return null
        val file = CardRules.fileName(name(row))
        if (review.title.isBlank() || file.isEmpty() || flaw(row) != null) return null
        return Triage(
            row.expected,
            project,
            review.kind,
            review.title,
            review.priority.takeIf { review.kind == Classification.TASK },
            Paths.child(row.expected.address.folder, file),
        )
    }
}

/** Thoughts: writing them down and filing them from the Inbox. */
class InboxStore(window: WindowStore) :
    Feature<InboxIntent, InboxState, InboxLabel>(
        store("Inbox", InboxState(), { InboxSteps(window.steps) }) {
            when (it) {
                is Noted.Thinks -> copy(thought = it.thought)

                is Noted.Reviewed -> copy(
                    reviews = if (it.review ==
                        null
                    ) {
                        reviews - it.id
                    } else {
                        reviews + (it.id to it.review)
                    },
                    receiver = it.receiver ?: receiver,
                )

                is Noted.Entered -> InboxState(it.thought)
            }
        },
    ) {
    /** A deleted record needs its fields no more. */
    private val deletions = window.watch({}) { label ->
        if (label is WindowLabel.Gone &&
            label.removed.done
        ) {
            (label.command as? Delete)?.let { accept(InboxIntent.Edit(it.expected.noteId, null)) }
        }
    }
    override fun close() {
        deletions.stop()
        super.close()
    }
}

private sealed interface Noted {
    class Thinks(val thought: Thought) : Noted
    class Reviewed(val id: String, val review: Review?, val receiver: String? = null) : Noted
    class Entered(val thought: Thought) : Noted
}

private class InboxSteps(window: WindowSteps) : VaultSteps<InboxIntent, InboxState, Noted, InboxLabel>(window) {
    private val desk = window.desk

    /** The text that the user has given up for another vault. */
    private var given: String? = null
    private val thought get() = state.thought
    private fun think(next: Thought) = dispatch(Noted.Thinks(next))

    override fun executeIntent(intent: InboxIntent) = when (intent) {
        is InboxIntent.Compose -> think(thought.copy(open = intent.open))
        is InboxIntent.Type -> think(thought.copy(text = intent.text))
        InboxIntent.Capture -> capture()
        InboxIntent.Check -> check()
        InboxIntent.Checked -> think(thought.copy(checking = false))
        InboxIntent.Drop -> think(Thought())
        is InboxIntent.Edit -> dispatch(Noted.Reviewed(intent.id, intent.review))
        is InboxIntent.File -> file(intent.id)
        InboxIntent.GiveUp -> given = thought.text
    }

    /** Another vault has an Inbox of its own. */
    override fun forget() {
        val text = thought.text.takeUnless { given == null || it == given }.orEmpty()
        given = null
        dispatch(Noted.Entered(Thought(thought.open && text.isNotEmpty(), text)))
    }

    /** Leaves the window alone: the open note keeps its text, cursor and undo history. */
    private fun capture() {
        val now = window.now
        val scenarios = window.scenarios ?: return
        val reader = window.reader() ?: return
        val place = now.place ?: return
        if (desk.busy || thought.blank || thought.checking) return
        val command = scenarios.capture(thought.text)
        window.quiet()
        fun refuse(result: BoardResult?) {
            val hidden = !thought.open
            think(
                thought.copy(
                    open = true,
                    unsent = Unsent(command.text, result, result?.board?.note(command.noteId) != null),
                    attempts =
                    thought.attempts + 1,
                ),
            )
            publish(InboxLabel.Uncaptured(hidden))
        }
        desk.beside(
            Attempt.CAPTURE,
            safely({
                val first = scenarios.show(place.project ?: now.scope, command)
                val files = (place.route as? Route.Folder)?.let { runCatching { reader.files(it.path) }.getOrNull() }
                Triple(first.captured, if (first.board == null) reader.glance(place.project)!! else first, files)
            }) { (captured, result, files) ->
                window.commands.beside(result, files)
                if (!captured) return@safely refuse(result)
                // Only the text that was sent goes away.
                think(if (thought.text == command.text) Thought() else thought.copy(unsent = null))
                window.see(Seen.Captured(command.noteId))
                publish(InboxLabel.Captured)
            },
        ) { refuse(null) }
    }

    private fun check() {
        val reader = window.reader() ?: return
        val project = window.now.place?.project
        if (desk.busy) return
        desk.run(Attempt.READ_LISTS, { reader.glance(project)!! }) { result ->
            window.see(Seen.Accepted(result))
            think(if (result.board != null) thought.copy(checking = true) else thought.copy(unsent = Unsent(thought.text, result, false)))
        }
    }

    /** Files the thought and moves on to the next one. */
    private fun file(id: String) {
        val now = window.now
        val place = now.place ?: return
        val sorting = Sorting(now, state)
        val command = sorting.command(id) ?: return
        val canFile = !desk.busy && !desk.locked && place.route == Route.Inbox && place.card == id
        if (!canFile) return
        val task = command.kind == Classification.TASK
        val project = sorting.review(id).project!!
        window.see(Seen.Blamed(null))
        window.quiet()
        window.commands.run(command, now.without(place)) { refused ->
            if (refused == null) {
                dispatch(Noted.Reviewed(id, null, receiver = project))
                window.see(Seen.Told(Relocated(id, project, task, bare = false)))
                window.focus(if (window.now.place?.pick == null) Column.LIST else Column.DETAIL)
                return@run publish(InboxLabel.Filed(task, project))
            }
            val unread = window.now.failure != null
            val gone = !unread && window.now.place?.card != id
            if (gone) {
                dispatch(Noted.Reviewed(id, null))
                window.focus(Column.LIST)
            } else if (!unread) {
                window.see(Seen.Blamed(Blame(id, refused.refusal)))
                window.focus(Column.DETAIL)
            }
            publish(InboxLabel.Unfiled(gone, unread))
        }
    }
}
