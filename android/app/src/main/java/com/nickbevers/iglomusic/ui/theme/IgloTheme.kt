package com.nickbevers.iglomusic.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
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

private class Palette(dark: Boolean) {
    val background = if (dark) Color(0xFF0E1514) else Color(0xFFF6F8F7)
    val foreground = if (dark) Color(0xFFEEF4F1) else Color(0xFF101716)
    val muted = if (dark) Color(0xFFA5B5AF) else Color(0xFF43524D)
    val accent = if (dark) Color(0xFF9BE0BF) else Color(0xFF1F6B4E)
    val surfaceLow = if (dark) Color(0xFF131C1B) else Color(0xFFEEF5F3)
    val surface = if (dark) Color(0xFF172120) else Color(0xFFE8EFED)
    val danger = if (dark) Color(0xFFFFB4AB) else Color(0xFFBA1A1A)
    val outline = if (dark) Color(0xFF7A8A84) else Color(0xFF6E7D78)
    val dialog = if (dark) Color(0xFF202D2B) else Color.White
    val ember = if (dark) Color(0xFFE06D3B) else Color(0xFFC4541F)
    val markTile = if (dark) surface else Color(0xFF101716)
    val mark = Color(0xFF9BE0BF)
}

private val darkPalette = Palette(dark = true)
private val lightPalette = Palette(dark = false)

private val darkIgloColors = IgloColors(
    ember = darkPalette.ember,
    sheet = darkPalette.surfaceLow,
    card = darkPalette.surface,
    raised = darkPalette.dialog,
    raisedHover = Color(0xFF2A3835),
    outline = darkPalette.outline,
    outlineVariant = Color(0xFF2A3835),
    mark = darkPalette.mark,
    markTile = darkPalette.markTile,
)

private val lightIgloColors = IgloColors(
    ember = lightPalette.ember,
    sheet = Color.White,
    card = Color.White,
    raised = Color.White,
    raisedHover = lightPalette.surfaceLow,
    outline = lightPalette.outline,
    outlineVariant = Color(0xFFCBD5D1),
    mark = lightPalette.mark,
    markTile = lightPalette.markTile,
)

private val darkScheme = darkColorScheme(
    primary = darkPalette.accent,
    onPrimary = Color(0xFF0B3B28),
    primaryContainer = lightPalette.accent,
    onPrimaryContainer = darkPalette.foreground,
    secondary = darkPalette.muted,
    onSecondary = darkPalette.background,
    secondaryContainer = darkIgloColors.raised,
    onSecondaryContainer = darkPalette.foreground,
    tertiary = darkPalette.accent,
    onTertiary = Color(0xFF0B3B28),
    tertiaryContainer = darkIgloColors.raised,
    onTertiaryContainer = darkPalette.foreground,
    background = darkPalette.background,
    onBackground = darkPalette.foreground,
    surface = darkIgloColors.card,
    onSurface = darkPalette.foreground,
    surfaceVariant = darkIgloColors.raised,
    onSurfaceVariant = darkPalette.muted,
    surfaceContainerLowest = darkPalette.background,
    surfaceContainerLow = darkIgloColors.sheet,
    surfaceContainer = darkIgloColors.card,
    surfaceContainerHigh = darkIgloColors.raised,
    surfaceContainerHighest = darkIgloColors.raisedHover,
    surfaceBright = darkIgloColors.raisedHover,
    surfaceDim = darkPalette.background,
    inverseSurface = lightPalette.background,
    inverseOnSurface = lightPalette.foreground,
    inversePrimary = lightPalette.accent,
    outline = darkIgloColors.outline,
    outlineVariant = darkIgloColors.outlineVariant,
    error = darkPalette.danger,
    onError = Color(0xFF561E19),
    errorContainer = Color(0xFF561E19),
    onErrorContainer = darkPalette.danger,
    scrim = Color.Black,
)

private val lightScheme = lightColorScheme(
    primary = lightPalette.accent,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD6F2E4),
    onPrimaryContainer = Color(0xFF0B3B28),
    secondary = lightPalette.muted,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE3EFE9),
    onSecondaryContainer = lightPalette.foreground,
    tertiary = lightPalette.accent,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFE3EFE9),
    onTertiaryContainer = lightPalette.foreground,
    background = Color(0xFFE3ECE8),
    onBackground = lightPalette.foreground,
    surface = lightIgloColors.card,
    onSurface = lightPalette.foreground,
    surfaceVariant = lightPalette.surface,
    onSurfaceVariant = lightPalette.muted,
    surfaceContainerLowest = lightIgloColors.sheet,
    surfaceContainerLow = lightPalette.background,
    surfaceContainer = lightIgloColors.raisedHover,
    surfaceContainerHigh = lightPalette.surface,
    surfaceContainerHighest = Color(0xFFE3ECE8),
    surfaceBright = Color.White,
    surfaceDim = Color(0xFFE3ECE8),
    inverseSurface = darkIgloColors.card,
    inverseOnSurface = darkPalette.foreground,
    inversePrimary = darkPalette.accent,
    outline = lightIgloColors.outline,
    outlineVariant = lightIgloColors.outlineVariant,
    error = lightPalette.danger,
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF561E19),
    scrim = Color(0xFF101716),
)

@Composable
fun IgloTheme(dark: Boolean, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalIgloColors provides if (dark) darkIgloColors else lightIgloColors) {
        val scheme = if (dark) darkScheme else lightScheme
        MaterialTheme(colorScheme = scheme, typography = igloTypography, shapes = igloShapes) {
            // Text and icons without a colour of their own take LocalContentColor. Only a
            // Surface sets it, and elsewhere it is black, which is unreadable in dark mode.
            CompositionLocalProvider(LocalContentColor provides scheme.onBackground, content = content)
        }
    }
}
