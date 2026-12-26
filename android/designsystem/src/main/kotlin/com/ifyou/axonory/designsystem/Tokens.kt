package com.ifyou.axonory.designsystem

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** P1, a blocked task, a draft, a conflict: something to look at that has not failed. Failures and lasting deletion are error. */
@Immutable
public data class Attention(val color: Color, val container: Color, val onContainer: Color)

public fun axonoryAttention(dark: Boolean): Attention = if (dark) {
    Attention(Color(0xFFF5BF6B), Color(0xFF42300E), Color(0xFFFFDDA8))
} else {
    Attention(Color(0xFF8A5300), Color(0xFFFFEED0), Color(0xFF6B4000))
}

internal val LocalAttention = staticCompositionLocalOf { axonoryAttention(false) }

/** Material has no such role. It keeps its colour under Material You, as its meaning must not change with a wallpaper. */
public val MaterialTheme.attention: Attention
    @Composable @ReadOnlyComposable
    get() = LocalAttention.current

/** Distances. A value of its own needs a reason next to it. */
public object Space {
    /** Between the rows of one block. */
    public val joint: Dp = 2.dp
    public val xs: Dp = 4.dp
    public val s: Dp = 8.dp
    public val m: Dp = 12.dp
    public val l: Dp = 16.dp
    public val xl: Dp = 24.dp
    public val xxl: Dp = 32.dp
}

/** The text of a note or a thought, longer than a row of a list. */
public val Typography.reading: TextStyle get() = bodyLarge.copy(fontSize = 17.sp, lineHeight = 27.sp)

/** Code and YAML inside a text. */
public val Typography.code: TextStyle get() = bodyMedium.copy(fontSize = 15.sp, lineHeight = 24.sp, fontFamily = FontFamily.Monospace)

/** The path of a file next to other captions. */
public val Typography.path: TextStyle get() = bodySmall.copy(fontFamily = FontFamily.Monospace)
