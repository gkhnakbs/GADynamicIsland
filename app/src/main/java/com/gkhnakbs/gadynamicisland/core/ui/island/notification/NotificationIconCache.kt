package com.gkhnakbs.gadynamicisland.core.ui.island.notification

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import androidx.core.graphics.scale

/**
 * Google Maps ve canlı teslimat gibi her saniye bildirim güncelleyen servislerin
 * GC (Garbage Collection) baskısı yaratmasını önlemek için O(1) piksel-örnekleme
 * hash algoritmasıyla çalışan 24 elemanlık LruCache<String, ImageBitmap>.
 */
class NotificationIconCache(
    maxEntries: Int = MAX_CACHE_ENTRIES
) {
    private val cache = object : LruCache<String, ImageBitmap>(maxEntries) {
        override fun sizeOf(key: String, value: ImageBitmap): Int = 1
    }

    /**
     * Bildirim Icon nesnesini O(1) anahtar ile önbellekten okur veya yalnızca ilk kez
     * görülüyorsa Software Bitmap (max 96x96) olarak çözüp önbelleğe yazar.
     */
    fun getOrLoad(
        context: Context,
        packageName: String,
        icon: Icon?,
        targetSizePx: Int = DEFAULT_ICON_SIZE_PX
    ): ImageBitmap? {
        if (icon == null) return null

        // 1. Kaynak (Resource) tipi ikonlarda piksel çözmeye bile gerek kalmadan O(1) anahtar
        if (icon.type == Icon.TYPE_RESOURCE) {
            val resPkg = icon.resPackage.takeUnless { it.isNullOrEmpty() } ?: packageName
            val fastKey = "res:$resPkg:${icon.resId}:$targetSizePx"
            synchronized(cache) {
                cache.get(fastKey)?.let { return it }
            }
            val drawable = runCatching { icon.loadDrawable(context) }.getOrNull() ?: return null
            val softwareBmp = renderDrawableToSoftwareBitmap(drawable, targetSizePx)
            val imageBitmap = softwareBmp.asImageBitmap()
            synchronized(cache) {
                cache.put(fastKey, imageBitmap)
            }
            return imageBitmap
        }

        // 2. Bitmap / AdaptiveBitmap / URI tipi ikonlarda Drawable yükle ve O(1) 9-nokta piksel hash'i hesapla
        val drawable = runCatching { icon.loadDrawable(context) }.getOrNull() ?: return null
        return getOrLoadFromDrawable(packageName, drawable, targetSizePx)
    }

    fun getOrLoadFromDrawable(
        packageName: String,
        drawable: Drawable?,
        targetSizePx: Int = DEFAULT_ICON_SIZE_PX
    ): ImageBitmap? {
        if (drawable == null) return null

        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            return getOrLoadFromBitmap(packageName, drawable.bitmap, targetSizePx)
        }

        val softwareBmp = renderDrawableToSoftwareBitmap(drawable, targetSizePx)
        val key = computeO1BitmapSignature(packageName, softwareBmp)
        synchronized(cache) {
            cache.get(key)?.let { return it }
        }
        val imageBitmap = softwareBmp.asImageBitmap()
        synchronized(cache) {
            cache.put(key, imageBitmap)
        }
        return imageBitmap
    }

    fun getOrLoadFromBitmap(
        packageName: String,
        rawBitmap: Bitmap?,
        targetSizePx: Int = DEFAULT_ICON_SIZE_PX
    ): ImageBitmap? {
        if (rawBitmap == null || rawBitmap.isRecycled || rawBitmap.width <= 0 || rawBitmap.height <= 0) {
            return null
        }

        // Hardware Bitmap üzerinde getPixel çağrısı çökme yaratacağı için önce güvenli Software dönüşümü
        val safeSoftwareBitmap = ensureSoftwareBitmap(rawBitmap, targetSizePx)
        val key = computeO1BitmapSignature(packageName, safeSoftwareBitmap)

        synchronized(cache) {
            cache.get(key)?.let { return it }
        }

        val imageBitmap = safeSoftwareBitmap.asImageBitmap()
        synchronized(cache) {
            cache.put(key, imageBitmap)
        }
        return imageBitmap
    }

    fun clear() {
        synchronized(cache) {
            cache.evictAll()
        }
    }

    /**
     * Tüm pikselleri taramak (O(W*H)) yerine, 9 stratejik koordinattan (3x3 ızgara)
     * örnek alarak O(1) karmaşıklıkta deterministik içerik imzası üretir.
     */
    internal fun computeO1BitmapSignature(packageName: String, softwareBitmap: Bitmap): String {
        val w = softwareBitmap.width
        val h = softwareBitmap.height
        if (w <= 0 || h <= 0) return "$packageName:empty"

        var hash = 31 * w + h
        val x1 = w / 4
        val x2 = w / 2
        val x3 = (w * 3) / 4
        val y1 = h / 4
        val y2 = h / 2
        val y3 = (h * 3) / 4

        hash = 31 * hash + softwareBitmap[x1, y1]
        hash = 31 * hash + softwareBitmap[x2, y1]
        hash = 31 * hash + softwareBitmap[x3, y1]
        hash = 31 * hash + softwareBitmap[x1, y2]
        hash = 31 * hash + softwareBitmap[x2, y2]
        hash = 31 * hash + softwareBitmap[x3, y2]
        hash = 31 * hash + softwareBitmap[x1, y3]
        hash = 31 * hash + softwareBitmap[x2, y3]
        hash = 31 * hash + softwareBitmap[x3, y3]

        return "$packageName:${w}x$h:$hash"
    }

    private fun ensureSoftwareBitmap(source: Bitmap, maxDimensionPx: Int): Bitmap {
        val nonHardware = if (source.config == Bitmap.Config.HARDWARE) {
            source.copy(Bitmap.Config.ARGB_8888, false) ?: source
        } else {
            source
        }

        val w = nonHardware.width
        val h = nonHardware.height
        if (w <= maxDimensionPx && h <= maxDimensionPx && nonHardware.config != Bitmap.Config.HARDWARE) {
            return nonHardware
        }

        val scale = maxDimensionPx.toFloat() / maxOf(w, h).toFloat()
        val targetW = (w * scale).toInt().coerceAtLeast(1)
        val targetH = (h * scale).toInt().coerceAtLeast(1)
        return nonHardware.scale(targetW, targetH)
    }

    private fun renderDrawableToSoftwareBitmap(drawable: Drawable, targetSizePx: Int): Bitmap {
        val w = drawable.intrinsicWidth.takeIf { it in 1..targetSizePx } ?: targetSizePx
        val h = drawable.intrinsicHeight.takeIf { it in 1..targetSizePx } ?: targetSizePx
        val bitmap = createBitmap(w, h)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, w, h)
        drawable.draw(canvas)
        return bitmap
    }

    companion object {
        const val MAX_CACHE_ENTRIES = 24
        const val DEFAULT_ICON_SIZE_PX = 96
    }
}
