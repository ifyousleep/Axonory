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

/** The warm dot of the mark and the blue under it: a thought on its way. The [dot] is only ever drawn on the [plate]. */
@Immutable
public data class Impulse(val dot: Color, val plate: Color)

/** On anything light the dot would be lost, and next to amber it would look like attention. So the pair is one and never changes. */
public val AxonoryImpulse: Impulse = Impulse(dot = Color(0xFFFFB98A), plate = Color(0xFF2447C4))

/** The same in both themes and under Material You, like the mark itself. */
public val MaterialTheme.impulse: Impulse get() = AxonoryImpulse

/** Fixed order of project plate tones. Amber is left out, as it means attention. */
public enum class ProjectTone { TEAL, PLUM, SKY, ROSE }

/** The plate of a project and the letter on it. */
@Immutable
public data class ProjectTint(val container: Color, val onContainer: Color)

/** Returns the tint pair for [tone] in light or dark theme. */
public fun axonoryProjectTint(tone: ProjectTone, dark: Boolean): ProjectTint = when (tone) {
    ProjectTone.TEAL -> if (dark) {
        ProjectTint(Color(0xFF1B4D47), Color(0xFFC5F0EA))
    } else {
        ProjectTint(Color(0xFFCFF2ED), Color(0xFF083933))
    }

    ProjectTone.PLUM -> if (dark) {
        ProjectTint(Color(0xFF4A2A50), Color(0xFFF3DEF5))
    } else {
        ProjectTint(Color(0xFFF3DEF5), Color(0xFF5A1F63))
    }

    ProjectTone.SKY -> if (dark) {
        ProjectTint(Color(0xFF12405A), Color(0xFFCFEBFA))
    } else {
        ProjectTint(Color(0xFFD3EEFA), Color(0xFF0B4560))
    }

    ProjectTone.ROSE -> if (dark) {
        ProjectTint(Color(0xFF5C2434), Color(0xFFFFDDE3))
    } else {
        ProjectTint(Color(0xFFFFDDE3), Color(0xFF7A1733))
    }
}

/** Teal, plum, sky, rose. */
public fun axonoryProjectTints(dark: Boolean): Map<ProjectTone, ProjectTint> =
    ProjectTone.entries.associateWith { axonoryProjectTint(it, dark) }

internal val LocalProjectTints = staticCompositionLocalOf { axonoryProjectTints(false) }

/** They stay under Material You too, so that a project is known by the same tint. */
public val MaterialTheme.projectTints: Map<ProjectTone, ProjectTint>
    @Composable @ReadOnlyComposable
    get() = LocalProjectTints.current

/** Distances. A value of its own needs a reason next to it. */
public object Space {
    /** Between the rows of one block. */
    public val joint: Dp = 3.dp
    public val xs: Dp = 4.dp
    public val s: Dp = 8.dp
    public val m: Dp = 12.dp
    public val l: Dp = 16.dp
    public val xl: Dp = 24.dp
    public val xxl: Dp = 32.dp
}

/** The name of a project at the head of its page. A task has a sentence for a title, which stays in the letters of the system. */
public val Typography.project: TextStyle get() = headlineMedium.copy(fontFamily = HeadingFont, fontSize = 28.sp, letterSpacing = 0.sp)

/** The name of a screen in its bar. */
public val Typography.bar: TextStyle get() = titleLarge.copy(fontFamily = HeadingFont, letterSpacing = 0.sp)

/** The text of a note or a thought, longer than a row of a list. */
public val Typography.reading: TextStyle get() = bodyLarge.copy(fontSize = 17.sp, lineHeight = 27.sp)

/** Code and YAML inside a text. */
public val Typography.code: TextStyle get() = bodyMedium.copy(fontSize = 15.sp, lineHeight = 24.sp, fontFamily = FontFamily.Monospace)

/** The path of a file next to other captions. */
public val Typography.path: TextStyle get() = bodySmall.copy(fontFamily = FontFamily.Monospace)
