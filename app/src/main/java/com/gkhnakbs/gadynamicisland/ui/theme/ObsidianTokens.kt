package com.gkhnakbs.gadynamicisland.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Obsidian Island System — Köşe Eğrileri, Boşluk ve Bileşen Ölçü Tokenları (DESIGN.md)
 */
object ObsidianRadius {
    /** sm: 0.5rem (8dp) */
    val Sm: Dp = 8.dp

    /** sub-element small: 12dp */
    val SubElementSm: Dp = 12.dp

    /** DEFAULT: 1rem (16dp) — İç medya kapakları ve alt kontroller */
    val Default: Dp = 16.dp

    /** md: 1.5rem (24dp) */
    val Md: Dp = 24.dp

    /** lg: 2rem (32dp) — Genişlemiş Ada Kartı (Expanded Island Card) Süper Elips Yarıçapı */
    val Lg: Dp = 32.dp

    /** xl: 3rem (48dp) */
    val Xl: Dp = 48.dp

    /** full: 9999px — Tam Kapsül (True Capsule Pill) */
    val Full: Dp = 999.dp

    // Önceden tahsis edilmiş (Pre-allocated) CornerBasedShape nesneleri
    val ShapeSm: RoundedCornerShape = RoundedCornerShape(Sm)
    val ShapeSubElementSm: RoundedCornerShape = RoundedCornerShape(SubElementSm)
    val ShapeDefault: RoundedCornerShape = RoundedCornerShape(Default)
    val ShapeMd: RoundedCornerShape = RoundedCornerShape(Md)
    val ShapeLg: RoundedCornerShape = RoundedCornerShape(Lg)
    val ShapeFullCapsule: RoundedCornerShape = RoundedCornerShape(percent = 50)
    val ShapeCircle: RoundedCornerShape = CircleShape
}

object ObsidianSpacing {
    /** space-xs: 0.25rem (4dp) — Kapsül içi mikro ikon boşluğu */
    val SpaceXs: Dp = 4.dp

    /** gutter: 0.5rem (8dp) */
    val Gutter: Dp = 8.dp

    /** space-sm: 0.5rem (8dp) — Kontrol kümeleri arası boşluk */
    val SpaceSm: Dp = 8.dp

    /** margin: 0.75rem (12dp) */
    val Margin: Dp = 12.dp

    /** space-md: 0.75rem (12dp) — Genişlemiş kart çevre boşluğu */
    val SpaceMd: Dp = 12.dp

    /** space-lg: 1rem (16dp) */
    val SpaceLg: Dp = 16.dp

    /** space-xl: 1.25rem (20dp) */
    val SpaceXl: Dp = 20.dp
}

/**
 * DESIGN.md "## Components" bölümündeki milimetrik ada bileşen ölçüleri.
 */
object ObsidianMetrics {
    // 1. Pill Shell (The Island Base)
    val CompactHeight: Dp = 38.dp
    val CompactMinWidth: Dp = 120.dp
    val CompactWidth: Dp = 168.dp
    val CompactPaddingHorizontal: Dp = 10.dp
    val CompactPaddingVertical: Dp = 4.dp

    // 2. Minimal Dual (Split Metaball)
    val SplitTotalWidth: Dp = 228.dp
    val SplitBubbleSize: Dp = 36.dp
    val SplitGap: Dp = 10.dp

    // 3. Expanded Heads-Up Card
    val ExpandedWidth: Dp = 364.dp
    val ExpandedHeight: Dp = 180.dp
    val ExpandedCornerRadius: Dp = 32.dp
    val ExpandedPerimeterPadding: Dp = 12.dp

    // 4. Live Audio & Visualizer Bars
    val WaveformBarCount: Int = 4
    val WaveformBarWidth: Dp = 2.5.dp
    val WaveformBarCorner: Dp = 2.dp
    val WaveformMinHeight: Dp = 4.dp
    val WaveformMaxHeight: Dp = 16.dp

    // 5. Action Buttons & Controls
    val MicroCircularActionSize: Dp = 28.dp
    val PrimaryPillActionHeight: Dp = 36.dp

