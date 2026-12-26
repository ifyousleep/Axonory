package com.ifyou.axonory.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

private class Kept<T : Any> {
    var value: T? = null
}

/**
 * A page is still on the screen for a moment after the window has left it, and by then its state is gone.
 * Until it disappears it shows the last state that it had. Null means that the page has none any more.
 */
@Composable
internal fun <T : Any> Lasting(state: T?, page: @Composable (state: T, live: Boolean) -> Unit) {
    val kept = remember { Kept<T>() }
    if (state != null) kept.value = state
    kept.value?.let { page(it, state != null) }
}
