package com.ifyou.axonory.workflow

import com.ifyou.axonory.knowledge.*
import com.ifyou.axonory.vault.*
import kotlin.native.HiddenFromObjC

/** What a new note says. The store decides how it looks in a file. */
@HiddenFromObjC
sealed interface NewNote {
    data class Project(val name: String) : NewNote
    data class Task(val title: String, val project: String, val priority: Priority) : NewNote
    /** A note of a project, not a thought that waits for a decision. */
    data class Filed(val title: String, val project: String) : NewNote
    /** The text goes to the Inbox as it is. */
    data class Thought(val text: String) : NewNote
}

/** Properties that commands may change. */
@HiddenFromObjC
enum class NoteField(val key: String) {
    TYPE("type"), STATUS("status"), PROJECT("project"), TITLE("title"), PRIORITY("priority")
}

/** The note as it is after a confirmed step. A removal leaves none. */
@HiddenFromObjC
class Written(val status: Status, val note: KnowledgeNote? = null, val problem: Problem? = null)

/** The problem stopped the reading, skipped notes did not. */
@HiddenFromObjC
class Scan(val status: Status, val problem: Problem? = null, val skipped: List<Problem> = emptyList())

/** Confirmed notes for the scenarios. Confined to one serial worker.
 * Every step names the expected version and is refused when the note has moved on or has an unsaved draft.
 * A step publishes one whole note or nothing. After a failure the outcome may be unknown until the next scan.
 * Swift only hands a store over to the scenarios, so it does not see the steps. */
interface NoteStore {
    val identity: String
    @HiddenFromObjC fun scan(visit: (KnowledgeNote) -> Unit): Scan
    /** A taken id or path is a conflict, also after an attempt that was never confirmed.
     * A store with folders refuses a path in a missing one. */
    @HiddenFromObjC fun create(noteId: String, path: String, content: NewNote): Written
    /** Everything else in the note stays as it was. A note without properties can get a project, which adds a header. */
    @HiddenFromObjC fun change(note: KnowledgeNote, fields: Map<NoteField, String>): Written
    /** The same note under another path. Its text and id stay. A taken path is a conflict. */
    @HiddenFromObjC fun move(version: Version, path: String): Written
    /** To the trash. A repeated step succeeds, as do the two below. */
    @HiddenFromObjC fun delete(version: Version): Written
    /** The note may come back under another path when its own is taken. */
    @HiddenFromObjC fun restore(version: Version): Written
    @HiddenFromObjC fun purge(version: Version): Written
    /** The newest deletion first, with its time. A damaged note comes as null. */
    @HiddenFromObjC fun trash(visit: (Version, Long, KnowledgeNote?) -> Unit): Scan
}
