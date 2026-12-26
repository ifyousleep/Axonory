package com.ifyou.axonory.ui

import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/** Back from a note or a folder continues at its row. Touch input without a screen reader shows no focus. */
@Composable
internal fun ReturnFocus(editor: Editor, list: LazyListState, focus: FocusRequester) =
    ReturnFocus(editor, list, focus, { name -> "/$name" }) { name ->
        // The title and the folder come before the files.
        editor.session.files.indexOfFirst { it.name == name }.takeIf { it >= 0 }?.plus(2)
    }

/** The place counts everything in the list, not only its rows. */
@Composable
internal fun ReturnFocus(editor: Editor, list: LazyListState, focus: FocusRequester, key: (String) -> Any, place: (String) -> Int?) {
    val name = editor.session.origin.takeIf { editor.notes.document == null }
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
        if (keys || name == editor.session.revealed) {
            // A row outside the screen does not exist yet.
            val visible = snapshotFlow { list.layoutInfo.visibleItemsInfo }.first { it.isNotEmpty() }
            if (visible.none { it.key == key(name) }) list.scrollToItem(row)
            if (keys) focus.requestFocus()
        }
        editor.navigator.returned()
    }
}
