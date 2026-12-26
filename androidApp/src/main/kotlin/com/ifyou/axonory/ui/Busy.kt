package com.ifyou.axonory.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.delay

private const val BUSY_DELAY_MS = 180L
private const val BUSY_FADE_MS = 150

/** Debounced busy state so brief operations do not dim chrome or trigger root recompositions. */
internal val LocalVisualBusy = compositionLocalOf { false }

@Composable
internal fun BusyProvider(editor: Editor, content: @Composable () -> Unit) {
    val busy = editor.busy && !editor.notes.saving
    var visualBusy by remember { mutableStateOf(false) }
    LaunchedEffect(busy) {
        if (busy) {
            delay(BUSY_DELAY_MS)
            visualBusy = true
        } else {
            visualBusy = false
        }
    }
    CompositionLocalProvider(LocalVisualBusy provides visualBusy, content = content)
}

@Composable
internal fun BusyIndicatorOverlay(modifier: Modifier = Modifier) {
    val visible = LocalVisualBusy.current
    val alphaState = animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(BUSY_FADE_MS),
        label = "busy",
    )
    val showIndicator by remember(alphaState) { derivedStateOf { alphaState.value > 0f } }
    if (visible || showIndicator) {
        LinearProgressIndicator(
            modifier = modifier.fillMaxWidth().graphicsLayer { alpha = alphaState.value },
        )
    }
}
