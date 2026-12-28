package com.ifyou.axonory.ui.projects

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalViewConfiguration
import com.ifyou.axonory.ui.ReturnFocus
import com.ifyou.axonory.ui.Returning
import com.ifyou.axonory.views.Backlog
import com.ifyou.axonory.views.BacklogGroup
import com.ifyou.axonory.views.BacklogRows
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal const val TABS = "/tabs"

internal val BacklogGroup.headingKey get() = if (done) "/heading/done" else "/heading/open"

/** The keys of everything in the list from top to bottom, in the order of BacklogPage. */
internal fun backlogKeys(board: Backlog, rows: BacklogRows, groups: List<BacklogGroup>): List<String> = buildList {
    add("/title")
    add(TABS)
    if (board.destination == null) add("/hint")
    if (rows.showFilters) add("/filters")
    for (group in groups) {
        add(group.headingKey)
        group.rows.forEach { add(it.note.version.noteId) }
    }
    if (rows.count == 0) add("/empty")
    add("/end")
}

/**
 * A changed task goes to another place in the list, but the user stays where they are: neither the scroll
 * nor the focus follows the row. Only a change that is taken back leads to its row.
 */
internal class BacklogPlace(val list: LazyListState, private val scope: CoroutineScope, private val doubleTap: Long) {
    /** After is what stood below the row. Rows above may leave in the meantime, so the index alone says nothing. */
    private class Step(val id: String, val from: Int, val after: String?, val next: String?, val back: Boolean)

    var keys: List<String> = emptyList()
        private set
    private var step by mutableStateOf<Step?>(null)

    /** Rows that may move because of the user. */
    private val acted = mutableSetOf<String>()
    private var tapped: Step? = null

    /** The row that gets the focus. */
    var returning by mutableStateOf(Returning())
        private set
    val focus = FocusRequester()
    fun focused(id: String) = if (id == returning.origin) Modifier.focusRequester(focus) else Modifier

    private fun begin(id: String, back: Boolean): Step {
        val from = keys.indexOf(id)
        fun row(index: Int) = keys.getOrNull(index)?.takeUnless { it.startsWith("/") }
        acted += id
        return Step(id, from, keys.getOrNull(from + 1), row(from + 1) ?: row(from - 1), back).also { step = it }
    }

    /** The next row comes right under the finger, and the second half of a double tap must not change it, too. */
    fun tap(id: String, change: () -> Unit) {
        val last = tapped
        if (last != null && (last.id == id || last.from == keys.indexOf(id))) return
        val now = begin(id, back = false)
        tapped = now
        scope.launch {
            delay(doubleTap)
            if (tapped === now) tapped = null
        }
        change()
    }

    fun change(id: String, change: () -> Unit) {
        begin(id, back = false)
        change()
    }

    fun undo(id: String, change: () -> Unit) {
        begin(id, back = true)
        change()
    }

    /** Before the new rows are measured. Otherwise the list would follow its first visible row to the new place. */
    fun update(next: List<String>, pending: Set<String>) {
        if (next !== keys) {
            val first = list.firstVisibleItemIndex
            val id = keys.getOrNull(first)
            if (id in acted && next.getOrNull(first) != id) {
                // The next row takes the place that the changed one has left.
                val below = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index > first && it.key != id }
                val index = below?.let { next.indexOf(it.key) }?.takeIf { it >= 0 } ?: first
                list.requestScrollToItem(index, list.firstVisibleItemScrollOffset)
            }
            keys = next
        }
        acted.retainAll(pending)
    }

    /** Once the last change is confirmed, the focus goes to where the user goes on. A refused one leaves its row in place. */
    suspend fun settle(pending: Set<String>) {
        val done = step?.takeIf { it.id !in pending } ?: return
        val index = keys.indexOf(done.id)
        if (index < 0 || done.from < 0 || keys.getOrNull(index + 1) != done.after) {
            withFrameNanos {} // the rows get their new places
            val name = (if (done.back) done.id else done.next)?.takeIf { it in keys }
            returning = Returning(name, name.takeIf { done.back }) { returning = Returning() }
        }
        step = null // the effect that runs this starts anew, so it comes last
    }

    /** The row of the change that waits for its confirmation. */
    val awaited: Any? get() = step
}

@Composable
internal fun rememberBacklogPlace(board: Backlog, rows: BacklogRows, groups: List<BacklogGroup>, pending: Set<String>): BacklogPlace {
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val doubleTap = LocalViewConfiguration.current.doubleTapTimeoutMillis
    val place = remember(list, scope, doubleTap) { BacklogPlace(list, scope, doubleTap) }
    val keys = remember(board, rows, groups) { backlogKeys(board, rows, groups) }
    SideEffect { place.update(keys, pending) }
    LaunchedEffect(place, keys, pending, place.awaited) { place.settle(pending) }
    ReturnFocus(
        place.returning,
        list,
        place.focus,
        { it },
        above = { list.layoutInfo.visibleItemsInfo.find { it.key == TABS }?.size ?: 0 },
    ) { id -> keys.indexOf(id).takeIf { it >= 0 } }
    return place
}
