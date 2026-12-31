package com.ifyou.axonory.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SceneStrategy
import androidx.navigation3.scene.SceneStrategyScope

internal enum class PaneList { HOME, PROJECT, FILES }

internal val LocalListPane = compositionLocalOf { false }

/** Only the list in a paired scene gets the compact controls and selection. */
internal data class TwoPaneScene<T : Any>(
    override val key: Any,
    override val previousEntries: List<NavEntry<T>>,
    val listEntry: NavEntry<T>,
    val detailEntry: NavEntry<T>,
) : Scene<T> {
    override val entries: List<NavEntry<T>> = listOf(listEntry, detailEntry)
    override val content: @Composable (() -> Unit) = {
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.width(360.dp).fillMaxHeight().semantics { isTraversalGroup = true }) {
                CompositionLocalProvider(LocalListPane provides true) { listEntry.Content() }
            }
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Box(Modifier.weight(1f).fillMaxHeight().semantics { isTraversalGroup = true }) {
                detailEntry.Content()
            }
        }
    }

    companion object {
        internal const val LIST_KEY = "TwoPaneList"
        internal const val DETAIL_KEY = "TwoPaneDetail"

        fun listPane(list: PaneList): Map<String, Any> = mapOf(LIST_KEY to list)

        /** The lists that the page may stand beside. */
        fun detailPane(vararg lists: PaneList): Map<String, Any> = mapOf(DETAIL_KEY to lists.toSet())
    }
}

/** Activates [TwoPaneScene] when [enabled] is true and the last two entries are list + detail panes. */
internal class TwoPaneSceneStrategy<T : Any>(private val enabled: Boolean) : SceneStrategy<T> {
    override fun SceneStrategyScope<T>.calculateScene(entries: List<NavEntry<T>>): Scene<T>? {
        if (!enabled || entries.size < 2) return null
        val listEntry = entries[entries.lastIndex - 1]
        val detailEntry = entries.last()
        val list = listEntry.metadata[TwoPaneScene.LIST_KEY] ?: return null
        if (list !in (detailEntry.metadata[TwoPaneScene.DETAIL_KEY] as? Set<*>).orEmpty()) return null
        return TwoPaneScene(
            key = listEntry.contentKey to detailEntry.contentKey,
            previousEntries = entries.dropLast(1),
            listEntry = listEntry,
            detailEntry = detailEntry,
        )
    }
}

@Composable
internal fun <T : Any> rememberTwoPaneSceneStrategy(enabled: Boolean): TwoPaneSceneStrategy<T> =
    remember(enabled) { TwoPaneSceneStrategy(enabled) }
