package com.ifyou.axonory.ui.common

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeTest {
    private fun contrast(a: Color, b: Color): Float {
        val (dark, light) = listOf(a.luminance(), b.luminance()).sorted()
        return (light + 0.05f) / (dark + 0.05f)
    }

    @Test fun textIsReadableInBothThemes() {
        for (dark in listOf(false, true)) with(axonoryColors(dark)) {
            val pairs = mapOf("text" to (onSurface to surface), "caption" to (onSurfaceVariant to surface), "caption on a bar" to (onSurfaceVariant to surfaceContainer),
                "accent" to (primary to surface), "button" to (onPrimary to primary), "chosen" to (onSecondaryContainer to secondaryContainer),
                "warning" to (error to surface), "warning button" to (onError to error), "notice" to (onErrorContainer to errorContainer),
                "snackbar" to (inverseOnSurface to inverseSurface), "its action" to (inversePrimary to inverseSurface))
            for ((name, pair) in pairs) assertTrue("$name, dark $dark: ${contrast(pair.first, pair.second)}", contrast(pair.first, pair.second) >= 4.5f)
            assertTrue(contrast(outline, surface) >= 3f)
        }
    }
}
