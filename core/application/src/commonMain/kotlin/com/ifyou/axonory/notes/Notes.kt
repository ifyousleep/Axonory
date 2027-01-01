package com.ifyou.axonory.notes

import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.vault.DocumentId
import com.ifyou.axonory.vault.Item
import com.ifyou.axonory.vault.Problem
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.vault.Version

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

    /** What the user should know about the text that was just opened. */
    val notice: OpenNotice?

    /** The working file differs from the registered revision or from the draft's base. A rejected save may reveal it. */
    val conflict: Boolean

    /** The conflict is about a working file that no longer exists. */
    val missing: Boolean

    /** A draft is stored. Without one a conflicting session shows the disk version. Read after the worker finished. */
    val hasDraft: Boolean

    /** Properties of the registered text behind the editor. Unsaved changes do not count. */
    fun describe(): KnowledgeNote?
    fun checkpoint(value: String): Boolean

    /** A text that was typed on while the save was running that has made this session. It continues the submitted text, so it gets
     * the date that the save has written. Every other text means what it says, also with an older date. */
    fun rebase(typed: String): String = typed

    /** An edit that may go to its file without a question: nobody else has changed the file, and the header does not lose its sense.
     * Plain files are never written unasked. */
    fun finished(value: String): Boolean = false
    fun save(value: String): Outcome

    /** Drop the draft and register the bytes that are on disk now. */
    fun acceptDisk(): Outcome

    /** Give up the unsaved text for the saved one. Refused in a conflict, where the draft may hold the only copy of a text. */
    fun discard(): Outcome

    /** Keep the edited text as a sibling note. Works even when this session can no longer write its draft. */
    fun saveCopy(value: String): Outcome
}

enum class OpenNotice { DRAFT_RESTORED, DRAFT_LEFT, FILE_MISSING, FILE_CHANGED, CONFLICT_COPY }

/** What a step of the editor came to. */
enum class SaveReply {
    SAVED,
    UNCHANGED,
    DRAFT_FAILED,
    NOT_WRITTEN,
    NO_ACCESS,
    UNCONFIRMED,
    UNSUPPORTED,
    TOO_LARGE,

    /** The file differs from the text behind the editor, so the user chooses. */
    CONFLICT,

    /** The vault has moved on, although the file itself is the same. */
    REJECTED,
    ADOPTED,
    NOT_ADOPTED,
    REMOVED,

    /** The unsaved text is gone, the file was not touched. */
    DISCARDED,
    NOT_DISCARDED,

    /** The text became a note of its own. The name tells what happened to the original. */
    COPIED,
    COPIED_REMOVED,
    COPIED_UNSETTLED,
    NOT_COPIED,

    /** Plain files never lose a foreign edit, the text goes to a copy beside them. */
    COPY_ONLY,
    CONFLICT_COPY,
    COPY_UNCONFIRMED,
    CONFLICT_COPY_UNCONFIRMED,
}

/** Removed means the note no longer exists and its editor must close.
 * Drafted is false when the submitted text exists only in the editor. */
class Outcome(
    val document: Document,
    val reply: SaveReply,
    val success: Boolean,
    val status: Status = if (success) Status.OK else Status.FAILED,
    val removed: Boolean = false,
    val drafted: Boolean = true,
    /** The text is saved, but its draft could not be removed. */
    val draftLeft: Boolean = false,
)

/** Notes of an open vault as files: for the folder tree and the editor. */
interface Notes {
    val identity: String

    /** Folders by name, then notes by what they call themselves. */
    fun list(folder: String): VaultResult

    /** Paths of all folders but the root, ordered by their own names. Reads no notes, so it suits a tree.
     * Null when the registry cannot be read. */
    fun folders(): List<String>?

    /** Makes one empty folder, with parents also those above it that are missing. Nothing is overwritten or taken over:
     * a name that is in use, also by a file that the vault does not know, is a conflict. A missing parent is one, too,
     * unless it may be made. All of this is checked before the first write, so such a refusal leaves nothing behind.
     * When the storage fails on the way, the parents made so far stay as folders of the vault. */
    fun createFolder(path: String, parents: Boolean = false): VaultResult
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

/** Optional for a visible folder. The offer belongs to this open vault and only the writer may accept it. */
interface Discoverable {
    fun discover(proceed: () -> Boolean): NewFiles?
}

interface NewFiles {
    val count: Int
    fun accept(): VaultResult
}

/** Optional batch folder listing so ancestor folders share one registry read and note survey. */
interface FolderBatch {
    fun listAll(folders: List<String>): Map<String, VaultResult>
}
