package com.ifyou.axonory.ui.search

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ifyou.axonory.search.SearchHit
import com.ifyou.axonory.search.SearchIntent
import com.ifyou.axonory.search.SearchKind
import com.ifyou.axonory.search.SearchLabel
import com.ifyou.axonory.search.SearchSort
import com.ifyou.axonory.search.SearchState
import com.ifyou.axonory.search.SearchStore
import com.ifyou.axonory.texts.searchStale
import com.ifyou.axonory.ui.Session
import com.ifyou.axonory.ui.StoreHolder
import com.ifyou.axonory.window.Place

/** Global vault search backed by the shared [SearchStore]. */
@Stable
internal class SearchController(private val session: Session) {
    private val held = StoreHolder(SearchStore(session.window)) { handle(it) }
    val state: SearchState get() = held.state
    val open: Boolean get() = held.state.open
    val behind: Boolean get() = held.state.opened != null
    val opened: Place? get() = held.state.opened
    var sessionId by mutableIntStateOf(0)
        private set
    var notice by mutableStateOf<String?>(null)
        private set

    fun open() {
        if (!open) sessionId++
        notice = null
        held.send(SearchIntent.Open)
    }

    fun close() {
        notice = null
        held.send(SearchIntent.Close)
    }

    fun toggle() {
        if (open) close() else open()
    }

    fun type(text: String) {
        notice = null
        held.send(SearchIntent.Type(text))
    }

    fun kind(kind: SearchKind?) {
        notice = null
        held.send(SearchIntent.Kind(kind))
    }

    fun project(project: String?) {
        notice = null
        held.send(SearchIntent.Project(project))
    }

    fun openOnly(enabled: Boolean) {
        notice = null
        held.send(SearchIntent.OpenOnly(enabled))
    }

    fun sort(sort: SearchSort) {
        notice = null
        held.send(SearchIntent.Sort(sort))
    }

    fun clear() {
        notice = null
        held.send(SearchIntent.Clear)
    }

    fun select(hit: SearchHit) {
        if (session.writer.busy || !open) return
        notice = null
        held.send(SearchIntent.Select(hit))
    }

    fun end() = held.close()

    private fun handle(label: SearchLabel) {
        when (label) {
            is SearchLabel.Stale -> notice = searchStale(label.path)
            SearchLabel.Opened -> notice = null
        }
    }
}
