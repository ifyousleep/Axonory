package com.ifyou.axonory.designsystem

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The semantic roles of docs/design/design-system in the names of Material 3:
 * ground is surface, card is surfaceContainerLow, raised is surfaceContainerHigh, quiet is onSurfaceVariant,
 * line is outlineVariant, selection is secondaryContainer and danger is error. Attention and the tints of projects lie in Tokens.kt.
 * ThemeTest checks the contrast.
 */
private val DarkColorScheme = ColorScheme(
    primary = Color(0xFFAFC5FF),
    onPrimary = Color(0xFF0A235E),
    primaryContainer = Color(0xFF253A70),
    onPrimaryContainer = Color(0xFFDCE5FF),
    inversePrimary = Color(0xFF2447C4),
    secondary = Color(0xFFB2BBD0),
    onSecondary = Color(0xFF192030),
    secondaryContainer = Color(0xFF253A70),
    onSecondaryContainer = Color(0xFFDCE5FF),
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
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF5A1B18),
    onErrorContainer = Color(0xFFFFDAD6),
    outline = Color(0xFF828BA0),
    outlineVariant = Color(0xFF333A4C),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF333A4C),
    surfaceDim = Color(0xFF0B0D12),
    surfaceContainerLowest = Color(0xFF0B0D12),
    surfaceContainerLow = Color(0xFF1B1F2A),
    surfaceContainer = Color(0xFF222735),
    surfaceContainerHigh = Color(0xFF2A3041),
    surfaceContainerHighest = Color(0xFF333A4C),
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
)

private val LightColorScheme = ColorScheme(
    primary = Color(0xFF2447C4),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDCE5FF),
    onPrimaryContainer = Color(0xFF122C82),
    inversePrimary = Color(0xFFADC4FF),
    secondary = Color(0xFF4E5668),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDCE5FF),
    onSecondaryContainer = Color(0xFF122C82),
    tertiary = Color(0xFF1E6B62),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFCFF2ED),
    onTertiaryContainer = Color(0xFF083933),
    background = Color(0xFFF3F5FA),
    onBackground = Color(0xFF161923),
    surface = Color(0xFFF3F5FA),
    onSurface = Color(0xFF161923),
    surfaceVariant = Color(0xFFE6EAF4),
    onSurfaceVariant = Color(0xFF4E5668),
    surfaceTint = Color(0xFF2447C4),
    inverseSurface = Color(0xFF1F2432),
    inverseOnSurface = Color(0xFFF1F3FA),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFBE3E1),
    onErrorContainer = Color(0xFF7A1A14),
    outline = Color(0xFF6E778B),
    outlineVariant = Color(0xFFDFE3EE),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFDCE1EC),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFEDF0F7),
    surfaceContainerHigh = Color(0xFFE6EAF4),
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

public fun axonoryColors(dark: Boolean): ColorScheme = if (dark) DarkColorScheme else LightColorScheme

/** Wide bold Roboto Flex with Latin and Cyrillic letters. Other letters come from the system. */
internal val HeadingFont = FontFamily(Font(R.font.heading, FontWeight.Bold))

private val defaultType = Typography()
public val AxonoryTypography: Typography = defaultType.copy(
    headlineLarge = defaultType.headlineLarge.copy(
        fontFamily = HeadingFont,
        fontSize = 32.sp,
        lineHeight = 40.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.sp,
    ),
    headlineMedium = defaultType.headlineMedium.copy(
        fontFamily = HeadingFont,
        fontSize = 24.sp,
        lineHeight = 32.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.sp,
    ),
    headlineSmall = defaultType.headlineSmall.copy(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Medium),
    titleLarge = defaultType.titleLarge.copy(
        fontSize = 20.sp,
        lineHeight = 26.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.2).sp,
    ),
    titleMedium = defaultType.titleMedium.copy(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.sp),
    titleSmall = defaultType.titleSmall.copy(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    bodyLarge = defaultType.bodyLarge.copy(fontSize = 16.sp, lineHeight = 24.sp, letterSpacing = 0.1.sp),
    bodyMedium = defaultType.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.1.sp),
    bodySmall = defaultType.bodySmall.copy(fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 0.1.sp),
    labelLarge = defaultType.labelLarge.copy(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.1.sp),
    labelMedium = defaultType.labelMedium.copy(
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.2.sp,
    ),
    labelSmall = defaultType.labelSmall.copy(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.3.sp),
)

/** Joints inside a block, badges, fields and messages, cards, sheets. */
public val AxonoryShapes: Shapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/** The plate of an icon or a letter is too small for the corner of a field, which would make it a circle. */
internal val PlateShape = RoundedCornerShape(14.dp)

public val LocalEditorFontSize: ProvidableCompositionLocal<TextUnit> = compositionLocalOf { 17.sp }

@Composable
public fun AxonoryTheme(darkTheme: Boolean = isSystemInDarkTheme(), dynamicColor: Boolean = false, content: @Composable () -> Unit) {
    val dynamic = dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val colors = if (dynamic) {
        val context = LocalContext.current
        if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        axonoryColors(darkTheme)
    }
    CompositionLocalProvider(
        LocalAttention provides axonoryAttention(darkTheme),
        LocalMainAction provides if (dynamic) MainAction(colors.primary, colors.onPrimary) else axonoryMainAction(darkTheme),
        LocalProjectTints provides axonoryProjectTints(darkTheme),
    ) {
        MaterialExpressiveTheme(
            colorScheme = colors,
            motionScheme = MotionScheme.expressive(),
            typography = AxonoryTypography,
            shapes = AxonoryShapes,
            content = content,
        )
    }
}

/** The window reaches under the system bar at the bottom. What must stay in reach stands above it. */
@Composable
public fun Modifier.aboveBar(): Modifier = windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))

/** The end of a list that runs under the system bar. */
public fun LazyListScope.end(): Unit = item(key = "/end") { Spacer(Modifier.aboveBar()) }
