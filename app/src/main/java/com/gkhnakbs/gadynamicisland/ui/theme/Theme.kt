package com.gkhnakbs.gadynamicisland.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * DESIGN.md YAML spesifikasyonuna birebir karşılık gelen Material 3 Obsidian Dark ColorScheme.
 * OLED güç verimliliği için dinamik duvar kağıdı renklerinin zemini bozması engellenir.
 */
val ObsidianDarkColorScheme: ColorScheme = darkColorScheme(
    primary = ObsidianColors.Primary,
    onPrimary = ObsidianColors.OnPrimary,
    primaryContainer = ObsidianColors.PrimaryContainer,
    onPrimaryContainer = ObsidianColors.OnPrimaryContainer,
    inversePrimary = ObsidianColors.InversePrimary,
    secondary = ObsidianColors.Secondary,
    onSecondary = ObsidianColors.OnSecondary,
    secondaryContainer = ObsidianColors.SecondaryContainer,
    onSecondaryContainer = ObsidianColors.OnSecondaryContainer,
    tertiary = ObsidianColors.Tertiary,
    onTertiary = ObsidianColors.OnTertiary,
    tertiaryContainer = ObsidianColors.TertiaryContainer,
    onTertiaryContainer = ObsidianColors.OnTertiaryContainer,
    background = ObsidianColors.Background,
    onBackground = ObsidianColors.OnBackground,
    surface = ObsidianColors.Surface,
    onSurface = ObsidianColors.OnSurface,
    surfaceVariant = ObsidianColors.SurfaceVariant,
    onSurfaceVariant = ObsidianColors.OnSurfaceVariant,
    surfaceTint = ObsidianColors.SurfaceTint,
    inverseSurface = ObsidianColors.InverseSurface,
    inverseOnSurface = ObsidianColors.InverseOnSurface,
    error = ObsidianColors.Error,
    onError = ObsidianColors.OnError,
    errorContainer = ObsidianColors.ErrorContainer,
    onErrorContainer = ObsidianColors.OnErrorContainer,
    outline = ObsidianColors.Outline,
    outlineVariant = ObsidianColors.OutlineVariant,
    surfaceBright = ObsidianColors.SurfaceBright,
    surfaceDim = ObsidianColors.SurfaceDim,
    surfaceContainer = ObsidianColors.SurfaceContainer,
    surfaceContainerHigh = ObsidianColors.SurfaceContainerHigh,
    surfaceContainerHighest = ObsidianColors.SurfaceContainerHighest,
    surfaceContainerLow = ObsidianColors.SurfaceContainerLow,
    surfaceContainerLowest = ObsidianColors.SurfaceContainerLowest
)

val ObsidianMaterialShapes = Shapes(
    extraSmall = ObsidianRadius.ShapeSm,
    small = ObsidianRadius.ShapeSubElementSm,
    medium = ObsidianRadius.ShapeDefault,
    large = ObsidianRadius.ShapeMd,
    extraLarge = ObsidianRadius.ShapeLg
)

// staticCompositionLocalOf: Sabit tasarım tokenları için sıfır abonelik (Zero State-Tracking) maliyeti
private val LocalObsidianColors = staticCompositionLocalOf { ObsidianColorSchemeTokens() }
private val LocalObsidianTypography = staticCompositionLocalOf { ObsidianTypographyTokens() }
private val LocalObsidianRadius = staticCompositionLocalOf { ObsidianRadiusTokens() }
private val LocalObsidianSpacing = staticCompositionLocalOf { ObsidianSpacingTokens() }
private val LocalObsidianMetrics = staticCompositionLocalOf { ObsidianMetricsTokens() }

/**
 * Obsidian Island System tasarım tokenlarına hızlı ve sıfır-maliyetli erişim noktası.
 */
object ObsidianTheme {
    val colors: ObsidianColorSchemeTokens
        @Composable
        @ReadOnlyComposable
        get() = LocalObsidianColors.current

    val typography: ObsidianTypographyTokens
        @Composable
        @ReadOnlyComposable
        get() = LocalObsidianTypography.current

    val radius: ObsidianRadiusTokens
        @Composable
        @ReadOnlyComposable
        get() = LocalObsidianRadius.current

    val spacing: ObsidianSpacingTokens
        @Composable
        @ReadOnlyComposable
        get() = LocalObsidianSpacing.current

    val metrics: ObsidianMetricsTokens
        @Composable
        @ReadOnlyComposable
        get() = LocalObsidianMetrics.current
}

@Composable
fun GADynamicIslandTheme(
    content: @Composable () -> Unit
) {
    CompositionLocalProvider(
        LocalObsidianColors provides ObsidianColorSchemeTokens(),
        LocalObsidianTypography provides ObsidianTypographyTokens(),
        LocalObsidianRadius provides ObsidianRadiusTokens(),
        LocalObsidianSpacing provides ObsidianSpacingTokens(),
        LocalObsidianMetrics provides ObsidianMetricsTokens()
    ) {
        MaterialTheme(
            colorScheme = ObsidianDarkColorScheme,
            typography = Typography,
            shapes = ObsidianMaterialShapes,
            content = content
        )
    }
}
