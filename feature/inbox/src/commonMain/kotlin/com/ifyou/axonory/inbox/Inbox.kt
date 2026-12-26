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
public interface InboxContext {
    public val board: Backlog?
    public val scope: String?
    public val portable: Boolean

    /** Projects with a single valid description. Only they take notes and tasks. */
    public val receivers: List<String> get() = board?.destinations.orEmpty().mapNotNull { it.project }
    public fun receiving(project: String): Version? = board?.destinations?.find { it.project == project }?.version
}

/** An unconfirmed capture. The text stays in the form. */
public class Unsent(
    public val text: String,
    /** The lists after the attempt. Null when it could not be made at all. */
    public val result: BoardResult?,
    /** The Inbox already holds a note with the key of this thought. */
    public val present: Boolean,
)

/** A thought that is being written. It lives in memory only and outlasts its form. */
public data class Thought(
    public val open: Boolean = false,
    public val text: String = "",
    public val unsent: Unsent? = null,
    /** The user looks through the Inbox before another attempt. */
    public val checking: Boolean = false,
    public val attempts: Int = 0,
) {
    public val blank: Boolean get() = text.isBlank()

    /** The same text goes again under the same key, so it cannot become a duplicate. */
    public val repeating: Boolean get() = unsent != null && unsent.text == text
}

/** How a thought should be filed. */
public data class Review(
    public val kind: Classification = Classification.TASK,
    public val project: String? = null,
    public val title: String = "",
    public val priority: Priority? = null,
    /** The file name typed by the user. Until then it follows the title. */
    public val name: String? = null,
)

public data class InboxState(
    public val thought: Thought = Thought(),
    /** Kept for every row until it leaves the Inbox. */
    public val reviews: Map<String, Review> = emptyMap(),
    /** The project of the previous record is the likely one for the next. */
    public val receiver: String? = null,
)

public sealed interface InboxIntent {
    public class Compose(public val open: Boolean) : InboxIntent
    public class Type(public val text: String) : InboxIntent
    public data object Capture : InboxIntent

    /** Reads the Inbox behind the form. */
    public data object Check : InboxIntent
    public data object Checked : InboxIntent

    /** The thought is given up. */
    public data object Drop : InboxIntent

    /** Null forgets the fields. */
    public class Edit(public val id: String, public val review: Review?) : InboxIntent
    public class File(public val id: String) : InboxIntent

    /** The user has chosen another vault and gives up the present text. What is typed until the vault opens stays. */
    public data object GiveUp : InboxIntent
}

public sealed interface InboxLabel {
    public data object Captured : InboxLabel

    /** Hidden: the form was closed meanwhile and comes back. */
    public class Uncaptured(public val hidden: Boolean) : InboxLabel
    public class Filed(public val task: Boolean, public val project: String) : InboxLabel

    /** Gone: another program or window was faster. */
    public class Unfiled(public val gone: Boolean, public val unread: Boolean) : InboxLabel
}

/** The rows of the Inbox with what the user has chosen for them. */
public class Sorting(private val window: InboxContext, private val inbox: InboxState) {
    public fun review(id: String): Review {
        val known = window.receivers
        val likely = inbox.receiver?.takeIf { it in known } ?: window.scope?.takeIf { it in known } ?: known.singleOrNull()
        val review = inbox.reviews[id] ?: Review(project = likely)
        return if (review.project == null || review.project in known) review else review.copy(project = null)
    }

    /** The name that the file will have. */
    public fun name(row: InboxRow): String = review(row.expected.noteId).let {
        it.name ?: CardRules.filedName(it.title, it.project.takeIf { _ -> it.kind == Classification.TASK }, row.expected, window.board)
    }

    public fun flaw(row: InboxRow): PathFlaw? = CardRules.nameFlaw(name(row), row.expected, window.portable, window.board)

    /** Null while something is missing. */
    public fun command(id: String): Triage? {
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
