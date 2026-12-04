package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val MangaLightColorScheme = lightColorScheme(
    primary = MangaInkBlack,
    onPrimary = MangaWhite,
    primaryContainer = MangaScreenToneLight,
    onPrimaryContainer = MangaInkBlack,
    secondary = MangaInkCharcoal,
    onSecondary = MangaWhite,
    secondaryContainer = MangaScreenToneMid,
    onSecondaryContainer = MangaInkBlack,
    tertiary = MangaInkMuted,
    onTertiary = MangaWhite,
    tertiaryContainer = MangaScreenToneLight,
    onTertiaryContainer = MangaInkBlack,
    background = MangaPaper,
    onBackground = MangaInkBlack,
    surface = MangaWhite,
    onSurface = MangaInkBlack,
    surfaceVariant = MangaScreenToneLight,
    onSurfaceVariant = MangaInkMuted,
    outline = MangaBorder,
    outlineVariant = MangaScreenToneDark,
    error = MangaInkBlack,
    onError = MangaWhite,
    errorContainer = MangaScreenToneMid,
    onErrorContainer = MangaInkBlack,
    inverseSurface = MangaInkBlack,
    inverseOnSurface = MangaWhite,
    inversePrimary = MangaWhite
)

private val MangaShapes = Shapes(
    extraSmall = RoundedCornerShape(2.dp),
    small = RoundedCornerShape(4.dp),
    medium = RoundedCornerShape(6.dp),
    large = RoundedCornerShape(8.dp),
    extraLarge = RoundedCornerShape(12.dp)
)

@Composable
fun KomaListTheme(
    content: @Composable () -> Unit
) {
    // Strictly monochrome Japanese manga paper & sumi-ink aesthetic;
    // dynamicColor is intentionally disabled so UI chrome stays stark black & white
    // while anime, movie, and TV series cover previews shine in full color.
    MaterialTheme(
        colorScheme = MangaLightColorScheme,
        typography = MangaTypography,
        shapes = MangaShapes,
        content = content
    )
}
