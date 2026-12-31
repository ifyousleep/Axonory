package com.ifyou.axonory.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import com.ifyou.axonory.ui.vault.VaultPage
import com.ifyou.axonory.window.Place
import com.ifyou.axonory.window.Route
import com.ifyou.axonory.window.folders

/**
 * Android single-pane shell state for the Vault hub and its pages.
 * Kept out of `:core:presentation` so the shared KMP window model has no Android-only routes.
 */
@Stable
internal class VaultRouter(vault: String? = null, hub: Boolean = false, pages: List<VaultPage> = emptyList()) {
    private var owner by mutableStateOf(vault)
    private var hubOpen by mutableStateOf(hub)
    private var openPages by mutableStateOf(pages)

    /** True when the Vault hub should be shown for the current frame. */
    fun effectiveHub(vault: String?, place: Place?, hasStorage: Boolean, working: Boolean): Boolean = when {
        hasStorage && !working -> false
        place == null -> owner == vault && hubOpen
        isFolderAnchor(place, working) -> true
        else -> owner == vault && hubOpen && keepsHub(place)
    }

    /** Vault pages visible on the current frame; clears immediately when leaving their ground or switching vaults. */
    fun effectivePages(vault: String?, place: Place?, hasStorage: Boolean, working: Boolean, noteOpen: Boolean): List<VaultPage> {
        if (owner != vault || openPages.isEmpty() || noteOpen) return emptyList()
        if (place == null) return openPages
        if (hasStorage && !working) {
            return if (place.route is Route.Folder && place.pick == null) openPages else emptyList()
        }
        val staysOnHub = effectiveHub(vault, place, hasStorage, working) && isHubGround(place)
        return if (staysOnHub) openPages else emptyList()
    }

    fun sync(vault: String?, place: Place?, hasStorage: Boolean, working: Boolean, noteOpen: Boolean) {
        val nextHub = effectiveHub(vault, place, hasStorage, working)
        val nextPages = effectivePages(vault, place, hasStorage, working, noteOpen)
        if (owner != vault) owner = vault
        if (hubOpen != nextHub) hubOpen = nextHub
        if (openPages != nextPages) openPages = nextPages
    }

    fun openHub(vault: String?) {
        owner = vault
        openPages = emptyList()
        hubOpen = true
    }

    fun closeHub() {
        hubOpen = false
        openPages = emptyList()
    }

    fun openPage(vault: String?, page: VaultPage) {
        val below = if (owner == vault) openPages else emptyList()
        owner = vault
        openPages = if (page in below) below else below + page
    }

    fun closePage() {
        openPages = openPages.dropLast(1)
    }

    private fun isFolderAnchor(place: Place, working: Boolean): Boolean = working && tailOfFrom(place).route is Route.Folder

    private fun tailOfFrom(place: Place): Place = generateSequence(place) { it.from }.last()

    private fun keepsHub(place: Place): Boolean = isHubGround(place) || place.folders.isNotEmpty() || place.route == Route.Trash

    private fun isHubGround(place: Place): Boolean = place.pick == null && place.route.isHubGroundRoute()

    private fun Route.isHubGroundRoute(): Boolean = this == Route.Inbox || this == Route.Projects || this == Route.Problems

    companion object {
        val Saver = listSaver<VaultRouter, String>(
            save = { state ->
                listOf(state.owner.orEmpty(), if (state.hubOpen) "1" else "0") + state.openPages.map { it.name }
            },
            restore = { saved ->
                val vault = saved.getOrNull(0)?.ifEmpty { null }
                val hub = saved.getOrNull(1) == "1"
                val pages = saved.drop(2).mapNotNull { name -> runCatching { VaultPage.valueOf(name) }.getOrNull() }
                VaultRouter(vault, hub, pages)
            },
        )
    }
}
