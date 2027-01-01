package com.ifyou.axonory.editor

import com.ifyou.axonory.notes.Document
import com.ifyou.axonory.notes.Outcome

/**
 * One serial writer per window. The platform enqueues work and owns the cursor and UI.
 * Only the worker touches this state. A late draft belongs to the revision returned by
 * the operation, even when its completion has not reached the UI yet.
 */
public class EditorWrites {
    private var successor: Document? = null
    private var resolved = false

    /** Start a queued command, clearing any previous save or conflict decision. */
    public fun begin() {
        successor = null
        resolved = false
    }

    public fun save(document: Document, text: String): Outcome {
        val result = document.save(text)
        successor = result.document
        return result
    }

    public fun resolve(document: Document, text: String, keepMine: Boolean): Outcome {
        val result = if (keepMine) document.saveCopy(text) else document.acceptDisk()
        successor = result.document
        resolved = result.success
        return result
    }

    /** Back to the saved text. */
    public fun discard(document: Document): Outcome {
        val result = document.discard()
        successor = result.document
        resolved = result.success
        return result
    }

    public fun target(document: Document, duringWrite: Boolean): Document = if (duringWrite) successor ?: document else document

    /** During a write means that the text was typed before its result came to the screen.
     * Never restore a draft that a successful decision has just discarded. */
    public fun checkpoint(document: Document, text: String, duringWrite: Boolean): Boolean {
        if (duringWrite && resolved) return true
        val target = target(document, duringWrite)
        // The editor has not seen yet what the save has written. A session that goes on by itself knows that.
        return target.checkpoint(if (target === document) text else target.rebase(text))
    }
}
