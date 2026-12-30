package com.ifyou.axonory.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback

/**
 * A short pulse once a thought is written down, once it is filed, and once a task is closed.
 * It follows the confirmation of that very step, so a refused one stays still whatever the lists show.
 */
@Composable
internal fun Pulses(editor: Editor) {
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(editor, haptic) {
        editor.session.felt.collect { haptic.performHapticFeedback(HapticFeedbackType.Confirm) }
    }
}
