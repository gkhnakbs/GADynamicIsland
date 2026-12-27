package com.gkhnakbs.gadynamicisland.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.gkhnakbs.gadynamicisland.R

/**
 * Geist Geometrik Font Ailesi (Statik ağırlık eşlemeleriyle sıfır çalışma zamanı varyasyon maliyeti).
 */
val GeistFontFamily = FontFamily(
    Font(resId = R.font.geist_light, weight = FontWeight.Light),
    Font(resId = R.font.geist_regular, weight = FontWeight.Normal),
    Font(resId = R.font.geist_medium, weight = FontWeight.Medium),
    Font(resId = R.font.geist_semibold, weight = FontWeight.SemiBold),
    Font(resId = R.font.geist_bold, weight = FontWeight.Bold),
    Font(resId = R.font.geist_extrabold, weight = FontWeight.ExtraBold)
)

/**
 * 36-38px kapsül yüksekliğinde milimetrik dikey hizalama için font içi boşluğu kapatır.
 */
private val ObsidianPlatformTextStyle = PlatformTextStyle(
    includeFontPadding = false
)

private val ObsidianLineHeightStyle = LineHeightStyle(
    alignment = LineHeightStyle.Alignment.Center,
    trim = LineHeightStyle.Trim.None
)

/** OpenType Tabular Figures ('tnum'): Sayaç, süre ve telemetri metinlerinde yatay titremeyi (jitter) sıfırlar. */
const val FONT_FEATURE_TABULAR_NUMS = "tnum"

/**
 * Obsidian Island System — Tipografi Tokenları (DESIGN.md)
 * Çalışma zamanında TextStyle.copy() tahsisi yapmamak için tüm standart ve tabular-nums
 * varyantları önceden oluşturulmuş sabit referanslar olarak tutulur.
 */
object ObsidianTypography {

    val HeadlineLg = TextStyle(
        fontFamily = GeistFontFamily,
        fontSize = 22.sp,
        fontWeight = FontWeight.SemiBold, // 600
        lineHeight = 28.sp,
        letterSpacing = (-0.02).em,
        platformStyle = ObsidianPlatformTextStyle,
        lineHeightStyle = ObsidianLineHeightStyle
    )

    val HeadlineMd = TextStyle(
        fontFamily = GeistFontFamily,
        fontSize = 18.sp,
        fontWeight = FontWeight.SemiBold, // 600
        lineHeight = 24.sp,
        letterSpacing = (-0.015).em,
        platformStyle = ObsidianPlatformTextStyle,
        lineHeightStyle = ObsidianLineHeightStyle
    )

    val HeadlineSm = TextStyle(
        fontFamily = GeistFontFamily,
        fontSize = 15.sp,
        fontWeight = FontWeight.SemiBold, // 600
        lineHeight = 20.sp,
        letterSpacing = (-0.01).em,
        platformStyle = ObsidianPlatformTextStyle,
        lineHeightStyle = ObsidianLineHeightStyle
    )

    val BodyLg = TextStyle(
        fontFamily = GeistFontFamily,
        fontSize = 15.sp,
        fontWeight = FontWeight.Normal, // 400
        lineHeight = 20.sp,
        letterSpacing = 0.sp,
        platformStyle = ObsidianPlatformTextStyle,
        lineHeightStyle = ObsidianLineHeightStyle
    )

    val BodyMd = TextStyle(
        fontFamily = GeistFontFamily,
        fontSize = 13.sp,
        fontWeight = FontWeight.Normal, // 400
        lineHeight = 18.sp,
        letterSpacing = 0.sp,
        platformStyle = ObsidianPlatformTextStyle,
        lineHeightStyle = ObsidianLineHeightStyle
    )

    val BodySm = TextStyle(
        fontFamily = GeistFontFamily,
        fontSize = 11.sp,
        fontWeight = FontWeight.Normal, // 400
        lineHeight = 14.sp,
        letterSpacing = 0.01.em,
        platformStyle = ObsidianPlatformTextStyle,
        lineHeightStyle = ObsidianLineHeightStyle
    )

    val LabelLg = TextStyle(
        fontFamily = GeistFontFamily,
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium, // 500
        lineHeight = 16.sp,
        letterSpacing = 0.01.em,
        platformStyle = ObsidianPlatformTextStyle,
        lineHeightStyle = ObsidianLineHeightStyle
    )

