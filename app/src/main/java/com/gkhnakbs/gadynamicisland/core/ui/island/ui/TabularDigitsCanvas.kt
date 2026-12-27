package com.gkhnakbs.gadynamicisland.core.ui.island.ui

import android.os.Trace
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

private const val TABULAR_GLYPH_COUNT = 13

private data class TabularGlyphCacheKey(
    val style: TextStyle,
    val density: Float,
    val fontScale: Float,
    val layoutDirection: LayoutDirection,
    val maxCharCount: Int
)

private class CachedTabularGlyphSet(
    val layouts: Array<TextLayoutResult>,
    val widths: FloatArray,
    val digitAdvance: Float,
    val boxWidthDp: Dp,
    val boxHeightDp: Dp
)

/**
 * Process-level LRU cache (bounded to 16 styles, zero Context refs) so mounting
 * ExpandedMediaCard / ExpandedTimerCard on expand performs 0 textMeasurer.measure calls.
 */
private object TabularGlyphCache {
    private const val MAX_ENTRIES = 16
    private val cache = object : LinkedHashMap<TabularGlyphCacheKey, CachedTabularGlyphSet>(MAX_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<TabularGlyphCacheKey, CachedTabularGlyphSet>?): Boolean {
            return size > MAX_ENTRIES
        }
    }

    @Synchronized
    fun getOrCreate(
        textMeasurer: TextMeasurer,
        style: TextStyle,
        density: Density,
        layoutDirection: LayoutDirection,
        maxCharCount: Int
    ): CachedTabularGlyphSet {
        val key = TabularGlyphCacheKey(
            style = style,
            density = density.density,
            fontScale = density.fontScale,
            layoutDirection = layoutDirection,
            maxCharCount = maxCharCount
        )
        cache[key]?.let { return it }
        val layouts = Array(TABULAR_GLYPH_COUNT) { idx ->
            textMeasurer.measure(
                text = tabularGlyphAt(idx).toString(),
                style = style
            )
        }
        val widths = FloatArray(TABULAR_GLYPH_COUNT) { idx ->
            layouts[idx].size.width.toFloat()
        }
        val digitAdvance = widths[0].coerceAtLeast(1f)
        val lineH = layouts[0].size.height.toFloat().coerceAtLeast(1f)
        val (boxW, boxH) = with(density) {
            (digitAdvance * maxCharCount).toDp() to lineH.toDp()
        }
        return CachedTabularGlyphSet(
            layouts = layouts,
            widths = widths,
            digitAdvance = digitAdvance,
            boxWidthDp = boxW,
            boxHeightDp = boxH
        ).also { cache[key] = it }
    }
}

private fun tabularGlyphAt(index: Int): Char = when (index) {
    in 0..9 -> ('0' + index)
    10 -> ':'
    11 -> '.'
    else -> '-'
}

private fun tabularGlyphIndex(ch: Char): Int = when (ch) {
    in '0'..'9' -> ch - '0'
    ':' -> 10
    '.' -> 11
    '-' -> 12
    else -> -1
}

/**
 * Sıfır String tahsisli MM:SS (veya -MM:SS) formatlayıcısı.
 * @return [out] dizisine yazılan karakter sayısı.
 */
internal fun formatMmSsInto(
    totalSeconds: Int,
    negative: Boolean,
    out: CharArray
): Int {
    val safe = totalSeconds.coerceAtLeast(0)
    val mins = (safe / 60).coerceAtMost(99)
    val secs = safe % 60
    var pos = 0
    if (negative && pos < out.size) {
        out[pos++] = '-'
    }
    if (pos + 5 > out.size) return pos
    out[pos++] = ('0' + (mins / 10))
    out[pos++] = ('0' + (mins % 10))
    out[pos++] = ':'
    out[pos++] = ('0' + (secs / 10))
    out[pos++] = ('0' + (secs % 10))
    return pos
}

