package com.ifyou.axonory.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder

private const val RECENT_PROJECTS = 8

internal fun projectListKey(project: String, notes: Boolean) = if (notes) "notes/$project" else "project/$project"

/** Keep both tabs together. Only committed navigation changes recency, never a predictive back preview. */
@Composable
internal fun rememberVaultLists(vault: String?, projects: List<String>?, current: String?): SaveableStateHolder = key(vault) {
    val lists = rememberSaveableStateHolder()
    val recent = rememberSaveable(saver = listSaver<MutableList<String>, String>({ it.toList() }, { it.toMutableList() })) {
        mutableListOf<String>()
    }
    SideEffect {
        fun forget(project: String) {
            recent.remove(project)
            lists.removeState(projectListKey(project, notes = false))
            lists.removeState(projectListKey(project, notes = true))
        }
        // During restore or a failed read there is no authoritative list of projects yet.
        if (projects != null) {
            recent.filterNot { it in projects }.forEach(::forget)
            if (current != null && current in projects && recent.lastOrNull() != current) {
                recent.remove(current)
                recent.add(current)
                if (recent.size > RECENT_PROJECTS) forget(recent.first())
            }
        }
    }
    remember(lists, vault) { VaultLists(vault, lists) }
}

// A different holder alone cannot reset a still-composed list with the same project name.
private class VaultLists(private val vault: String?, private val holder: SaveableStateHolder) : SaveableStateHolder by holder {
    @Composable
    override fun SaveableStateProvider(key: Any, content: @Composable () -> Unit) {
        key(vault) { holder.SaveableStateProvider(key, content) }
    }
}