    val LabelMd = TextStyle(
        fontFamily = GeistFontFamily,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold, // 600
        lineHeight = 14.sp,
        letterSpacing = 0.02.em,
        platformStyle = ObsidianPlatformTextStyle,
        lineHeightStyle = ObsidianLineHeightStyle
    )

    val LabelSm = TextStyle(
        fontFamily = GeistFontFamily,
        fontSize = 9.sp,
        fontWeight = FontWeight.Bold, // 700
        lineHeight = 12.sp,
        letterSpacing = 0.04.em,
        platformStyle = ObsidianPlatformTextStyle,
        lineHeightStyle = ObsidianLineHeightStyle
    )

    // =========================================================================
    // TABULAR FIGURES ('tnum') TELEMETRY & TIMER VARYANTLARI (Sıfır Jitter)
    // =========================================================================
    val HeadlineLgTabular = HeadlineLg.copy(fontFeatureSettings = FONT_FEATURE_TABULAR_NUMS)
    val HeadlineMdTabular = HeadlineMd.copy(fontFeatureSettings = FONT_FEATURE_TABULAR_NUMS)
    val HeadlineSmTabular = HeadlineSm.copy(fontFeatureSettings = FONT_FEATURE_TABULAR_NUMS)
    val BodyMdTabular = BodyMd.copy(fontFeatureSettings = FONT_FEATURE_TABULAR_NUMS)
    val BodySmTabular = BodySm.copy(fontFeatureSettings = FONT_FEATURE_TABULAR_NUMS)
    val LabelLgTabular = LabelLg.copy(fontFeatureSettings = FONT_FEATURE_TABULAR_NUMS)
    val LabelMdTabular = LabelMd.copy(fontFeatureSettings = FONT_FEATURE_TABULAR_NUMS)
    val LabelSmTabular = LabelSm.copy(fontFeatureSettings = FONT_FEATURE_TABULAR_NUMS)

    // Stitch Bento Spec pre-allocated typography aliases (Zero Runtime Allocation)
    val TitleLg = HeadlineMdTabular
    val TitleMd = HeadlineSm
    val MicroBadge9 = LabelSmTabular

    // Stitch "iOS Dynamic Island States" (01. Call & 07. Incoming Call) pre-allocated call styles
    val CallCallerNameExpanded = TextStyle(
        fontFamily = GeistFontFamily,
        fontSize = 15.sp,
        fontWeight = FontWeight.Medium,
        lineHeight = 19.sp,
        letterSpacing = (-0.01).em,
        platformStyle = ObsidianPlatformTextStyle,
        lineHeightStyle = ObsidianLineHeightStyle
    )

    val CallDurationExpandedTabular = TextStyle(
        fontFamily = GeistFontFamily,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        lineHeight = 15.sp,
        letterSpacing = 0.sp,
        fontFeatureSettings = FONT_FEATURE_TABULAR_NUMS,
        platformStyle = ObsidianPlatformTextStyle,
        lineHeightStyle = ObsidianLineHeightStyle
    )

    val CallCompactLabelTabular = TextStyle(
        fontFamily = GeistFontFamily,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        lineHeight = 15.sp,
        letterSpacing = 0.sp,
        fontFeatureSettings = FONT_FEATURE_TABULAR_NUMS,
        platformStyle = ObsidianPlatformTextStyle,
        lineHeightStyle = ObsidianLineHeightStyle
    )

    val CallAvatarInitialsExpanded = TextStyle(
        fontFamily = GeistFontFamily,
        fontSize = 14.sp,
        fontWeight = FontWeight.SemiBold,
        lineHeight = 18.sp,
        letterSpacing = 0.sp,
        platformStyle = ObsidianPlatformTextStyle,
        lineHeightStyle = ObsidianLineHeightStyle
    )

    val CallAvatarInitialsCompact = TextStyle(
        fontFamily = GeistFontFamily,
        fontSize = 10.sp,
        fontWeight = FontWeight.SemiBold,
        lineHeight = 12.sp,
        letterSpacing = 0.sp,
        platformStyle = ObsidianPlatformTextStyle,
        lineHeightStyle = ObsidianLineHeightStyle
    )