    // 6. Status Chips & Telemetry Badges
    val StatusChipHeight: Dp = 20.dp
    val StatusChipHorizontalPadding: Dp = 6.dp
    val StatusLiveDotSize: Dp = 6.dp

    // 7. Progress & Scrubbing Sliders
    val ScrubberRailHeight: Dp = 4.dp
    val ScrubberRailCorner: Dp = 2.dp
    val ScrubberHeadDiameter: Dp = 8.dp

    // 8. Dynamic Call & Avatars
    val CompactAvatarSize: Dp = 24.dp
    val ExpandedAvatarSize: Dp = 44.dp
    val ExpandedMediaArtworkSize: Dp = 56.dp
}

@Immutable
data class ObsidianRadiusTokens(
    val sm: Dp = ObsidianRadius.Sm,
    val subElementSm: Dp = ObsidianRadius.SubElementSm,
    val default: Dp = ObsidianRadius.Default,
    val md: Dp = ObsidianRadius.Md,
    val lg: Dp = ObsidianRadius.Lg,
    val xl: Dp = ObsidianRadius.Xl,
    val full: Dp = ObsidianRadius.Full
)

@Immutable
data class ObsidianSpacingTokens(
    val spaceXs: Dp = ObsidianSpacing.SpaceXs,
    val gutter: Dp = ObsidianSpacing.Gutter,
    val spaceSm: Dp = ObsidianSpacing.SpaceSm,
    val margin: Dp = ObsidianSpacing.Margin,
    val spaceMd: Dp = ObsidianSpacing.SpaceMd,
    val spaceLg: Dp = ObsidianSpacing.SpaceLg,
    val spaceXl: Dp = ObsidianSpacing.SpaceXl
)

@Immutable
data class ObsidianMetricsTokens(
    val compactHeight: Dp = ObsidianMetrics.CompactHeight,
    val compactMinWidth: Dp = ObsidianMetrics.CompactMinWidth,
    val compactWidth: Dp = ObsidianMetrics.CompactWidth,
    val compactPaddingHorizontal: Dp = ObsidianMetrics.CompactPaddingHorizontal,
    val compactPaddingVertical: Dp = ObsidianMetrics.CompactPaddingVertical,
    val splitTotalWidth: Dp = ObsidianMetrics.SplitTotalWidth,
    val splitBubbleSize: Dp = ObsidianMetrics.SplitBubbleSize,
    val splitGap: Dp = ObsidianMetrics.SplitGap,
    val expandedWidth: Dp = ObsidianMetrics.ExpandedWidth,
    val expandedHeight: Dp = ObsidianMetrics.ExpandedHeight,
    val expandedCornerRadius: Dp = ObsidianMetrics.ExpandedCornerRadius,
    val expandedPerimeterPadding: Dp = ObsidianMetrics.ExpandedPerimeterPadding,
    val waveformBarWidth: Dp = ObsidianMetrics.WaveformBarWidth,
    val waveformBarCorner: Dp = ObsidianMetrics.WaveformBarCorner,
    val waveformMinHeight: Dp = ObsidianMetrics.WaveformMinHeight,
    val waveformMaxHeight: Dp = ObsidianMetrics.WaveformMaxHeight,
    val microCircularActionSize: Dp = ObsidianMetrics.MicroCircularActionSize,
    val primaryPillActionHeight: Dp = ObsidianMetrics.PrimaryPillActionHeight,
    val statusChipHeight: Dp = ObsidianMetrics.StatusChipHeight,
    val statusChipHorizontalPadding: Dp = ObsidianMetrics.StatusChipHorizontalPadding,
    val statusLiveDotSize: Dp = ObsidianMetrics.StatusLiveDotSize,
    val scrubberRailHeight: Dp = ObsidianMetrics.ScrubberRailHeight,
    val scrubberRailCorner: Dp = ObsidianMetrics.ScrubberRailCorner,
    val scrubberHeadDiameter: Dp = ObsidianMetrics.ScrubberHeadDiameter,
    val compactAvatarSize: Dp = ObsidianMetrics.CompactAvatarSize,
    val expandedAvatarSize: Dp = ObsidianMetrics.ExpandedAvatarSize,
    val expandedMediaArtworkSize: Dp = ObsidianMetrics.ExpandedMediaArtworkSize
)
