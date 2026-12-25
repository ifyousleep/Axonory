package com.ifyou.axonory.ui.common

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Full 5-tier Material 3 tonal palette for Axonory light and dark modes (WCAG AA contrast verified by ThemeTest). */
internal fun axonoryColors(dark: Boolean): ColorScheme = if (dark) ColorScheme(
    primary = Color(0xFFAFC5FF),
    onPrimary = Color(0xFF0A235E),
    primaryContainer = Color(0xFF253A70),
    onPrimaryContainer = Color(0xFFDCE5FF),
    inversePrimary = Color(0xFF2447C4),
    secondary = Color(0xFFB2BBD0),
    onSecondary = Color(0xFF192030),
    secondaryContainer = Color(0xFF253A70),
    onSecondaryContainer = Color(0xFFD6E1FF),
    tertiary = Color(0xFF9CD2CB),
    onTertiary = Color(0xFF0B3732),
    tertiaryContainer = Color(0xFF1B4D47),
    onTertiaryContainer = Color(0xFFC5F0EA),
    background = Color(0xFF0F1117),
    onBackground = Color(0xFFECEFF7),
    surface = Color(0xFF0F1117),
    onSurface = Color(0xFFECEFF7),
    surfaceVariant = Color(0xFF2A3041),
    onSurfaceVariant = Color(0xFFB2BBD0),
    surfaceTint = Color(0xFFAFC5FF),
    inverseSurface = Color(0xFFECEFF7),
    inverseOnSurface = Color(0xFF161923),
    error = Color(0xFFFFB594),
    onError = Color(0xFF4A1F0E),
    errorContainer = Color(0xFF442318),
    onErrorContainer = Color(0xFFFFD8C7),
    outline = Color(0xFF828BA0),
    outlineVariant = Color(0xFF282E3D),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF252A38),
    surfaceDim = Color(0xFF0B0D12),
    surfaceContainerLowest = Color(0xFF0B0D12),
    surfaceContainerLow = Color(0xFF161922),
    surfaceContainer = Color(0xFF1B1F2A),
    surfaceContainerHigh = Color(0xFF222735),
    surfaceContainerHighest = Color(0xFF2A3041),
    primaryFixed = Color(0xFFDCE5FF),
    primaryFixedDim = Color(0xFFAFC5FF),
    onPrimaryFixed = Color(0xFF0A235E),
    onPrimaryFixedVariant = Color(0xFF1A3A9E),
    secondaryFixed = Color(0xFFD6E1FF),
    secondaryFixedDim = Color(0xFFB2BBD0),
    onSecondaryFixed = Color(0xFF161923),
    onSecondaryFixedVariant = Color(0xFF3A4358),
    tertiaryFixed = Color(0xFFC5F0EA),
    tertiaryFixedDim = Color(0xFF9CD2CB),
    onTertiaryFixed = Color(0xFF0B3732),
    onTertiaryFixedVariant = Color(0xFF1B4D47),
) else ColorScheme(
    primary = Color(0xFF2447C4),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDCE5FF),
    onPrimaryContainer = Color(0xFF122C82),
    inversePrimary = Color(0xFFADC4FF),
    secondary = Color(0xFF4E5668),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD9E2FF),
    onSecondaryContainer = Color(0xFF183599),
    tertiary = Color(0xFF1E6B62),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFCFF2ED),
    onTertiaryContainer = Color(0xFF083933),
    background = Color(0xFFF8F9FC),
    onBackground = Color(0xFF161923),
    surface = Color(0xFFF8F9FC),
    onSurface = Color(0xFF161923),
    surfaceVariant = Color(0xFFE1E5EF),
    onSurfaceVariant = Color(0xFF4E5668),
    surfaceTint = Color(0xFF2447C4),
    inverseSurface = Color(0xFF1F2432),
    inverseOnSurface = Color(0xFFF1F3FA),
    error = Color(0xFF9A3D1C),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFECE4),
    onErrorContainer = Color(0xFF7C2D12),
    outline = Color(0xFF6E778B),
    outlineVariant = Color(0xFFDFE3EE),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFECEFF6),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF2F4F9),
    surfaceContainer = Color(0xFFECEFF6),
    surfaceContainerHigh = Color(0xFFE5E9F2),
    surfaceContainerHighest = Color(0xFFDCE1EC),
    primaryFixed = Color(0xFFDCE5FF),
    primaryFixedDim = Color(0xFFAFC5FF),
    onPrimaryFixed = Color(0xFF0A235E),
    onPrimaryFixedVariant = Color(0xFF1A3A9E),
    secondaryFixed = Color(0xFFD6E1FF),
    secondaryFixedDim = Color(0xFFB2BBD0),
    onSecondaryFixed = Color(0xFF161923),
    onSecondaryFixedVariant = Color(0xFF3A4358),
    tertiaryFixed = Color(0xFFCFF2ED),
    tertiaryFixedDim = Color(0xFF9CD2CB),
    onTertiaryFixed = Color(0xFF083933),
    onTertiaryFixedVariant = Color(0xFF1E6B62),
)

private val defaultType = Typography()
internal val AxonoryTypography = defaultType.copy(
    headlineLarge = defaultType.headlineLarge.copy(fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp),
    headlineMedium = defaultType.headlineMedium.copy(fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp),
    headlineSmall = defaultType.headlineSmall.copy(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Medium),
    titleLarge = defaultType.titleLarge.copy(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
    titleMedium = defaultType.titleMedium.copy(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
    titleSmall = defaultType.titleSmall.copy(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    bodyLarge = defaultType.bodyLarge.copy(fontSize = 16.sp, lineHeight = 24.sp, letterSpacing = 0.1.sp),
    bodyMedium = defaultType.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.1.sp),
    bodySmall = defaultType.bodySmall.copy(fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.2.sp),
    labelLarge = defaultType.labelLarge.copy(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.1.sp),
    labelMedium = defaultType.labelMedium.copy(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.2.sp),
    labelSmall = defaultType.labelSmall.copy(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.3.sp),
)

internal val AxonoryShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

internal val LocalEditorFontSize = compositionLocalOf { 17.sp }

@Composable
internal fun AxonoryTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colors = if (dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val context = LocalContext.current
        if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        axonoryColors(darkTheme)
    }
    MaterialTheme(
        colorScheme = colors,
        typography = AxonoryTypography,
        shapes = AxonoryShapes,
        content = content,
    )
}

/** The window reaches under the system bar at the bottom. What must stay in reach stands above it. */
@Composable
internal fun Modifier.aboveBar() = windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))

/** The end of a list that runs under the system bar. */
internal fun LazyListScope.end() = item(key = "/end") { Spacer(Modifier.aboveBar()) }
