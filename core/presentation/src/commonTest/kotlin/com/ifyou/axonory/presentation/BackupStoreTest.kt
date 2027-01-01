package com.ifyou.axonory.presentation

import com.ifyou.axonory.notes.BackupOmission
import com.ifyou.axonory.notes.OmissionKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BackupStoreTest {
    @Test fun optionsAndSourceAreFrozenWhileRunning() {
        val store = BackupStore()
        var stops = 0
        store.watch({}, { stops++ })
        store.accept(BackupIntent.Create("A"))
        assertTrue(store.state.drafts)
        store.accept(BackupIntent.Select(false))
        store.accept(BackupIntent.Start)
        store.accept(BackupIntent.Create("B"))
        store.accept(BackupIntent.Select(true))
        assertEquals("A", store.state.source)
        assertFalse(store.state.drafts)
        store.accept(BackupIntent.Progress(BackupPhase.PACKING))
        store.accept(BackupIntent.Dismiss)
        assertEquals(1, stops)
        assertEquals(BackupPhase.PACKING, store.state.phase)
        store.accept(BackupIntent.Finish)
        store.accept(BackupIntent.Dismiss)
        assertEquals(BackupState(), store.state)
        store.accept(BackupIntent.Restore)
        assertTrue(store.state.fork)
        store.accept(BackupIntent.Select(false))
        store.accept(BackupIntent.Start)
        assertEquals(BackupPhase.CHECKING, store.state.phase)
        assertFalse(store.state.fork)
        val omissions = listOf(BackupOmission("notes/a.md", "a.md", OmissionKind.NOTE))
        store.accept(BackupIntent.Review(omissions))
        assertEquals(BackupPhase.REVIEW, store.state.phase)
        store.accept(BackupIntent.Dismiss)
        assertEquals(2, stops)
        store.accept(BackupIntent.Finish)
        assertEquals(omissions, store.state.omissions)
        store.accept(BackupIntent.Create("C"))
        assertTrue(store.state.omissions.isEmpty())
        store.close()
    }
}
