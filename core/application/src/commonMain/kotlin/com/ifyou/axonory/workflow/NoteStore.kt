package com.ifyou.axonory.workflow

import com.ifyou.axonory.knowledge.FileRef
import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.knowledge.validLabel
import com.ifyou.axonory.knowledge.validProject
import com.ifyou.axonory.search.BodyMatches
import com.ifyou.axonory.vault.Problem
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.vault.Version
import kotlin.native.HiddenFromObjC

/** What a new note says. The store decides how it looks in a file. */
@HiddenFromObjC
sealed interface NewNote {
    data class Project(val name: String) : NewNote {
        init {
            require(validProject(name))
        }
    }
    data class Task(val title: String, val project: String, val priority: Priority?) : NewNote {
        init {
            require(validLabel(title) && validProject(project))
        }
    }

    /** A note of a project, not a thought that waits for a decision. */
    data class Filed(val title: String, val project: String) : NewNote {
        init {
            require(validLabel(title) && validProject(project))
        }
    }

    /** The text goes to the Inbox as it is. */
    data class Thought(val text: String) : NewNote {
        init {
            require(text.isNotBlank())
        }
    }
}

/** Properties that commands may change. */
@HiddenFromObjC
enum class NoteField(val key: String) {
    TYPE("type"),
    STATUS("status"),
    PROJECT("project"),
    TITLE("title"),
    PRIORITY("priority"),
}

/** The note as it is after a confirmed step. A removal leaves none. */
@HiddenFromObjC
class Written(val status: Status, val note: KnowledgeNote? = null, val problem: Problem? = null)

/** The problem stopped the reading, skipped notes did not. */
@HiddenFromObjC
class Scan(val status: Status, val problem: Problem? = null, val skipped: List<Problem> = emptyList())

/** Unsent capture text kept on this device together with its capture operation id, if submitted. */
@HiddenFromObjC
data class ThoughtDraft(val text: String, val noteId: String? = null)

/** Confirmed notes for the scenarios. Confined to one serial worker.
 * Every step names the expected version and is refused when the note has moved on or has an unsaved draft.
 * A step publishes one whole note or nothing. After a failure the outcome may be unknown until the next scan.
 * Swift only hands a store over to the scenarios, so it does not see the steps. */
interface NoteStore {
    val identity: String

    /** Every note, with the edits that other programs have made. Watch hears how many notes are looked through and how many
     * there are. When it answers false, the scan stops with Reason.STOPPED and the next one goes on from there. */
    @HiddenFromObjC fun scan(watch: ((done: Int, total: Int) -> Boolean)? = null, visit: (KnowledgeNote) -> Unit): Scan

    /** Every note as it was confirmed last, without a look for edits from outside. False when some of them are not known
     * without a scan. Whatever was visited by then does not count. */
    @HiddenFromObjC fun recall(visit: (KnowledgeNote) -> Unit): Boolean

    /** Only what this store itself has changed since the last scan, recall or update, and the ids of the notes that left it.
     * Costs as much as the change, not as the vault. Any other status than OK means that a scan is needed. */
    @HiddenFromObjC fun update(visit: (KnowledgeNote) -> Unit, gone: (String) -> Unit): Scan

    /** The note is still this revision, also in its file. */
    @HiddenFromObjC fun holds(version: Version): Boolean

    /** A taken id or path is a conflict, also after an attempt that was never confirmed.
     * A store with folders refuses a path in a missing one. */
    @RunsCommands @HiddenFromObjC
    fun create(noteId: String, path: String, content: NewNote): Written

    /** Everything else in the note stays as it was. A note without properties can get a project, which adds a header.
     * Null takes the property away. Only a priority can go. */
    @RunsCommands @HiddenFromObjC
    fun change(note: KnowledgeNote, fields: Map<NoteField, String?>): Written

    /** Whether the text of the note takes such a change. Nothing is written. */
    @HiddenFromObjC fun accepts(note: KnowledgeNote, fields: Map<NoteField, String?>): Boolean

    /** The same note under another path. Its text and id stay. A taken path is a conflict. */
    @RunsCommands @HiddenFromObjC
    fun move(version: Version, path: String): Written

    /** Whether the note could move there now. Nothing is written, and the note does not come with the answer. */
    @HiddenFromObjC fun vacant(version: Version, path: String): Written

    /** Other targets for some links of the note, by their place in KnowledgeNote.links. Every other sign of the text stays. */
    @RunsCommands @HiddenFromObjC
    fun relink(note: KnowledgeNote, targets: Map<Int, String>): Written

    /** The registered attachments whose files are there now. None of them is read for that.
     * Null when the registry cannot be read. */
    @HiddenFromObjC fun attachments(): List<FileRef>?

    /** Paths of all folders but the root, also of those without notes, as the last scan, recall or update has met them.
     * Null when they cannot be told. */
    @HiddenFromObjC fun folders(): List<String>? = emptyList()

    /** The thought as it was before the last change filed it. Only the properties that commands may change can differ.
     * The path is where the note is going to move next. A taken one is a conflict before anything is written. */
    @RunsCommands @HiddenFromObjC
    fun unfile(version: Version, path: String): Written

    /** To the trash. A repeated step succeeds, as do the two below. */
    @RunsCommands @HiddenFromObjC
    fun delete(version: Version): Written

    /** The note may come back under another path when its own is taken. */
    @RunsCommands @HiddenFromObjC
    fun restore(version: Version): Written

    @RunsCommands @HiddenFromObjC
    fun purge(version: Version): Written

    /** The newest deletion first, with its time. A damaged note comes as null. */
    @HiddenFromObjC fun trash(visit: (Version, Long, KnowledgeNote?) -> Unit): Scan

    /** The ids of the notes with a text that was typed but not saved. Null when it cannot be told. */
    @HiddenFromObjC fun drafts(): Set<String>?

    /** Unsent capture text kept in device-private storage for this vault. */
    @HiddenFromObjC fun thoughtDraft(): ThoughtDraft?

    /** Stores or clears (when null or blank) the unsent capture text for this vault. */
    @HiddenFromObjC fun keepThoughtDraft(draft: ThoughtDraft?): Boolean

    /** Searches the derived full-text body index in memory without scanning note files. */
    @HiddenFromObjC fun matchBodies(terms: List<String>, partial: Map<String, List<String>> = emptyMap()): BodyMatches = BodyMatches(
        emptySet(),
        0,
        0,
    )

    /** Extracts short body snippets for the requested note ids whose disk content still matches the registry hash. */
    @HiddenFromObjC fun bodySnippets(
        noteIds: List<String>,
        terms: List<String>,
        phrase: String,
        isCurrent: () -> Boolean = { true },
    ): Map<String, String> = emptyMap()

    /** Incrementally indexes missing or changed note bodies. Returns true when complete, false if stopped by watch. */
    @HiddenFromObjC fun indexBodies(watch: ((done: Int, total: Int) -> Boolean)? = null): Boolean = true
}
