package com.ifyou.axonory.notes

import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.vault.*

/** One editing session of a note. Confined to a serial worker.
 * A save returns a new session, never retargets queued edits. */
interface Document {
    val id: DocumentId
    /** Null when the note has no identity and history of its own. */
    val version: Version?
    /** The registered text, without a header unless the source is shown. The UI may read it while the worker saves. */
    val body: String
    /** The header is part of the text. */
    val source: Boolean
    /** What the editor starts with: the draft if there is one. */
    val initial: String
    val notice: String
    /** The working file differs from the registered revision or from the draft's base. A rejected save may reveal it. */
    val conflict: Boolean
    /** The conflict is about a working file that no longer exists. */
    val missing: Boolean
    /** A draft is stored. Without one a conflicting session shows the disk version. Read after the worker finished. */
    val hasDraft: Boolean

    /** Properties of the registered text behind the editor. Unsaved changes do not count. */
    fun describe(): KnowledgeNote?
    fun checkpoint(value: String): Boolean
    fun save(value: String): Outcome
    /** Drop the draft and register the bytes that are on disk now. */
    fun acceptDisk(): Outcome
    /** Keep the edited text as a sibling note. Works even when this session can no longer write its draft. */
    fun saveCopy(value: String): Outcome
}

/** Removed means the note no longer exists and its editor must close.
 * Drafted is false when the submitted text exists only in the editor. */
class Outcome(
    val document: Document, val message: String, val success: Boolean,
    val status: Status = if (success) Status.OK else Status.FAILED, val removed: Boolean = false,
    val drafted: Boolean = true
)

/** Notes of an open vault as files: for the folder tree and the editor. */
interface Notes {
    val identity: String
    fun list(folder: String): VaultResult
    fun read(path: String): VaultResult
    /** Edit the header together with the text. */
    fun readSource(path: String): VaultResult
    fun create(path: String, text: String): VaultResult
    fun rename(version: Version, path: String): VaultResult
}

class VaultResult(
    val status: Status,
    val document: Document? = null,
    val items: List<Item> = emptyList(),
    /** Entries left out of an otherwise successful import or export. */
    val skipped: List<Problem> = emptyList(),
    /** The entry that stopped a failed operation, when it is known. */
    val problem: Problem? = null,
    /** Notes that were copied under another name, because a folder does not accept theirs. */
    val renamed: List<Problem> = emptyList(),
)

/** What disappears together with a vault. */
class Contents(val notes: Int, val drafts: Int, val trashed: Int, val attachments: Int)
