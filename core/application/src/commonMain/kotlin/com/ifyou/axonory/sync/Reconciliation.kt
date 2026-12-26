package com.ifyou.axonory.sync

import com.ifyou.axonory.vault.Version

/** Snapshot for a single note. Missing files never imply a deletion. */
internal enum class RevisionKind { LIVE, TRASHED, PURGED }

internal data class Revision(val version: Version, val kind: RevisionKind, val hash: String) {
    init {
        require(version.noteId.isNotBlank() && version.revision.isNotBlank())
        require(kind == RevisionKind.PURGED || hash.isNotBlank())
    }
}

/** A checkpoint belongs to a particular server vault and incarnation. */
internal data class Cursor(val vault: String, val epoch: String, val sequence: Long) {
    init {
        require(vault.isNotBlank() && epoch.isNotBlank() && sequence >= 0)
    }

    fun canResumeAt(head: Cursor): Boolean =
        vault == head.vault && epoch == head.epoch && sequence <= head.sequence
}

internal enum class Decision { AGREED, PUSH, PULL, MERGE, WAIT_FOR_EDITOR, RECONCILE }

/**
 * Compare complete snapshots after pull and before any mutation. Null means no
 * known revision. A deletion always has its own explicit revision.
 */
internal data class Comparison(
    val agreed: Revision?,
    val local: Revision?,
    val remote: Revision?,
) {
    init {
        val versions = listOfNotNull(agreed, local, remote).map { it.version }
        require(versions.isNotEmpty())
        require(versions.all { it.noteId == versions.first().noteId && it.address.vault == versions.first().address.vault })
    }

    fun decide(hasDraft: Boolean, missingFile: Boolean): Decision = when {
        hasDraft || missingFile -> Decision.WAIT_FOR_EDITOR
        agreed != null && (local == null || remote == null) -> Decision.RECONCILE
        local == remote -> Decision.AGREED
        local == agreed -> Decision.PULL
        remote == agreed -> Decision.PUSH
        else -> Decision.MERGE
    }
}
