package com.ifyou.axonory.inbox

import com.ifyou.axonory.forms.CardRules
import com.ifyou.axonory.forms.PathFlaw
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.views.Backlog
import com.ifyou.axonory.views.BoardResult
import com.ifyou.axonory.views.InboxRow
import com.ifyou.axonory.workflow.Classification
import com.ifyou.axonory.workflow.Triage

/** The snapshot needed to validate a filing decision. */
interface InboxContext {
    val board: Backlog?
    val scope: String?
    val portable: Boolean

    /** Projects with a single valid description. Only they take notes and tasks. */
    val receivers: List<String> get() = board?.destinations.orEmpty().mapNotNull { it.project }
    fun receiving(project: String): Version? = board?.destinations?.find { it.project == project }?.version
}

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
class Sorting(private val window: InboxContext, private val inbox: InboxState) {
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

    fun flaw(row: InboxRow): PathFlaw? = CardRules.nameFlaw(name(row), row.expected, window.portable, window.board)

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
