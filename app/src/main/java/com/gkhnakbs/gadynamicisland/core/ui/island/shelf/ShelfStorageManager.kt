package com.gkhnakbs.gadynamicisland.core.ui.island.shelf

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.view.DragEvent
import android.view.View
import android.webkit.MimeTypeMap
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.FileProvider
import androidx.core.graphics.scale
import com.gkhnakbs.gadynamicisland.core.ui.island.core.IslandServiceBridge
import com.gkhnakbs.gadynamicisland.core.ui.island.core.IslandWindowController
import com.gkhnakbs.gadynamicisland.core.ui.island.core.ShelfControlActions
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandEventOrchestrator
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Immutable
data class ShelfItem(
    val id: String,
    val label: String,
    val mimeType: String,
    val cachedFile: File? = null,
    val textContent: String? = null,
    val thumbnail: ImageBitmap? = null,
    val createdAtMillis: Long = System.currentTimeMillis()
)

/**
 * Modül 1: Notch Shelf (Çentik Sepeti / Pano & Dosya Havuzu) Yöneticisi:
 * - Kalıcı Dosya Önbelleği: Dış uygulamalardan gelen geçici content:// URI izinlerinin ölmesini
 *   engellemek için dosyaları cacheDir/notch_shelf dizinine kopyalar ve 160x160 Software Bitmap
 *   thumbnail üretir.
 * - Uyarı #1 Koruması: ClipData içine asla ham Bitmap koymaz (TransactionTooLargeException önlemi);
 *   yalnızca kendi FileProvider URI'miz üzerinden servis eder.
 * - Global Drag IN / Drag OUT (DRAG_FLAG_GLOBAL | DRAG_FLAG_GLOBAL_URI_READ) ve
 *   Android 10+ Pano "Focus-Pulse" (25ms odak darbesi) mekanizmasını yönetir.
 */
