package com.ifyou.axonory.ui

import androidx.compose.runtime.saveable.SaverScope
import com.ifyou.axonory.ui.vault.VaultPage
import com.ifyou.axonory.window.Pick
import com.ifyou.axonory.window.Place
import com.ifyou.axonory.window.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultRouterTest {
    @Test fun saverRoundTripsHubAndPages() {
        val router = VaultRouter()
        router.openHub("v1")
        router.openPage("v1", VaultPage.SETTINGS)
        router.openPage("v1", VaultPage.COPIES)
        val saved = with(VaultRouter.Saver) { SaverScope { true }.save(router) }
        val restored = VaultRouter.Saver.restore(saved!!)!!
        assertTrue(restored.effectiveHub("v1", null, hasStorage = true, working = true))
        assertEquals(
            listOf(VaultPage.SETTINGS, VaultPage.COPIES),
            restored.effectivePages("v1", null, hasStorage = true, working = true, noteOpen = false),
        )
    }

    @Test fun switchingVaultClearsHubAndPagesOnFirstFrame() {
        val router = VaultRouter("v1", hub = true, pages = listOf(VaultPage.ABOUT))
        assertFalse(router.effectiveHub("v2", Place(Route.Inbox), hasStorage = true, working = true))
        assertEquals(
            emptyList<VaultPage>(),
            router.effectivePages("v2", Place(Route.Inbox), hasStorage = true, working = true, noteOpen = false),
        )
    }

    @Test fun coldRestorePreservesHubAndPagesWhilePlaceIsNull() {
        val router = VaultRouter("v1", hub = true, pages = listOf(VaultPage.COPIES))
        assertTrue(router.effectiveHub("v1", null, hasStorage = true, working = true))
        assertEquals(
            listOf(VaultPage.COPIES),
            router.effectivePages("v1", null, hasStorage = true, working = true, noteOpen = false),
        )
    }

    @Test fun demoSettingsClearsWhenOpeningNoteFromSearch() {
        val router = VaultRouter("demo", hub = false, pages = listOf(VaultPage.SETTINGS))
        val root = Place(Route.Folder(""))
        assertFalse(router.effectiveHub("demo", root, hasStorage = true, working = false))
        assertEquals(
            listOf(VaultPage.SETTINGS),
            router.effectivePages("demo", root, hasStorage = true, working = false, noteOpen = false),
        )
        val opened = Place(Route.Folder(""), Pick.Note("Welcome.md"))
        assertEquals(
            emptyList<VaultPage>(),
            router.effectivePages("demo", opened, hasStorage = true, working = false, noteOpen = true),
        )
    }

    @Test fun managedVaultKeepsHubForFoldersAndTrashButClearsPages() {
        val router = VaultRouter("v1", hub = true, pages = listOf(VaultPage.SETTINGS))
        val folder = Place(Route.Folder("Forest"), from = Place(Route.Projects))
        assertTrue(router.effectiveHub("v1", folder, hasStorage = true, working = true))
        assertEquals(
            emptyList<VaultPage>(),
            router.effectivePages("v1", folder, hasStorage = true, working = true, noteOpen = false),
        )
        val trash = Place(Route.Trash, from = Place(Route.Projects))
        assertTrue(router.effectiveHub("v1", trash, hasStorage = true, working = true))
        assertEquals(
            emptyList<VaultPage>(),
            router.effectivePages("v1", trash, hasStorage = true, working = true, noteOpen = false),
        )
    }

    @Test fun searchToTaskCardClearsBothHubAndPages() {
        val router = VaultRouter("v1", hub = true, pages = listOf(VaultPage.SETTINGS))
        val card = Place(Route.Project("Forest"), Pick.Card("task-1"))
        assertFalse(router.effectiveHub("v1", card, hasStorage = true, working = true))
        assertEquals(
            emptyList<VaultPage>(),
            router.effectivePages("v1", card, hasStorage = true, working = true, noteOpen = false),
        )
        router.sync("v1", card, hasStorage = true, working = true, noteOpen = false)
        assertFalse(router.effectiveHub("v1", Place(Route.Inbox), hasStorage = true, working = true))
    }

    @Test fun folderWithoutOriginAnchorsHubForManagedVault() {
        val router = VaultRouter("v1", hub = false, pages = emptyList())
        val revealed = Place(Route.Folder("Forest"))
        assertTrue(router.effectiveHub("v1", revealed, hasStorage = true, working = true))
        assertFalse(router.effectiveHub("v1", revealed, hasStorage = true, working = false))
    }

    @Test fun searchBehindKeepsHubAndClearsPagesAndSaverRoundTripsOrigin() {
        val router = VaultRouter("v1", hub = true, pages = listOf(VaultPage.SETTINGS))
        val origin = listOf(ScreenKey.Home, ScreenKey.Files(""))
        router.recordSearchOrigin(3, origin)
        val card = Place(Route.Project("Forest"), Pick.Card("task-1"))
        assertTrue(router.effectiveHub("v1", card, hasStorage = true, working = true, searchBehind = true))
        assertEquals(
            emptyList<VaultPage>(),
            router.effectivePages("v1", card, hasStorage = true, working = true, noteOpen = false, searchBehind = true),
        )
        router.sync("v1", card, hasStorage = true, working = true, noteOpen = false, searchOpen = false, searchBehind = true)
        assertEquals(origin, router.searchOrigin(3))

        val saved = with(VaultRouter.Saver) { SaverScope { true }.save(router) }
        val restored = VaultRouter.Saver.restore(saved!!)!!
        assertTrue(restored.effectiveHub("v1", card, hasStorage = true, working = true, searchBehind = true))
        assertEquals(origin, restored.searchOrigin(3))
        assertEquals(listOf(ScreenKey.Home), restored.searchOrigin(99))

        restored.sync("v1", card, hasStorage = true, working = true, noteOpen = false, searchOpen = false, searchBehind = false)
        assertEquals(listOf(ScreenKey.Home), restored.searchOrigin(3))
        assertFalse(restored.effectiveHub("v1", card, hasStorage = true, working = true, searchBehind = false))
    }

    @Test fun switchingVaultClearsRecordedSearchEvenIfSearchFlagIsStillSet() {
        val router = VaultRouter("v1", hub = true)
        router.recordSearchOrigin(7, listOf(ScreenKey.Home, ScreenKey.Project("Forest")))
        router.sync("v2", Place(Route.Inbox), hasStorage = true, working = true, noteOpen = false, searchOpen = true)
        assertEquals(listOf(ScreenKey.Home), router.searchOrigin(7))
    }

    @Test fun previousRouterSaverKeepsExistingToolPages() {
        val router = requireNotNull(VaultRouter.Saver.restore(listOf("v1", "1", "SETTINGS", "COPIES")))
        assertEquals(listOf(VaultPage.SETTINGS, VaultPage.COPIES), router.effectivePages("v1", null, true, true, false))
    }
}
