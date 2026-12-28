package com.ifyou.axonory.ui

import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/**
 * Back from a note or a folder continues at its row. Touch input without a screen reader shows no focus.
 * The place counts everything in the list, not only its rows. Above is the height of what covers the top of the list.
 */
@Composable
internal fun ReturnFocus(
    back: Returning,
    list: LazyListState,
    focus: FocusRequester,
    key: (String) -> Any,
    above: () -> Int = { 0 },
    place: (String) -> Int?,
) {
    val name = back.origin
    val input = LocalInputModeManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val reader = LocalContext.current.getSystemService(AccessibilityManager::class.java)
    LaunchedEffect(name) {
        val row = name?.let(place) ?: return@LaunchedEffect
        keyboard?.hide() // it may have come back with a key pressed in the editor
        if (reader?.isTouchExplorationEnabled == true) {
            delay(500) // TalkBack first settles on the changed screen and ignores a focus that comes earlier
            input.requestInputMode(InputMode.Keyboard)
        }
        val keys = input.inputMode == InputMode.Keyboard
        if (keys || name == back.revealed) {
            // A row outside the screen does not exist yet.
            val visible = snapshotFlow { list.layoutInfo.visibleItemsInfo }.first { it.isNotEmpty() }
            val top = above()
            if (visible.none { it.key == key(name) && (top == 0 || it.offset >= top) }) list.scrollToItem(row, -top)
            if (keys) {
                withFrameNanos {} // a row that is already on the screen gets the requester only now
                focus.requestFocus()
            }
        }
        back.done()
    }
}

/** The row that the user has come back from. Revealed is the file that they asked to see. */
@Immutable
internal data class Returning(val origin: String? = null, val revealed: String? = null, val done: () -> Unit = {})