class ShelfStorageManager(
    private val context: Context,
    private val orchestrator: IslandEventOrchestrator,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) : ShelfControlActions {
    private val shelfDir: File by lazy {
        File(context.cacheDir, SHELF_CACHE_DIR_NAME).apply {
            if (!exists()) mkdirs()
        }
    }

    private val _itemsFlow = MutableStateFlow<List<ShelfItem>>(emptyList())
    val itemsFlow: StateFlow<List<ShelfItem>> = _itemsFlow.asStateFlow()

    @Volatile
    private var lastCopiedClipboardSignature: Int = 0

    @Volatile
    private var isDragOverActive: Boolean = false

    /**
     * Dış uygulamalardan (ACTION_SEND veya Global Drag-and-Drop) gelen geçici content:// URI'yi
     * cacheDir/notch_shelf dizinine kopyalar ve 160x160 Software Bitmap thumbnail oluşturur.
     */
    suspend fun ingestExternalUri(
        sourceUri: Uri,
        customLabel: String? = null
    ): ShelfItem? = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            val mimeType = resolver.getType(sourceUri) ?: "application/octet-stream"
            val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType) ?: "bin"
            val itemId = "shelf_${UUID.randomUUID().toString().take(8)}"
            val destFile = File(shelfDir, "$itemId.$ext")

            resolver.openInputStream(sourceUri)?.use { input ->
                FileOutputStream(destFile).use { output ->
                    input.copyTo(output, bufferSize = 16 * 1024)
                }
            } ?: return@runCatching null

            val thumbnail = if (mimeType.startsWith("image/")) {
                decodeSoftwareThumbnail160(destFile)
            } else {
                null
            }

            val displayLabel = customLabel?.takeIf { it.isNotBlank() }
                ?: sourceUri.lastPathSegment?.substringAfterLast('/')
                ?: "Dosya (${ext.uppercase()})"

            val newItem = ShelfItem(
                id = itemId,
                label = displayLabel,
                mimeType = mimeType,
                cachedFile = destFile,
                thumbnail = thumbnail
            )
            prependAndSyncItem(newItem)
            newItem
        }.getOrNull()
    }

    /**
     * Metin veya pano öğesini (veya metin dosyası olarak önbelleğe alınan veriyi) sepete ekler.
     */
    suspend fun ingestTextItem(
        text: String,
        label: String = "Kopyalanan Metin"
    ): ShelfItem? = withContext(Dispatchers.IO) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return@withContext null

        val itemId = "shelf_txt_${UUID.randomUUID().toString().take(8)}"
        val destFile = File(shelfDir, "$itemId.txt")
        runCatching {
            destFile.writeText(trimmed, Charsets.UTF_8)
        }

        val preview = trimmed.replace('\n', ' ').take(36)
        val newItem = ShelfItem(
            id = itemId,
            label = preview.ifEmpty { label },
            mimeType = ClipDescription.MIMETYPE_TEXT_PLAIN,
            cachedFile = destFile,
            textContent = trimmed,
            thumbnail = null
        )
        prependAndSyncItem(newItem)
        newItem
    }

    /**
     * Uyarı #1 (Do Not Touch): ClipData içine ASLA ham Bitmap koymaz!
     * Dosyaları yalnızca kendi FileProvider URI'miz üzerinden servis eder.
     */
    fun buildOutboundClipData(item: ShelfItem): ClipData? {
        val file = item.cachedFile
        if (file != null && file.exists() && item.mimeType != ClipDescription.MIMETYPE_TEXT_PLAIN) {
            val authority = "${context.packageName}$FILE_PROVIDER_AUTHORITY_SUFFIX"
            val contentUri = runCatching {
                FileProvider.getUriForFile(context, authority, file)
            }.getOrNull() ?: return null

            return ClipData.newUri(context.contentResolver, item.label, contentUri)
        }

        val text = item.textContent
        if (!text.isNullOrEmpty()) {
            return ClipData.newPlainText(item.label, text)
        }
        return null
    }

    /**
     * Global Drag OUT: Adadan WhatsApp, Gmail veya diğer uygulamalara sürükleme başlatır.
     * View.DRAG_FLAG_GLOBAL or View.DRAG_FLAG_GLOBAL_URI_READ bayraklarını bağlar.
     */
    override fun startGlobalDragOut(sourceView: View, item: ShelfItem): Boolean {
        val clipData = buildOutboundClipData(item) ?: return false
        val shadowBuilder = View.DragShadowBuilder(sourceView)
        val flags = View.DRAG_FLAG_GLOBAL or
            View.DRAG_FLAG_GLOBAL_URI_READ or
            View.DRAG_FLAG_OPAQUE

        return sourceView.startDragAndDrop(clipData, shadowBuilder, item, flags)
    }

    /**
     * Global Drag IN: Kullanıcı Chrome veya Galeri'de bir öğeyi tuttuğu anda adanın bunu
     * algılayıp otomatik genişlemesini ve bırakıldığında (ACTION_DROP) sepete kaydetmesini sağlar.
     */
    fun createGlobalDragTargetListener(): View.OnDragListener {
        return View.OnDragListener { _, event ->
            when (event.action) {
                DragEvent.ACTION_DRAG_STARTED -> {
                    val desc = event.clipDescription
                    val supported = desc != null && (
                        desc.hasMimeType("image/*") ||
                            desc.hasMimeType("text/*") ||
                            desc.hasMimeType("*/*")
                        )
                    if (supported) {
                        setDragOverState(true)
                    }
                    supported
                }

                DragEvent.ACTION_DRAG_ENTERED -> {
                    setDragOverState(true)
                    true
                }

                DragEvent.ACTION_DRAG_LOCATION -> true

                DragEvent.ACTION_DRAG_EXITED -> {
                    true
                }

                DragEvent.ACTION_DROP -> {
                    setDragOverState(false)
                    val clipData = event.clipData
                    if (clipData != null && clipData.itemCount > 0) {
                        val first = clipData.getItemAt(0)
                        val uri = first.uri
                        val text = first.text?.toString()
                        scope.launch {
                            if (uri != null) {
                                ingestExternalUri(uri)
                            } else if (!text.isNullOrBlank()) {
                                ingestTextItem(text)
                            }
                        }
                    }
                    true
                }

                DragEvent.ACTION_DRAG_ENDED -> {
                    setDragOverState(false)
                    true
                }

                else -> false
            }
        }
    }

    /**
     * Android 10+ Pano (Clipboard) Çözümü ("Focus-Pulse"):
     * Arka plan servislerinin panoyu okumasını engelleyen güvenlik kısıtlamasını aşmak için
     * penceredeki FLAG_NOT_FOCUSABLE bayrağını 25ms süreyle kaldırır, odak kazanıldığı karede
     * panoyu okuyup bayrağı derhal geri yükler.
     */
    fun captureClipboardWithFocusPulse(
        windowController: IslandWindowController,
        overlayView: View
    ) {
        scope.launch(Dispatchers.Main.immediate) {
            try {
                windowController.setTemporaryFocusPulse(overlayView, enableFocus = true)
                overlayView.requestFocus()
                // Pencerenin WindowManager üzerinden odak kazanması için 25ms darbe (Focus-Pulse)
                delay(FOCUS_PULSE_DURATION_MS)

                val clipboard = context.getSystemService(ClipboardManager::class.java)
                val primaryClip = if (clipboard?.hasPrimaryClip() == true) {
                    runCatching { clipboard.primaryClip }.getOrNull()
                } else {
                    null
                }

                if (primaryClip != null && primaryClip.itemCount > 0) {
                    val item = primaryClip.getItemAt(0)
                    val text = item.text?.toString()?.trim()
                    val uri = item.uri

                    if (!text.isNullOrEmpty()) {
                        val sig = text.hashCode()
                        if (sig != lastCopiedClipboardSignature) {
                            lastCopiedClipboardSignature = sig
                            withContext(Dispatchers.IO) {
                                ingestTextItem(text)
                            }
                        }
                    } else if (uri != null) {
                        val sig = uri.hashCode()
                        if (sig != lastCopiedClipboardSignature) {
                            lastCopiedClipboardSignature = sig
                            withContext(Dispatchers.IO) {
                                ingestExternalUri(uri)
                            }
                        }
                    }
                }
            } finally {
                // Odak bayrağını her koşulda derhal geri yükle (sistem kısayollarını kilitlememek için)
                windowController.setTemporaryFocusPulse(overlayView, enableFocus = false)
            }
        }
    }

    fun removeItem(itemId: String) {
        scope.launch {
            val current = _itemsFlow.value
            val target = current.find { it.id == itemId }
            target?.cachedFile?.let { file ->
                runCatching { if (file.exists()) file.delete() }
            }
            val updated = current.filterNot { it.id == itemId }
            _itemsFlow.value = updated
            IslandServiceBridge.updateShelfItems(updated)
            syncOrchestratorShelfState(updated)
        }
    }

    override fun clearShelf() {
        scope.launch {
            val current = _itemsFlow.value
            for (item in current) {
                runCatching { item.cachedFile?.delete() }
            }
            runCatching {
                shelfDir.listFiles()?.forEach { it.delete() }
            }
            _itemsFlow.value = emptyList()
            IslandServiceBridge.updateShelfItems(emptyList())
            isDragOverActive = false
            orchestrator.updateShelf(null)
        }
    }

    private fun setDragOverState(dragActive: Boolean) {
        if (isDragOverActive == dragActive) return
        isDragOverActive = dragActive
        syncOrchestratorShelfState(_itemsFlow.value)
    }

    private fun prependAndSyncItem(newItem: ShelfItem) {
        val current = _itemsFlow.value
        val combined = listOf(newItem) + current
        val trimmed = if (combined.size > MAX_SHELF_ITEMS) {
            val evicted = combined.drop(MAX_SHELF_ITEMS)
            for (old in evicted) {
                runCatching { old.cachedFile?.delete() }
            }
            combined.take(MAX_SHELF_ITEMS)
        } else {
            combined
        }
        _itemsFlow.value = trimmed
        IslandServiceBridge.updateShelfItems(trimmed)
        syncOrchestratorShelfState(trimmed)
    }

    private fun syncOrchestratorShelfState(items: List<ShelfItem>) {
        if (items.isEmpty() && !isDragOverActive) {
            orchestrator.updateShelf(null)
            return
        }

        val latest = items.firstOrNull()
        val payload = IslandPayload.NotchShelf(
            id = "notch_shelf",
            itemsCount = items.size,
            latestLabel = when {
                isDragOverActive -> "Bırakmak için sürükleyin"
                latest != null -> latest.label
                else -> "Sepet Hazır"
            },
            latestThumbnail = latest?.thumbnail,
            isDragOverActive = isDragOverActive
        )
        orchestrator.updateShelf(payload)
    }

    /**
     * Görselleri 160x160 Software Bitmap (ARGB_8888) olarak çözer;
     * Config.HARDWARE tahsisini kesin olarak engeller.
     */
    internal fun decodeSoftwareThumbnail160(file: File): ImageBitmap? {
        if (!file.exists() || file.length() <= 0L) return null
        return runCatching {
            val source = ImageDecoder.createSource(file)
            val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = false
                val w = info.size.width
                val h = info.size.height
                if (w > THUMBNAIL_SIZE_PX || h > THUMBNAIL_SIZE_PX) {
                    val scale = THUMBNAIL_SIZE_PX.toFloat() / maxOf(w, h).toFloat()
                    decoder.setTargetSize(
                        (w * scale).toInt().coerceAtLeast(1),
                        (h * scale).toInt().coerceAtLeast(1)
                    )
                }
            }
            val safeBitmap = if (bitmap.config == Bitmap.Config.HARDWARE) {
                bitmap.copy(Bitmap.Config.ARGB_8888, false)
            } else {
                bitmap
            }
            safeBitmap.asImageBitmap()
        }.recoverCatching {
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, boundsOpts)
            var sampleSize = 1
            while (
                boundsOpts.outWidth / sampleSize > THUMBNAIL_SIZE_PX * 2 ||
                boundsOpts.outHeight / sampleSize > THUMBNAIL_SIZE_PX * 2
            ) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = BitmapFactory.decodeFile(file.absolutePath, decodeOpts) ?: return@recoverCatching null
            val scaled = decoded.scale(THUMBNAIL_SIZE_PX, THUMBNAIL_SIZE_PX)
            scaled.asImageBitmap()
        }.getOrNull()
    }

    companion object {
        const val SHELF_CACHE_DIR_NAME = "notch_shelf"
        const val FILE_PROVIDER_AUTHORITY_SUFFIX = ".shelf.fileprovider"
        const val THUMBNAIL_SIZE_PX = 160
        const val MAX_SHELF_ITEMS = 12
        const val FOCUS_PULSE_DURATION_MS = 25L
    }
}
