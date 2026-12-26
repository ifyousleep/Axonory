package com.ifyou.axonory.presentation

import com.ifyou.axonory.inbox.InboxIntent
import com.ifyou.axonory.inbox.store.InboxStore
import com.ifyou.axonory.trash.TrashStore
import com.ifyou.axonory.window.Go
import com.ifyou.axonory.window.Place
import com.ifyou.axonory.window.Route
import com.ifyou.axonory.window.TestWindow
import com.ifyou.axonory.window.WindowIntent
import com.ifyou.axonory.window.WindowLabel
import com.ifyou.axonory.window.WindowState
import com.ifyou.axonory.window.without
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** A window may be closed while others of the app go on. */
class FeatureTest {
    private val window = TestWindow(columns = true).also { it.enter() }

    @Test fun stoppedWatcherHearsNothingMore() {
        val states = mutableListOf<WindowState>()
        val labels = mutableListOf<WindowLabel>()
        val other = mutableListOf<WindowState>()
        val watch = window.store.watch({ states += it }, { labels += it })
        window.store.watch({ other += it }, {})
        assertEquals(1, states.size)
        window.go(Route.Folder("Лес"))
        assertTrue(states.size > 1)
        watch.stop()
        watch.stop()
        val (seen, told) = states.size to labels.size
        val before = other.size
        window.send(WindowIntent.Reload)
        assertEquals(seen to told, states.size to labels.size)
        assertTrue(other.size > before)
    }

    @Test fun closedWindowIgnoresTheEndOfItsStep() {
        window.store.accept(WindowIntent.Go(Place(Route.Folder("Лес")), null))
        val state = window.state
        val labels = window.labels.size
        window.store.close()
        window.desk.settle()
        window.send(WindowIntent.Go(Place(Route.Inbox), null))
        assertSame(state, window.state)
        assertEquals(labels, window.labels.size)
    }

    /** The window goes on without a function that was closed before it. */
    @Test fun closedFunctionIsForgottenByItsWindow() {
        val guests = window.store.steps.guests.size
        val inbox = InboxStore(window.store)
        val trash = TrashStore(window.store)
        assertEquals(guests + 2, window.store.steps.guests.size)
        inbox.accept(InboxIntent.Type("мысль"))
        inbox.close()
        trash.close()
        assertEquals(guests, window.store.steps.guests.size)
        window.send(WindowIntent.Leave)
        assertEquals("мысль", inbox.state.thought.text)
    }

    /** The state is for the screens, so nothing in it reads or changes a vault. */
    @Test fun stateHasOnlyFactsAboutTheVault() {
        val vault = assertNotNull(window.state.vault)
        assertEquals(window.disk.identity, vault.key)
        assertTrue(vault.working && vault.portable && window.state.working)
        assertSame(window.vault, assertNotNull(window.store.vault).notes)
        window.send(WindowIntent.Leave)
        assertNull(window.state.vault)
        assertNull(window.store.vault)
    }
}