/**
 * Sıfır String tahsisli MM:SS.d (onda bir saniyeli) formatlayıcısı.
 * @return [out] dizisine yazılan karakter sayısı.
 */
internal fun formatMmSsDecisInto(
    totalDeciseconds: Long,
    out: CharArray
): Int {
    val safe = totalDeciseconds.coerceAtLeast(0L)
    val totalSecs = safe / 10L
    val decis = (safe % 10L).toInt()
    val mins = (totalSecs / 60L).coerceAtMost(99L).toInt()
    val secs = (totalSecs % 60L).toInt()
    if (out.size < 7) return 0
    out[0] = ('0' + (mins / 10))
    out[1] = ('0' + (mins % 10))
    out[2] = ':'
    out[3] = ('0' + (secs / 10))
    out[4] = ('0' + (secs % 10))
    out[5] = '.'
    out[6] = ('0' + decis)
    return 7
}

/**
 * Composition fazını tamamen atlayarak (0 Recomposition/sn) ve çizim döngüsünde
 * sıfır String/TextLayout tahsisi yaparak tabular rakam çizen GPU bileşeni.
 *
 * 13 statik karakter ('0'..'9', ':', '.', '-') process-level önbellekte tutulur;
 * [formatChars] yalnızca onDrawBehind içinde çağrılır.
 */
@Composable
internal fun TabularDigitsCanvas(
    style: TextStyle,
    color: Color,
    maxCharCount: Int,
    formatChars: (CharArray) -> Int,
    modifier: Modifier = Modifier,
    alignEnd: Boolean = false,
    contentDescriptionProvider: (() -> String)? = null,
    isVisibleProvider: (() -> Boolean)? = null
) {
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val safeMaxChars = maxCharCount.coerceAtLeast(1)

    val glyphSet = remember(style, safeMaxChars, density, layoutDirection) {
        TabularGlyphCache.getOrCreate(
            textMeasurer = textMeasurer,
            style = style,
            density = density,
            layoutDirection = layoutDirection,
            maxCharCount = safeMaxChars
        )
    }

    val semanticsModifier = if (contentDescriptionProvider != null) {
        Modifier.semantics {
            contentDescription = contentDescriptionProvider()
        }
    } else {
        Modifier
    }

    Spacer(
        modifier = modifier
            .size(width = glyphSet.boxWidthDp, height = glyphSet.boxHeightDp)
            .then(semanticsModifier)
            .drawWithCache {
                val layouts = glyphSet.layouts
                val widths = glyphSet.widths
                val digitAdvance = glyphSet.digitAdvance
                val charBuf = CharArray(safeMaxChars)

                onDrawBehind {
                    if (isVisibleProvider != null && !isVisibleProvider()) return@onDrawBehind
                    Trace.beginSection("TabularDigitsCanvas.draw")
                    try {
                        val count = formatChars(charBuf).coerceIn(0, safeMaxChars)
                        var totalWidth = 0f
                        for (i in 0 until count) {
                            val gIdx = tabularGlyphIndex(charBuf[i])
                            if (gIdx >= 0) {
                                totalWidth += if (gIdx <= 9) digitAdvance else widths[gIdx]
                            }
                        }
                        var cursorX = if (alignEnd) (size.width - totalWidth).coerceAtLeast(0f) else 0f
                        for (i in 0 until count) {
                            val gIdx = tabularGlyphIndex(charBuf[i])
                            if (gIdx >= 0) {
                                val layout = layouts[gIdx]
                                val advance = if (gIdx <= 9) digitAdvance else widths[gIdx]
                                val glyphOffsetX = (advance - widths[gIdx]) * 0.5f
                                val glyphOffsetY = (size.height - layout.size.height) * 0.5f
                                drawText(
                                    textLayoutResult = layout,
                                    color = color,
                                    topLeft = Offset(cursorX + glyphOffsetX, glyphOffsetY)
                                )
                                cursorX += advance
                            }
                        }
                    } finally {
                        Trace.endSection()
                    }
                }
            }
    )
}
