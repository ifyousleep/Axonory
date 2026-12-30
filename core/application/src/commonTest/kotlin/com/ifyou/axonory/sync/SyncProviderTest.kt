package com.ifyou.axonory.sync

import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Version
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SyncProviderTest {
    private val base = Revision(Version(Paths.document("v", "a.md")!!, "a", "1"), RevisionKind.LIVE, "low|body")
    private val edit = base.copy(version = base.version.copy(revision = "2"), hash = "low|edited")

    private fun both(run: (SyncProvider, SyncDevice, SyncDevice) -> Unit) {
        val scope = Binding("ordered", "user", "v", "original")
        for (provider in listOf(OrderedServer(scope), FileSpace(scope.copy(provider = "files")))) {
            val a = SyncDevice(provider.binding)
            val b = SyncDevice(provider.binding)
            a.edit("seed", base)
            assertEquals(Decision.PUSH, a.pull(provider))
            assertEquals(Receipt.CONFIRMED, a.push(provider))
            assertEquals(Decision.AGREED, a.pull(provider))
            assertEquals(Decision.PULL, b.pull(provider))
            run(provider, a, b)
        }
    }

    @Test fun offlineBranchesSurviveReconnectAndRacingPublication() {
        val move = base.copy(version = base.version.copy(address = Paths.document("v", "b.md")!!))
        for (other in listOf(
            edit.copy(hash = "high|body"),
            edit.copy(hash = "low|alternative"),
            move,
            edit.copy(kind = RevisionKind.TRASHED),
            edit.copy(kind = RevisionKind.PURGED, hash = ""),
        )) {
            both { provider, a, b ->
                a.edit("left", edit)
                b.edit("right", other)
                val before = b.checkpoint
                assertEquals(Decision.PUSH, b.pull(provider))
                a.push(provider)
                assertEquals(Decision.MERGE, b.pull(provider))
                assertEquals(before, b.checkpoint)
                assertEquals(other, b.local?.revision)
                // A stale publisher can still create an immutable sibling.
                b.push(provider)
                assertEquals(Decision.MERGE, a.pull(provider))
                assertEquals(Decision.MERGE, b.pull(provider))
                assertEquals(edit, a.local?.revision)
                assertEquals(other, b.local?.revision)
                assertEquals(setOf(base, edit, other), inventory(provider).map { it.revision }.toSet())
            }
        }
    }

    private fun inventory(provider: SyncProvider): List<Change> = buildList {
        var next: Checkpoint? = null
        do {
            val page = assertNotNull(provider.read(next))
            addAll(page.changes)
            next = page.after
        } while (page.more)
    }

    @Test fun lostReplyAndCrashAfterApplyReplayOneLogicalChange() = both { provider, a, b ->
        val lost = object : SyncProvider by provider {
            override fun publish(change: Change): Receipt {
                assertEquals(Receipt.CONFIRMED, provider.publish(change))
                return Receipt.UNKNOWN
            }
        }
        a.edit("send", edit)
        assertEquals(Receipt.UNKNOWN, a.push(lost))
        assertEquals(Receipt.CONFIRMED, a.push(provider))
        val before = b.checkpoint
        assertEquals(Decision.PULL, b.pull(provider, crashAfterApply = true))
        assertEquals(before, b.checkpoint)
        assertEquals(edit, b.local?.revision)
        val expected = a.history + assertNotNull(a.local)
        assertEquals(expected, b.history)
        assertEquals(Decision.AGREED, b.pull(provider))
        assertEquals(expected, b.history)
        assertTrue(assertNotNull(provider.read(b.checkpoint)).changes.isEmpty())
        assertEquals(expected, inventory(provider).toSet())
    }

    @Test fun incompletePublicationWaitsForParentAndReplaysAllPages() = both { provider, _, b ->
        val parent = Change(provider.binding, "first", "seed", edit)
        val child = parent.copy(id = "last", parent = "first", revision = edit.copy(kind = RevisionKind.TRASHED))
        val before = b.checkpoint
        provider.publish(child)
        assertEquals(Decision.RECONCILE, b.pull(provider))
        assertEquals(before, b.checkpoint)
        assertEquals(base, b.local?.revision)
        provider.publish(parent)
        assertEquals(Decision.PULL, b.pull(provider))
        assertEquals(child, b.local)
        assertEquals(3, b.history.size)
        assertTrue(parent in b.history)
    }

    @Test fun interruptedPaginationDoesNotCommitAPrefix() = both { provider, a, b ->
        a.edit("change", edit)
        a.push(provider)
        val before = b.checkpoint
        val interrupted = object : SyncProvider by provider {
            override fun read(after: Checkpoint?): Page? {
                if (after != before) return null
                return provider.read(after)?.copy(more = true)
            }
        }
        assertEquals(Decision.RECONCILE, b.pull(interrupted))
        assertEquals(before, b.checkpoint)
        assertEquals(base, b.local?.revision)
        assertEquals(Decision.PULL, b.pull(provider))
        assertEquals(edit, b.local?.revision)
    }

    @Test fun conflictingCopiesAreRejectedInBothDirections() = both { provider, a, b ->
        val original = assertNotNull(a.local)
        val collision = original.copy(revision = edit)
        assertEquals(Receipt.COLLISION, provider.publish(collision))
        val broken = object : SyncProvider by provider {
            override fun read(after: Checkpoint?) = Page(listOf(original, collision), checkNotNull(after), false)
        }
        val before = b.checkpoint
        assertEquals(Decision.RECONCILE, b.pull(broken))
        assertEquals(before, b.checkpoint)
        assertEquals(setOf(original), b.history)
        assertEquals(listOf(original), inventory(provider))
    }

    @Test fun rejectedCheckpointBlocksPublicationUntilFullReconciliation() = both { provider, a, b ->
        val original = inventory(provider)
        b.edit("pending", edit)
        b.checkpoint = Checkpoint(provider.binding, "invalid")
        assertEquals(Decision.RECONCILE, b.pull(provider))
        assertFailsWith<IllegalStateException> { b.push(provider) }

        b.checkpoint = null
        assertFailsWith<IllegalStateException> { b.push(provider) }
        b.draft = true
        assertEquals(Decision.WAIT_FOR_EDITOR, b.pull(provider))
        b.draft = false
        assertFailsWith<IllegalStateException> { b.push(provider) }
        assertEquals(original, inventory(provider))
        assertEquals(edit, b.local?.revision)

        assertEquals(Decision.PUSH, b.pull(provider))
        assertEquals(Receipt.CONFIRMED, b.push(provider))
        assertEquals(Decision.PULL, a.pull(provider))
        assertEquals(edit, a.local?.revision)
        assertEquals(2, inventory(provider).size)
    }

    @Test fun invalidCheckpointAndMissingRemoteNeverMeanDeletion() = both { provider, a, b ->
        a.edit("edit", edit)
        a.push(provider)
        val bad = Checkpoint(provider.binding, "invalid")
        b.checkpoint = bad
        assertEquals(Decision.RECONCILE, b.pull(provider))
        assertEquals(bad, b.checkpoint)
        b.checkpoint = null
        val empty = object : SyncProvider by provider {
            override fun read(after: Checkpoint?) = Page(emptyList(), bad, false)
        }
        assertEquals(Decision.RECONCILE, b.pull(empty))
        assertFailsWith<IllegalStateException> { b.push(provider) }
        assertNull(b.checkpoint)
        assertEquals(base, b.local?.revision)
        assertEquals(Decision.PULL, b.pull(provider))
        assertEquals(edit, b.local?.revision)
        assertEquals(2, b.history.size)
        b.edit("after-recovery", edit.copy(hash = "high|edited"))
        assertEquals(Receipt.CONFIRMED, b.push(provider))
    }

    @Test fun unsavedOrMissingLocalFileBlocksPullAndPush() = both { provider, a, b ->
        a.edit("edit", edit)
        a.push(provider)
        val before = b.checkpoint
        for (draft in listOf(true, false)) {
            b.draft = draft
            b.missingFile = !draft
            assertEquals(Decision.WAIT_FOR_EDITOR, b.pull(provider))
            assertFailsWith<IllegalStateException> { b.push(provider) }
            assertEquals(before, b.checkpoint)
            assertEquals(base, b.local?.revision)
        }
        b.missingFile = false
        assertEquals(Decision.PULL, b.pull(provider))
    }

    @Test fun checkpointsAndChangesAreScoped() = both { provider, a, _ ->
        val scope = provider.binding
        for (other in listOf(
            scope.copy(provider = "other"),
            scope.copy(account = "other"),
            scope.copy(vault = "other"),
            scope.copy(incarnation = "reset"),
        )) {
            val foreign = SyncDevice(other)
            assertEquals(Decision.RECONCILE, foreign.pull(provider))
            assertNull(provider.read(assertNotNull(a.checkpoint).copy(binding = other)))
            assertFailsWith<IllegalArgumentException> { foreign.push(provider) }
            assertNull(foreign.local)
        }
    }
}
