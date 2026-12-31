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
import kotlinx.serialization.json.Json

private val routerJson = Json { ignoreUnknownKeys = true }

/**
 * Android single-pane shell state for the Vault hub and its pages.
 * Kept out of `:core:presentation` so the shared KMP window model has no Android-only routes.
 */
@Stable
internal class VaultRouter(
    vault: String? = null,
    hub: Boolean = false,
    pages: List<VaultPage> = emptyList(),
    searchSession: Int = 0,
    searchOrigin: List<ScreenKey> = listOf(ScreenKey.Home),
) {
    private var owner by mutableStateOf(vault)
    private var hubOpen by mutableStateOf(hub)
    private var openPages by mutableStateOf(pages)
    private var searchOriginSession: Int = searchSession
    private var searchOriginStack: List<ScreenKey> = searchOrigin

    /** True when the Vault hub should be shown for the current frame. */
    fun effectiveHub(vault: String?, place: Place?, hasStorage: Boolean, working: Boolean, searchBehind: Boolean = false): Boolean = when {
        hasStorage && !working -> false
        place == null -> owner == vault && hubOpen
        isFolderAnchor(place, working) -> true
        else -> owner == vault && hubOpen && (searchBehind || keepsHub(place))
    }

    /** Vault pages visible on the current frame; clears immediately when leaving their ground or switching vaults. */
    fun effectivePages(
        vault: String?,
        place: Place?,
        hasStorage: Boolean,
        working: Boolean,
        noteOpen: Boolean,
        searchBehind: Boolean = false,
    ): List<VaultPage> {
        val inactive = owner != vault || openPages.isEmpty()
        if (inactive || noteOpen || searchBehind) return emptyList()
        if (place == null) return openPages
        if (hasStorage && !working) {
            return if (place.route is Route.Folder && place.pick == null) openPages else emptyList()
        }
        val staysOnHub = effectiveHub(vault, place, hasStorage, working) && isHubGround(place)
        return if (staysOnHub) openPages else emptyList()
    }

    fun sync(
        vault: String?,
        place: Place?,
        hasStorage: Boolean,
        working: Boolean,
        noteOpen: Boolean,
        searchOpen: Boolean = false,
        searchBehind: Boolean = false,
    ) {
        val nextHub = effectiveHub(vault, place, hasStorage, working, searchBehind)
        val nextPages = effectivePages(vault, place, hasStorage, working, noteOpen, searchBehind)
        val ownerChanged = owner != vault
        if (ownerChanged) owner = vault
        if (hubOpen != nextHub) hubOpen = nextHub
        if (openPages != nextPages) openPages = nextPages
        if (ownerChanged || (!searchOpen && !searchBehind)) {
            searchOriginSession = 0
            searchOriginStack = listOf(ScreenKey.Home)
        }
    }

    fun recordSearchOrigin(sessionId: Int, stack: List<ScreenKey>) {
        searchOriginSession = sessionId
        searchOriginStack = stack.ifEmpty { listOf(ScreenKey.Home) }
    }

    fun searchOrigin(sessionId: Int): List<ScreenKey> =
        if (searchOriginSession == sessionId && searchOriginStack.isNotEmpty()) searchOriginStack else listOf(ScreenKey.Home)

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
                listOf(
                    state.owner.orEmpty(),
                    if (state.hubOpen) "1" else "0",
                    state.searchOriginSession.toString(),
                    routerJson.encodeToString(state.searchOriginStack),
                ) + state.openPages.map { it.name }
            },
            restore = { saved ->
                val vault = saved.getOrNull(0)?.ifEmpty { null }
                val hub = saved.getOrNull(1) == "1"
                val savedSession = saved.getOrNull(2)?.toIntOrNull()
                val session = savedSession ?: 0
                val stack = saved.getOrNull(3)?.takeIf { savedSession != null }?.let { raw ->
                    runCatching { routerJson.decodeFromString<List<ScreenKey>>(raw) }.getOrNull()
                }?.takeIf { it.isNotEmpty() } ?: listOf(ScreenKey.Home)
                val pages = saved.drop(
                    if (savedSession ==
                        null
                    ) {
                        2
                    } else {
                        4
                    },
                ).mapNotNull { name -> runCatching { VaultPage.valueOf(name) }.getOrNull() }
                VaultRouter(vault, hub, pages, session, stack)
            },
        )
    }
}
