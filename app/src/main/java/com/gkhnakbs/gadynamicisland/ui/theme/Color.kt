package com.gkhnakbs.gadynamicisland.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor

/**
 * Obsidian Island System — Renk Tokenları (DESIGN.md)
 * Emisif OLED ekranlarda inaktif piksellerde %0 güç tüketimi ve doğrudan güneş ışığı altında
 * maksimum kontrast sağlamak üzere kalibre edilmiş renk paleti.
 */
object ObsidianColors {

    // =========================================================================
    // 1. OLED ISLAND HARDWARE & ELEVATION TIERS (Level 0 .. Level 2)
    // =========================================================================
    /** Level 0 (Punch Hole Inset): Kamera deliği maskeleme ve tam siyah OLED taban (#000000) */
    val VoidBase = Color(0xFF000000)

    /** Level 1 (Compact Overlay): Aktif kapsül ve kartlar için birincil dolgu (#0A0A0C) */
    val ElevatedCanvas = Color(0xFF0A0A0C)

    /** Level 2 (Expanded Island Card): Genişlemiş kart yüzeyi (#0E0E12) */
    val ExpandedCardCanvas = Color(0xFF0E0E12)

    /** Elevated Sub-Surface: Ada içi çipler, segmentli butonlar ve ikincil kontroller (#141418) */
    val ElevatedSubSurface = Color(0xFF141418)

    /** Continuous Scrubber Rail: İlerleme ve kaydırma çubuğu arka plan izi (#222228) */
    val ScrubberRail = Color(0xFF222228)

    /** Subtle Surface Strokes: Üst-sol (#2A2A2E) -> Alt-sağ (#121214) 1px iç kontur degradeleri */
    val StrokeGradientTop = Color(0xFF2A2A2E)
    val StrokeGradientBottom = Color(0xFF121214)

    /** Level 2 Expanded Rim Border: rgba(255,255,255,0.15) -> rgba(255,255,255,0.02) */
    val ExpandedRimTop = Color(0x26FFFFFF)
    val ExpandedRimBottom = Color(0x05FFFFFF)

    /** Status Chip & Micro Action Borders / Fills: rgba(255,255,255,0.05..0.15) */
    val SubtleWhite05 = Color(0x0DFFFFFF)
    val SubtleWhite06 = Color(0x0FFFFFFF)
    val SubtleWhite08 = Color(0x14FFFFFF)
    val SubtleWhite10 = Color(0x1AFFFFFF)
    val SubtleWhite15 = Color(0x26FFFFFF)

    // =========================================================================
    // 2. FUNCTIONAL STATUS ACCENTS (Canlı Durum Vurgu Renkleri)
    // =========================================================================
    /** Active / Connected (#00F5A0): Radiant Emerald — Çağrı, şarj, mikrofon ve doğrulama */
    val AccentEmerald = Color(0xFF00F5A0)

    /** In-Progress / Transit (#00D2FF): Electric Cyan — Navigasyon, medya, Bluetooth akışı */
    val AccentCyan = Color(0xFF00D2FF)

    /** Cautionary / Pending (#FFB340): Bright Amber — Sayaçlar, pil uyarısı (<%20), sensör */
    val AccentAmber = Color(0xFFFFB340)

    /** Critical / Alert (#FF4757): Vivid Coral Red — Bağlantı kopması, reddetme, kritik kayıt */
    val AccentCoral = Color(0xFFFF4757)

    // =========================================================================
    // 2b. STITCH iOS DYNAMIC ISLAND CALL ACCENTS (01. Call & 07. Incoming Call)
    // =========================================================================
    val CallCompactGreen = Color(0xFF30D158)
    val CallAcceptGreen = Color(0xFF34C759)
    val CallDeclineRed = Color(0xFFFF3B30)
    val CallAvatarPastelBlue = Color(0xFFA7D8E8)
    val CallSpeakerInactiveBg = Color(0xFF2C2C2E)

    // =========================================================================
    // 2c. STITCH iOS DYNAMIC ISLAND CHARGE ACCENTS (04. Charge)
    // =========================================================================
    val ChargingGreen = Color(0xFF30D158)
    val ChargingTileBg = Color(0x2930D158)
    val ChargingTileGlow = Color(0x4030D158)

    // =========================================================================
    // 3. TYPOGRAPHY & MONOCHROME SCALES
    // =========================================================================
    /** Primary Text (#FFFFFF - %100 Opaklık) */
    val TextPrimary = Color(0xFFFFFFFF)

    /** Secondary Text (#A1A1AA - Zinc 400) */
    val TextSecondary = Color(0xFFA1A1AA)

    /** Tertiary Text / Inactive Icons (#52525B - Zinc 600) */
    val TextTertiary = Color(0xFF52525B)

    // =========================================================================
    // 4. MATERIAL 3 OBSIDIAN SYSTEM TOKENS (DESIGN.md YAML)
    // =========================================================================
    val Surface = Color(0xFF131315)
    val SurfaceDim = Color(0xFF131315)
    val SurfaceBright = Color(0xFF39393B)
    val SurfaceContainerLowest = Color(0xFF0E0E10)
    val SurfaceContainerLow = Color(0xFF1C1B1D)
    val SurfaceContainer = Color(0xFF201F21)
    val SurfaceContainerHigh = Color(0xFF2A2A2C)
    val SurfaceContainerHighest = Color(0xFF353437)
    val SurfaceVariant = Color(0xFF353437)

