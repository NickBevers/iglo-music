package com.nickbevers.iglomusic.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.ui.NativeStyle

@Immutable
data class IgloColors(
    val ember: Color,
    val sheet: Color,
    val card: Color,
    val raised: Color,
    val raisedHover: Color,
    val outline: Color,
    val outlineVariant: Color,
    val mark: Color,
    val markTile: Color,
)

val LocalIgloColors = staticCompositionLocalOf<IgloColors> { error("IgloTheme is required") }

object IgloSpacing {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 24.dp
    val section = 32.dp
    val pageMargin = 20.dp
}

object IgloRadii {
    val sm = 8.dp
    val normal = 12.dp
    val md = 16.dp
    val lg = 20.dp
    val xl = 24.dp
    val xxl = 28.dp
    val full = RoundedCornerShape(percent = 50)
}

private val igloShapes = Shapes(
    extraSmall = RoundedCornerShape(IgloRadii.sm),
    small = RoundedCornerShape(IgloRadii.normal),
    medium = RoundedCornerShape(IgloRadii.md),
    large = RoundedCornerShape(IgloRadii.xl),
    extraLarge = RoundedCornerShape(IgloRadii.xxl),
)

private val darkNative = NativeStyle(dark = true)
private val lightNative = NativeStyle(dark = false)

private val darkIgloColors = IgloColors(
    ember = Color(darkNative.ember),
    sheet = Color(darkNative.surfaceLow),
    card = Color(darkNative.surface),
    raised = Color(darkNative.dialog),
    raisedHover = Color(0xFF2A3835),
    outline = Color(darkNative.outline),
    outlineVariant = Color(0xFF2A3835),
    mark = Color(darkNative.mark),
    markTile = Color(darkNative.markTile),
)

private val lightIgloColors = IgloColors(
    ember = Color(lightNative.ember),
    sheet = Color.White,
    card = Color.White,
    raised = Color.White,
    raisedHover = Color(lightNative.surfaceLow),
    outline = Color(lightNative.outline),
    outlineVariant = Color(0xFFCBD5D1),
    mark = Color(lightNative.mark),
    markTile = Color(lightNative.markTile),
)

private val darkScheme = darkColorScheme(
    primary = Color(darkNative.accent),
    onPrimary = Color(0xFF0B3B28),
    primaryContainer = Color(lightNative.accent),
    onPrimaryContainer = Color(darkNative.foreground),
    secondary = Color(darkNative.muted),
    onSecondary = Color(darkNative.background),
    secondaryContainer = darkIgloColors.raised,
    onSecondaryContainer = Color(darkNative.foreground),
    tertiary = Color(darkNative.accent),
    onTertiary = Color(0xFF0B3B28),
    tertiaryContainer = darkIgloColors.raised,
    onTertiaryContainer = Color(darkNative.foreground),
    background = Color(darkNative.background),
    onBackground = Color(darkNative.foreground),
    surface = darkIgloColors.card,
    onSurface = Color(darkNative.foreground),
    surfaceVariant = darkIgloColors.raised,
    onSurfaceVariant = Color(darkNative.muted),
    surfaceContainerLowest = Color(darkNative.background),
    surfaceContainerLow = darkIgloColors.sheet,
    surfaceContainer = darkIgloColors.card,
    surfaceContainerHigh = darkIgloColors.raised,
    surfaceContainerHighest = darkIgloColors.raisedHover,
    surfaceBright = darkIgloColors.raisedHover,
    surfaceDim = Color(darkNative.background),
    inverseSurface = Color(lightNative.background),
    inverseOnSurface = Color(lightNative.foreground),
    inversePrimary = Color(lightNative.accent),
    outline = darkIgloColors.outline,
    outlineVariant = darkIgloColors.outlineVariant,
    error = Color(darkNative.danger),
    onError = Color(0xFF561E19),
    errorContainer = Color(0xFF561E19),
    onErrorContainer = Color(darkNative.danger),
    scrim = Color.Black,
)

private val lightScheme = lightColorScheme(
    primary = Color(lightNative.accent),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD6F2E4),
    onPrimaryContainer = Color(0xFF0B3B28),
    secondary = Color(lightNative.muted),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE3EFE9),
    onSecondaryContainer = Color(lightNative.foreground),
    tertiary = Color(lightNative.accent),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFE3EFE9),
    onTertiaryContainer = Color(lightNative.foreground),
    background = Color(0xFFE3ECE8),
    onBackground = Color(lightNative.foreground),
    surface = lightIgloColors.card,
    onSurface = Color(lightNative.foreground),
    surfaceVariant = Color(lightNative.surface),
    onSurfaceVariant = Color(lightNative.muted),
    surfaceContainerLowest = lightIgloColors.sheet,
    surfaceContainerLow = Color(lightNative.background),
    surfaceContainer = lightIgloColors.raisedHover,
    surfaceContainerHigh = Color(lightNative.surface),
    surfaceContainerHighest = Color(0xFFE3ECE8),
    surfaceBright = Color.White,
    surfaceDim = Color(0xFFE3ECE8),
    inverseSurface = darkIgloColors.card,
    inverseOnSurface = Color(darkNative.foreground),
    inversePrimary = Color(darkNative.accent),
    outline = lightIgloColors.outline,
    outlineVariant = lightIgloColors.outlineVariant,
    error = Color(lightNative.danger),
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF561E19),
    scrim = Color(0xFF101716),
)

@Composable
fun IgloTheme(dark: Boolean, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalIgloColors provides if (dark) darkIgloColors else lightIgloColors) {
        MaterialTheme(
            colorScheme = if (dark) darkScheme else lightScheme,
            typography = igloTypography,
            shapes = igloShapes,
            content = content,
        )
    }
}
