package com.ifyou.axonory.designsystem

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
        for (dark in listOf(false, true)) {
            with(axonoryColors(dark)) {
                val pairs = mapOf(
                    "text" to (onSurface to surface),
                    "caption" to (onSurfaceVariant to surface),
                    "caption on a bar" to (onSurfaceVariant to surfaceContainer),
                    "accent" to (primary to surface),
                    "button" to (onPrimary to primary),
                    "chosen" to (onSecondaryContainer to secondaryContainer),
                    "warning" to (error to surface),
                    "warning button" to (onError to error),
                    "notice" to (onErrorContainer to errorContainer),
                    "snackbar" to (inverseOnSurface to inverseSurface),
                    "its action" to (inversePrimary to inverseSurface),
                )
                for ((name, pair) in pairs) {
                    assertTrue("$name, dark $dark: ${contrast(pair.first, pair.second)}", contrast(pair.first, pair.second) >= 4.5f)
                }
                assertTrue(contrast(outline, surface) >= 3f)
            }
        }
    }

    /** The letter tells projects apart, and the tint only helps. */
    @Test fun lettersOfProjectsAreReadable() {
        for (dark in listOf(false, true)) {
            for (tone in ProjectTone.entries) {
                val tint = axonoryProjectTint(tone, dark)
                val value = contrast(tint.onContainer, tint.container)
                assertTrue("tone $tone, dark $dark: $value", value >= 4.5f)
            }
        }
    }

    /** The dot carries a number and an icon. It stands on its own plate in both themes. */
    @Test fun impulseIsReadableOnItsPlate() {
        with(AxonoryImpulse) {
            assertTrue("dot on plate: ${contrast(dot, plate)}", contrast(dot, plate) >= 4.5f)
            assertTrue("plate on a light card", contrast(plate, axonoryColors(false).surfaceContainerLow) >= 3f)
            // In the dark the plate sinks into the card, and the dot is what is seen.
            assertTrue("dot on a dark card", contrast(dot, axonoryColors(true).surfaceContainerLow) >= 3f)
        }
    }

    /** The same white on blue in both themes, and the button is seen on the ground and on a card. */
    @Test fun mainActionStandsOut() {
        for (dark in listOf(false, true)) {
            val action = axonoryMainAction(dark)
            assertTrue("words, dark $dark", contrast(action.content, action.container) >= 4.5f)
            assertTrue("on ground, dark $dark", contrast(action.container, axonoryColors(dark).surface) >= 3f)
            assertTrue("on card, dark $dark", contrast(action.container, axonoryColors(dark).surfaceContainerLow) >= 3f)
        }
    }

    /** What lies over a page is a step lighter in the dark, and signs and words must be seen there too. */
    @Test fun rowsOfSheetsAreReadableInTheDark() {
        val attention = axonoryAttention(true)
        with(axonoryColors(true)) {
            for (color in listOf(onSurface, onSurfaceVariant, primary, error, attention.color)) {
                assertTrue("$color", contrast(color, surfaceContainerHigh) >= 4.5f)
            }
            assertTrue("glyph", contrast(outline, surfaceContainerHigh) >= 3f)
        }
        for (dark in listOf(false, true)) {
            with(axonoryAttention(dark)) { assertTrue("P0, dark $dark", contrast(onStrong, strong) >= 4.5f) }
        }
    }

    /** Rows and cards lie above the ground, and a tone lies on both. */
    @Test fun rolesAreReadableWhereTheyAreUsed() {
        for (dark in listOf(false, true)) {
            val attention = axonoryAttention(dark)
            with(axonoryColors(dark)) {
                val text = mapOf(
                    "row" to (onSurface to surfaceContainerLow),
                    "caption of a row" to (onSurfaceVariant to surfaceContainerLow),
                    "badge" to (onSurfaceVariant to surfaceContainerHigh),
                    "caption of a chosen row" to (onSurfaceVariant to secondaryContainer),
                    "blocked" to (attention.color to surfaceContainerLow),
                    "attention" to (attention.onContainer to attention.container),
                    "attention on ground" to (attention.color to surface),
                    "danger" to (error to surfaceContainerLow),
                    "active" to (primary to surfaceContainerLow),
                    "medium" to (onPrimaryContainer to primaryContainer),
                    "link on card" to (primary to surfaceContainerLow),
                    "link on raised" to (primary to surfaceContainerHigh),
                    "code on raised" to (onSurface to surfaceContainerHigh),
                )
                for ((name, pair) in text) {
                    assertTrue("$name, dark $dark: ${contrast(pair.first, pair.second)}", contrast(pair.first, pair.second) >= 4.5f)
                }
                val glyphs = mapOf(
                    "open" to outline,
                    "blocked" to attention.color,
                    "done" to onSurfaceVariant,
                    "check outline on card" to outline,
                )
                for ((name, color) in glyphs) assertTrue("$name, dark $dark", contrast(color, surfaceContainerLow) >= 3f)
                assertTrue("progress track, dark $dark", contrast(primary, surfaceContainerHighest) >= 3f)
                assertTrue("sign of attention, dark $dark", contrast(attention.color, attention.container) >= 3f)
            }
        }
    }
}