    // Stitch "iOS Dynamic Island States" (04. Charge) pre-allocated charging styles
    val ChargingCompactLabel = TextStyle(
        fontFamily = GeistFontFamily,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        lineHeight = 15.sp,
        letterSpacing = 0.sp,
        platformStyle = ObsidianPlatformTextStyle,
        lineHeightStyle = ObsidianLineHeightStyle
    )

    val ChargingCompactPercentTabular = TextStyle(
        fontFamily = GeistFontFamily,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        lineHeight = 15.sp,
        letterSpacing = 0.sp,
        fontFeatureSettings = FONT_FEATURE_TABULAR_NUMS,
        platformStyle = ObsidianPlatformTextStyle,
        lineHeightStyle = ObsidianLineHeightStyle
    )

    val ChargingExpandedTitle = TextStyle(
        fontFamily = GeistFontFamily,
        fontSize = 14.sp,
        fontWeight = FontWeight.SemiBold,
        lineHeight = 18.sp,
        letterSpacing = (-0.01).em,
        platformStyle = ObsidianPlatformTextStyle,
        lineHeightStyle = ObsidianLineHeightStyle
    )

    val ChargingExpandedSubtitleTabular = TextStyle(
        fontFamily = GeistFontFamily,
        fontSize = 12.sp,
        fontWeight = FontWeight.Normal,
        lineHeight = 16.sp,
        letterSpacing = 0.sp,
        fontFeatureSettings = FONT_FEATURE_TABULAR_NUMS,
        platformStyle = ObsidianPlatformTextStyle,
        lineHeightStyle = ObsidianLineHeightStyle
    )

    val ChargingExpandedPercentTabular = TextStyle(
        fontFamily = GeistFontFamily,
        fontSize = 30.sp,
        fontWeight = FontWeight.SemiBold,
        lineHeight = 34.sp,
        letterSpacing = (-0.025).em,
        fontFeatureSettings = FONT_FEATURE_TABULAR_NUMS,
        platformStyle = ObsidianPlatformTextStyle,
        lineHeightStyle = ObsidianLineHeightStyle
    )
}

@Immutable
data class ObsidianTypographyTokens(
    val headlineLg: TextStyle = ObsidianTypography.HeadlineLg,
    val headlineMd: TextStyle = ObsidianTypography.HeadlineMd,
    val headlineSm: TextStyle = ObsidianTypography.HeadlineSm,
    val bodyLg: TextStyle = ObsidianTypography.BodyLg,
    val bodyMd: TextStyle = ObsidianTypography.BodyMd,
    val bodySm: TextStyle = ObsidianTypography.BodySm,
    val labelLg: TextStyle = ObsidianTypography.LabelLg,
    val labelMd: TextStyle = ObsidianTypography.LabelMd,
    val labelSm: TextStyle = ObsidianTypography.LabelSm,
    val headlineLgTabular: TextStyle = ObsidianTypography.HeadlineLgTabular,
    val headlineMdTabular: TextStyle = ObsidianTypography.HeadlineMdTabular,
    val headlineSmTabular: TextStyle = ObsidianTypography.HeadlineSmTabular,
    val bodyMdTabular: TextStyle = ObsidianTypography.BodyMdTabular,
    val bodySmTabular: TextStyle = ObsidianTypography.BodySmTabular,
    val labelLgTabular: TextStyle = ObsidianTypography.LabelLgTabular,
    val labelMdTabular: TextStyle = ObsidianTypography.LabelMdTabular,
    val labelSmTabular: TextStyle = ObsidianTypography.LabelSmTabular
)

/**
 * Material 3 Typography eşlemesi (Geist tabanlı).
 */
val Typography = Typography(
    headlineLarge = ObsidianTypography.HeadlineLg,
    headlineMedium = ObsidianTypography.HeadlineMd,
    headlineSmall = ObsidianTypography.HeadlineSm,
    titleLarge = ObsidianTypography.HeadlineLg,
    titleMedium = ObsidianTypography.HeadlineMd,
    titleSmall = ObsidianTypography.HeadlineSm,
    bodyLarge = ObsidianTypography.BodyLg,
    bodyMedium = ObsidianTypography.BodyMd,
    bodySmall = ObsidianTypography.BodySm,
    labelLarge = ObsidianTypography.LabelLg,
    labelMedium = ObsidianTypography.LabelMd,
    labelSmall = ObsidianTypography.LabelSm
)
