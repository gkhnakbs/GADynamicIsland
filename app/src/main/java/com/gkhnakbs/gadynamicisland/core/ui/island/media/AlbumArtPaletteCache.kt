package com.gkhnakbs.gadynamicisland.core.ui.island.media

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import androidx.core.graphics.scale
import androidx.core.graphics.get

@Immutable
data class AlbumPaletteEntry(
    val thumbnail: ImageBitmap,
    val oledAccentColor: Color,
)

/**
 * OLED Kontrast Korumalı Palette Önbelleği (AlbumArtPaletteCache):
 * 1. Hardware Bitmap çökmelerini önlemek için kapakları Software Bitmap'e (ARGB_8888)
 *    dönüştürür ve 112x112 boyutuna küçültür.
 * 2. Çıkarılan rengin HSL uzayında doygunluğunu (%55+) ve parlaklığını (%58 - %75)
 *    OLED tam siyah (#000000) zemin üzerinde parlayacak şekilde optimize eder (Luminance Clamping).
 */
class AlbumArtPaletteCache(
    maxEntries: Int = MAX_CACHE_ENTRIES,
) {
    private val cache = object : LruCache<String, AlbumPaletteEntry>(maxEntries) {
        override fun sizeOf(key: String, value: AlbumPaletteEntry): Int = 1
    }

    fun getOrExtract(
        cacheKeyPrefix: String,
        rawBitmap: Bitmap?,
    ): AlbumPaletteEntry? {
        if (rawBitmap == null || rawBitmap.isRecycled || rawBitmap.width <= 0 || rawBitmap.height <= 0) {
            return null
        }

        // Uyarı #4: Hardware Bitmap üzerinde piksel okuma çökme yaratır; önce Software 112x112'ye dönüştür
        val software112 = toSoftware112Bitmap(rawBitmap)
        val signature = computeFastSignature(cacheKeyPrefix, software112)

        synchronized(cache) {
            cache.get(signature)?.let { return it }
        }

        val rawRgb = extractVibrantDominantColor(software112)
        val clampedAccent = clampColorForOledContrast(rawRgb)
        val entry = AlbumPaletteEntry(
            thumbnail = software112.asImageBitmap(),
            oledAccentColor = clampedAccent
        )

        synchronized(cache) {
            cache.put(signature, entry)
        }
        return entry
    }

    fun clear() {
        synchronized(cache) {
            cache.evictAll()
        }
    }

    /**
     * Kapağın Config.HARDWARE olup olmadığını kontrol eder, Software ARGB_8888 formatına çevirir
     * ve 112x112 boyutuna küçültür.
     */
    internal fun toSoftware112Bitmap(source: Bitmap): Bitmap {
        val nonHardware = if (source.config == Bitmap.Config.HARDWARE) {
            source.copy(Bitmap.Config.ARGB_8888, false) ?: source
        } else {
            source
        }

        if (nonHardware.width == TARGET_SIZE_PX &&
            nonHardware.height == TARGET_SIZE_PX &&
            nonHardware.config != Bitmap.Config.HARDWARE
        ) {
            return nonHardware
        }

        return nonHardware.scale(TARGET_SIZE_PX, TARGET_SIZE_PX)
    }

    /**
     * 112x112 Software Bitmap üzerinden 4 piksellik adımlarla (28x28 = 784 örnek)
     * en canlı (yüksek doygunluklu ve dengeli parlaklıklı) baskın rengi çıkarır.
     */
    private fun extractVibrantDominantColor(bitmap112: Bitmap): Int {
        val w = bitmap112.width
        val h = bitmap112.height
        val hsl = FloatArray(3)

        // 12 renk tonu (Hue) kovası (30 derecelik dilimler)
        val bucketWeights = FloatArray(12)
        val bucketR = FloatArray(12)
        val bucketG = FloatArray(12)
        val bucketB = FloatArray(12)

        var stepX = 0
        while (stepX < w) {
            var stepY = 0
            while (stepY < h) {
                val pixel = bitmap112[stepX, stepY]
                val a = (pixel ushr 24) and 0xFF
                if (a >= 128) {
                    val r = (pixel ushr 16) and 0xFF
                    val g = (pixel ushr 8) and 0xFF
                    val b = pixel and 0xFF
                    rgbToHsl(r, g, b, hsl)

                    val s = hsl[1]
                    val l = hsl[2]
                    // Çok koyu (siyah) ve çok açık (beyaz) arka plan piksellerini filtrele
                    if (s >= 0.15f && l in 0.12f..0.90f) {
                        val bucket = ((hsl[0] / 30f).toInt()).coerceIn(0, 11)
                        val weight = s * (1f - abs(l - 0.55f))
                        bucketWeights[bucket] += weight
                        bucketR[bucket] += r * weight
                        bucketG[bucket] += g * weight
                        bucketB[bucket] += b * weight
                    }
                }
                stepY += 4
            }
            stepX += 4
        }

        var bestBucket = -1
        var maxWeight = 0f
        for (i in 0 until 12) {
            if (bucketWeights[i] > maxWeight) {
                maxWeight = bucketWeights[i]
                bestBucket = i
            }
        }

        if (bestBucket == -1 || maxWeight <= 0f) {
            return DEFAULT_FALLBACK_RGB
        }

        val avgR = (bucketR[bestBucket] / maxWeight).toInt().coerceIn(0, 255)
        val avgG = (bucketG[bestBucket] / maxWeight).toInt().coerceIn(0, 255)
        val avgB = (bucketB[bestBucket] / maxWeight).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (avgR shl 16) or (avgG shl 8) or avgB
    }

    /**
     * HSL uzayında doygunluğu (%55+) ve parlaklığı (%58 - %75) OLED tam siyah (#000000)
     * zemin üzerinde parlayacak şekilde otomatik optimize eder (Luminance Clamping).
     */
    internal fun clampColorForOledContrast(argb: Int): Color {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF

        val hsl = FloatArray(3)
        rgbToHsl(r, g, b, hsl)

        val clampedHue = hsl[0].coerceIn(0f, 360f)
        val clampedSaturation = hsl[1].coerceIn(MIN_SATURATION, 1.0f)
        val clampedLightness = hsl[2].coerceIn(MIN_LIGHTNESS, MAX_LIGHTNESS)

        val outArgb = hslToRgb(clampedHue, clampedSaturation, clampedLightness)
        return Color(outArgb)
    }

    private fun computeFastSignature(prefix: String, bmp: Bitmap): String {
        val w = bmp.width
        val h = bmp.height
        var hash = 31 * w + h
        hash = 31 * hash + bmp[w / 4, h / 4]
        hash = 31 * hash + bmp[w / 2, h / 2]
        hash = 31 * hash + bmp[(w * 3) / 4, (h * 3) / 4]
        return "$prefix:$hash"
    }

    companion object {
        const val MAX_CACHE_ENTRIES = 16
        const val TARGET_SIZE_PX = 112
        const val MIN_SATURATION = 0.55f
        const val MIN_LIGHTNESS = 0.58f
        const val MAX_LIGHTNESS = 0.75f
        private const val DEFAULT_FALLBACK_RGB = 0xFFFF2D55.toInt()

        internal fun rgbToHsl(r: Int, g: Int, b: Int, outHsl: FloatArray) {
            val rf = r / 255f
            val gf = g / 255f
            val bf = b / 255f

            val maxVal = max(rf, max(gf, bf))
            val minVal = min(rf, min(gf, bf))
            val delta = maxVal - minVal

            var h = 0f
            val l = (maxVal + minVal) * 0.5f
            val s = if (delta == 0f) {
                0f
            } else {
                delta / (1f - abs(2f * l - 1f))
            }

            if (delta != 0f) {
                h = when (maxVal) {
                    rf -> ((gf - bf) / delta) % 6f
                    gf -> ((bf - rf) / delta) + 2f
                    else -> ((rf - gf) / delta) + 4f
                }
                h *= 60f
                if (h < 0f) h += 360f
            }

            outHsl[0] = h
            outHsl[1] = s.coerceIn(0f, 1f)
            outHsl[2] = l.coerceIn(0f, 1f)
        }

        internal fun hslToRgb(h: Float, s: Float, l: Float): Int {
            val c = (1f - abs(2f * l - 1f)) * s
            val x = c * (1f - abs(((h / 60f) % 2f) - 1f))
            val m = l - c * 0.5f

            val (rPrime, gPrime, bPrime) = when {
                h < 60f -> Triple(c, x, 0f)
                h < 120f -> Triple(x, c, 0f)
                h < 180f -> Triple(0f, c, x)
                h < 240f -> Triple(0f, x, c)
                h < 300f -> Triple(x, 0f, c)
                else -> Triple(c, 0f, x)
            }

            val r = ((rPrime + m) * 255f).toInt().coerceIn(0, 255)
            val g = ((gPrime + m) * 255f).toInt().coerceIn(0, 255)
            val b = ((bPrime + m) * 255f).toInt().coerceIn(0, 255)
            return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
    }
}