    val OnSurface = Color(0xFFE5E1E4)
    val OnSurfaceVariant = Color(0xFFB9CBBD)
    val InverseSurface = Color(0xFFE5E1E4)
    val InverseOnSurface = Color(0xFF313032)

    val Outline = Color(0xFF849588)
    val OutlineVariant = Color(0xFF3B4A40)
    val SurfaceTint = Color(0xFF00E293)

    val Primary = Color(0xFFCDFFDE)
    val OnPrimary = Color(0xFF003921)
    val PrimaryContainer = Color(0xFF00F5A0)
    val OnPrimaryContainer = Color(0xFF006B43)
    val InversePrimary = Color(0xFF006C44)

    val Secondary = Color(0xFFA5E7FF)
    val OnSecondary = Color(0xFF003543)
    val SecondaryContainer = Color(0xFF00D2FF)
    val OnSecondaryContainer = Color(0xFF00566A)

    val Tertiary = Color(0xFFFFF1E4)
    val OnTertiary = Color(0xFF452B00)
    val TertiaryContainer = Color(0xFFFFCF91)
    val OnTertiaryContainer = Color(0xFF815400)

    val Error = Color(0xFFFFB4AB)
    val OnError = Color(0xFF690005)
    val ErrorContainer = Color(0xFF93000A)
    val OnErrorContainer = Color(0xFFFFDAD6)

    val PrimaryFixed = Color(0xFF50FFAF)
    val PrimaryFixedDim = Color(0xFF00E293)
    val PrimaryDim = PrimaryFixedDim
    val OnPrimaryFixed = Color(0xFF002111)
    val OnPrimaryFixedVariant = Color(0xFF005232)

    val SecondaryFixed = Color(0xFFB6EBFF)
    val SecondaryFixedDim = Color(0xFF47D6FF)
    val OnSecondaryFixed = Color(0xFF001F28)
    val OnSecondaryFixedVariant = Color(0xFF004E60)

    val TertiaryFixed = Color(0xFFFFDDB4)
    val TertiaryFixedDim = Color(0xFFFFB955)
    val OnTertiaryFixed = Color(0xFF291800)
    val OnTertiaryFixedVariant = Color(0xFF633F00)

    val Background = Color(0xFF131315)
    val OnBackground = Color(0xFFE5E1E4)

    // =========================================================================
    // 5. PRE-ALLOCATED GPU BRUSHES (Çizim Döngüsünde Sıfır Nesne Tahsisi)
    // =========================================================================
    /** Compact ve Split kapsüller için 1px iç kontur fırçası (#2A2A2E -> #121214) */
    val SubtleSurfaceBorderBrush: Brush = Brush.verticalGradient(
        colors = listOf(StrokeGradientTop, StrokeGradientBottom)
    )

    /** Expanded kartlar için üstten aydınlatmalı 1px rim kontur fırçası */
    val ExpandedRimBorderBrush: Brush = Brush.verticalGradient(
        colors = listOf(ExpandedRimTop, ExpandedRimBottom)
    )

    /** Stitch iOS Call Expanded kapsül için ince 1px beyaz/10 rim kontur fırçası */
    val CallExpandedRimBorderBrush: Brush = SolidColor(SubtleWhite10)

    /** Stitch iOS Charge Expanded kart için ince 1px beyaz/12 rim kontur fırçası */
    val ChargingExpandedRimBorderBrush: Brush = SolidColor(Color(0x1FFFFFFF))
}

@Immutable
data class ObsidianColorSchemeTokens(
    val voidBase: Color = ObsidianColors.VoidBase,
    val elevatedCanvas: Color = ObsidianColors.ElevatedCanvas,
    val expandedCardCanvas: Color = ObsidianColors.ExpandedCardCanvas,
    val elevatedSubSurface: Color = ObsidianColors.ElevatedSubSurface,
    val scrubberRail: Color = ObsidianColors.ScrubberRail,
    val strokeGradientTop: Color = ObsidianColors.StrokeGradientTop,
    val strokeGradientBottom: Color = ObsidianColors.StrokeGradientBottom,
    val subtleWhite06: Color = ObsidianColors.SubtleWhite06,
    val subtleWhite08: Color = ObsidianColors.SubtleWhite08,
    val accentEmerald: Color = ObsidianColors.AccentEmerald,
    val accentCyan: Color = ObsidianColors.AccentCyan,
    val accentAmber: Color = ObsidianColors.AccentAmber,
    val accentCoral: Color = ObsidianColors.AccentCoral,
    val textPrimary: Color = ObsidianColors.TextPrimary,
    val textSecondary: Color = ObsidianColors.TextSecondary,
    val textTertiary: Color = ObsidianColors.TextTertiary,
    val primaryFixed: Color = ObsidianColors.PrimaryFixed,
    val primaryFixedDim: Color = ObsidianColors.PrimaryFixedDim,
    val secondaryFixed: Color = ObsidianColors.SecondaryFixed,
    val secondaryFixedDim: Color = ObsidianColors.SecondaryFixedDim,
    val tertiaryFixed: Color = ObsidianColors.TertiaryFixed,
    val tertiaryFixedDim: Color = ObsidianColors.TertiaryFixedDim
)
