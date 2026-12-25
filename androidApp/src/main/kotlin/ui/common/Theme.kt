package com.ifyou.axonory.ui.common

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** The roles of docs/design, section 5. The window of the first frame repeats the surface in values/themes.xml. */
internal fun axonoryColors(dark: Boolean) = if (dark) scheme(darkColorScheme(),
    surface = Color(0xFF12141C), text = Color(0xFFEDEEF9), container = Color(0xFF1E212D), caption = Color(0xFFB8C0D3),
    accent = Color(0xFFAFC5FF), onAccent = Color(0xFF0A2665), inverse = Color(0xFF264BC6),
    chosen = Color(0xFF2C417A), onChosen = Color(0xFFAFC5FF),
    warning = Color(0xFFFFB794), onWarning = Color(0xFF48291F), notice = Color(0xFF48291F),
    line = Color(0xFF333745), border = Color(0xFF8890A3)
) else scheme(lightColorScheme(),
    surface = Color(0xFFFCFCFF), text = Color(0xFF191C25), container = Color(0xFFEFF2FA), caption = Color(0xFF545B6C),
    accent = Color(0xFF264BC6), onAccent = Color.White, inverse = Color(0xFFAFC5FF),
    chosen = Color(0xFFDCE4FF), onChosen = Color(0xFF264BC6),
    warning = Color(0xFF99401E), onWarning = Color.White, notice = Color(0xFFFFEBDF),
    line = Color(0xFFDFE3ED), border = Color(0xFF737B8E)
)

/** Every role that a component may take by itself, so that no colour of the default palette shows through. */
private fun scheme(
    base: ColorScheme, surface: Color, text: Color, container: Color, caption: Color, accent: Color, onAccent: Color, inverse: Color,
    chosen: Color, onChosen: Color, warning: Color, onWarning: Color, notice: Color, line: Color, border: Color
) = base.copy(
    primary = accent, onPrimary = onAccent, primaryContainer = chosen, onPrimaryContainer = onChosen, inversePrimary = inverse,
    secondary = caption, onSecondary = surface, secondaryContainer = chosen, onSecondaryContainer = onChosen,
    tertiary = accent, onTertiary = onAccent, tertiaryContainer = chosen, onTertiaryContainer = onChosen,
    background = surface, onBackground = text, surface = surface, onSurface = text, surfaceVariant = line, onSurfaceVariant = caption,
    surfaceTint = accent, inverseSurface = text, inverseOnSurface = surface,
    error = warning, onError = onWarning, errorContainer = notice, onErrorContainer = warning, outline = border, outlineVariant = line,
    surfaceBright = surface, surfaceDim = container, surfaceContainerLowest = surface, surfaceContainerLow = surface,
    surfaceContainer = container, surfaceContainerHigh = container, surfaceContainerHighest = container
)

private val base = Typography()
private val type = base.copy(
    headlineLarge = base.headlineLarge.copy(fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.Medium),
    headlineSmall = base.headlineSmall.copy(lineHeight = 30.sp),
    labelMedium = base.labelMedium.copy(fontSize = 13.sp, lineHeight = 18.sp)
)

@Composable
internal fun AxonoryTheme(content: @Composable () -> Unit) = MaterialTheme(axonoryColors(isSystemInDarkTheme()), typography = type, content = content)

/** The window reaches under the system bar at the bottom. What must stay in reach stands above it. */
@Composable
internal fun Modifier.aboveBar() = windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))

/** The end of a list that runs under the system bar. */
internal fun LazyListScope.end() = item(key = "/end") { Spacer(Modifier.aboveBar()) }
