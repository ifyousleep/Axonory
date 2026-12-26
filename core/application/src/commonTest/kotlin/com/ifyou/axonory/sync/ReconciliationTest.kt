package com.ifyou.axonory.sync

import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Version
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReconciliationTest {
    private val base = Revision(Version(Paths.document("vault", "a.md")!!, "a", "1"), RevisionKind.LIVE, "first")
    private val edit = base.copy(version = base.version.copy(revision = "2"), hash = "second")
    private val move = base.copy(version = base.version.copy(address = Paths.document("vault", "b.md")!!))

    @Test fun eitherDeviceCanCreateOrEditButMissingHistoryNeedsReconciliation() {
        for (ancestor in listOf(null, base)) {
            assertEquals(Decision.PUSH, Comparison(ancestor, edit, ancestor).decide(false, false))
            assertEquals(Decision.PULL, Comparison(ancestor, ancestor, edit).decide(false, false))
            assertEquals(Decision.AGREED, Comparison(ancestor, edit, edit).decide(false, false))
            assertEquals(Decision.MERGE, Comparison(ancestor, move, edit).decide(false, false))
        }
        assertEquals(Decision.RECONCILE, Comparison(base, null, edit).decide(false, false))
        assertEquals(Decision.RECONCILE, Comparison(base, base, null).decide(false, false))
    }

    @Test fun equalRevisionTokensDoNotHideMovesOrDifferentContent() {
        val altered = base.copy(hash = "external")
        assertEquals(Decision.PUSH, Comparison(base, move, base).decide(false, false))
        assertEquals(Decision.MERGE, Comparison(base, move, altered).decide(false, false))
        val otherVault = base.version.copy(address = Paths.document("other", "a.md")!!)
        assertFailsWith<IllegalArgumentException> { Comparison(base, base, base.copy(version = otherVault)) }
    }

    @Test fun tombstonesAndEditsNeverOverwriteOneAnother() {
        for (kind in listOf(RevisionKind.TRASHED, RevisionKind.PURGED)) {
            val deletion = edit.copy(kind = kind)
            assertEquals(Decision.MERGE, Comparison(base, edit, deletion).decide(false, false))
            assertEquals(Decision.MERGE, Comparison(base, deletion, edit).decide(false, false))
            assertEquals(Decision.PULL, Comparison(base, base, deletion).decide(false, false))
        }
    }

    @Test fun draftsAndMissingFilesBlockEitherDirection() {
        for (local in listOf(null, base, move, edit)) {
            for (remote in listOf(null, base, move, edit)) {
                val comparison = Comparison(base, local, remote)
                assertEquals(Decision.WAIT_FOR_EDITOR, comparison.decide(true, false))
                assertEquals(Decision.WAIT_FOR_EDITOR, comparison.decide(false, true))
            }
        }
    }

    @Test fun identitiesAndServerIncarnationsCannotBeMixed() {
        val cursor = Cursor("v", "epoch", 2)
        assertTrue(cursor.canResumeAt(cursor))
        assertTrue(cursor.canResumeAt(cursor.copy(sequence = 3)))
        assertFalse(cursor.canResumeAt(cursor.copy(sequence = 1)))
        assertFalse(cursor.canResumeAt(cursor.copy(epoch = "restored")))
        assertFalse(cursor.canResumeAt(cursor.copy(vault = "other")))
        assertFailsWith<IllegalArgumentException> { Comparison(base, base, edit.copy(version = edit.version.copy(noteId = "other"))) }
        assertFailsWith<IllegalArgumentException> { Comparison(null, null, null) }
    }
}
