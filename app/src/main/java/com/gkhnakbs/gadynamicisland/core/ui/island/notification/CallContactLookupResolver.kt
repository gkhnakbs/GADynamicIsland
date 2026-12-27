package com.gkhnakbs.gadynamicisland.core.ui.island.notification

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.ContactsContract
import android.util.LruCache
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.core.content.ContextCompat
import java.util.Locale

@Immutable
data class CallContactInfo(
    val displayName: String,
    val avatar: ImageBitmap? = null
)

/**
 * Doğrudan Telefon/Modem katmanından yakalanan ham telefon numaralarını (`EXTRA_INCOMING_NUMBER`)
 * cihaz rehberi kaynağından (`ContactsContract.PhoneLookup`) kişi adı ve profil fotoğrafına çözer.
 *
 * Bellek ve Performans Koruması:
 * - İzin yoksa veya numara boşsa anında `null` döner.
 * - Sonuçları 16 elemanlı `LruCache`, kayıtlı olmayan numaraları ise 32 elemanlı negatif
 *   `LruCache` içinde tutarak aynı çağrı süresince tekrarlı `ContentResolver` I/O sorgularını önler.
 */
class CallContactLookupResolver {

    private val contactCache by lazy { LruCache<String, CallContactInfo>(CONTACT_CACHE_MAX_ENTRIES) }
    private val negativeCache by lazy { LruCache<String, Boolean>(NEGATIVE_CACHE_MAX_ENTRIES) }
    private val iconCache by lazy { NotificationIconCache(maxEntries = CONTACT_CACHE_MAX_ENTRIES) }

    fun getCachedContact(rawPhoneNumber: String): CallContactInfo? {
        val lookupKey = normalizePhoneLookupKey(rawPhoneNumber.trim())
        if (lookupKey.isEmpty()) return null
        return synchronized(contactCache) { contactCache.get(lookupKey) }
    }

    fun resolveContact(context: Context, rawPhoneNumber: String): CallContactInfo? {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return null
        }

        val cleanNumber = rawPhoneNumber.trim()
        val lookupKey = normalizePhoneLookupKey(cleanNumber)
        if (cleanNumber.isEmpty() || lookupKey.isEmpty()) return null

        synchronized(contactCache) {
            contactCache.get(lookupKey)?.let { return it }
        }
        synchronized(negativeCache) {
            if (negativeCache.get(lookupKey) == true) return null
        }

        val lookupUri = Uri.withAppendedPath(
            ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
            Uri.encode(cleanNumber)
        )
        val projection = arrayOf(
            ContactsContract.PhoneLookup._ID,
            ContactsContract.PhoneLookup.LOOKUP_KEY,
            ContactsContract.PhoneLookup.DISPLAY_NAME,
            ContactsContract.PhoneLookup.PHOTO_THUMBNAIL_URI,
            ContactsContract.PhoneLookup.PHOTO_URI
        )

        val resolved = runCatching {
            context.contentResolver.query(lookupUri, projection, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val idIdx = cursor.getColumnIndex(ContactsContract.PhoneLookup._ID)
                val keyIdx = cursor.getColumnIndex(ContactsContract.PhoneLookup.LOOKUP_KEY)
                val nameIdx = cursor.getColumnIndex(ContactsContract.PhoneLookup.DISPLAY_NAME)
                val thumbIdx = cursor.getColumnIndex(ContactsContract.PhoneLookup.PHOTO_THUMBNAIL_URI)
                val photoIdx = cursor.getColumnIndex(ContactsContract.PhoneLookup.PHOTO_URI)

                val displayName = if (nameIdx >= 0) cursor.getString(nameIdx)?.trim().orEmpty() else ""
                if (displayName.isEmpty()) return@use null

                val contactId = if (idIdx >= 0) cursor.getLong(idIdx) else -1L
                val contactLookupKey = if (keyIdx >= 0) cursor.getString(keyIdx) else null
                val photoUriString = when {
                    thumbIdx >= 0 && !cursor.getString(thumbIdx).isNullOrBlank() -> cursor.getString(thumbIdx)
                    photoIdx >= 0 && !cursor.getString(photoIdx).isNullOrBlank() -> cursor.getString(photoIdx)
                    else -> null
                }

                val avatarImage = decodeContactAvatar(
                    context = context,
                    photoUriString = photoUriString,
                    contactId = contactId,
                    contactLookupKey = contactLookupKey
                )

                CallContactInfo(
                    displayName = displayName,
                    avatar = avatarImage
                )
            }
        }.getOrNull()

        if (resolved != null) {
            synchronized(contactCache) {
                contactCache.put(lookupKey, resolved)
            }
        } else {
            synchronized(negativeCache) {
                negativeCache.put(lookupKey, true)
            }
        }
        return resolved
    }

    fun resolveContactByDisplayName(context: Context, rawDisplayName: String): CallContactInfo? {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return null
        }

        val cleanName = rawDisplayName.trim()
        if (cleanName.length < 2 || !cleanName.any { it.isLetter() }) return null
        val cacheKey = "name:${cleanName.lowercase(Locale.ROOT)}"

        synchronized(contactCache) {
            contactCache.get(cacheKey)?.let { return it }
        }
        synchronized(negativeCache) {
            if (negativeCache.get(cacheKey) == true) return null
        }

        val filterUri = Uri.withAppendedPath(
            ContactsContract.Contacts.CONTENT_FILTER_URI,
            Uri.encode(cleanName)
        )
        val projection = arrayOf(
            ContactsContract.Contacts._ID,
            ContactsContract.Contacts.LOOKUP_KEY,
            ContactsContract.Contacts.DISPLAY_NAME,
            ContactsContract.Contacts.PHOTO_THUMBNAIL_URI,
            ContactsContract.Contacts.PHOTO_URI
        )

        val resolved = runCatching {
            context.contentResolver.query(filterUri, projection, null, null, null)?.use { cursor ->
                val idIdx = cursor.getColumnIndex(ContactsContract.Contacts._ID)
                val keyIdx = cursor.getColumnIndex(ContactsContract.Contacts.LOOKUP_KEY)
                val nameIdx = cursor.getColumnIndex(ContactsContract.Contacts.DISPLAY_NAME)
                val thumbIdx = cursor.getColumnIndex(ContactsContract.Contacts.PHOTO_THUMBNAIL_URI)
                val photoIdx = cursor.getColumnIndex(ContactsContract.Contacts.PHOTO_URI)

                var candidateCount = 0
                var matchedId = -1L
                var matchedLookupKey: String? = null
                var matchedName = ""
                var matchedPhotoUri: String? = null

                while (cursor.moveToNext()) {
                    val rowName = if (nameIdx >= 0) cursor.getString(nameIdx)?.trim().orEmpty() else ""
                    if (rowName.isEmpty()) continue
                    candidateCount++

                    val rowId = if (idIdx >= 0) cursor.getLong(idIdx) else -1L
                    val rowLookup = if (keyIdx >= 0) cursor.getString(keyIdx) else null
                    val rowPhoto = when {
                        thumbIdx >= 0 && !cursor.getString(thumbIdx).isNullOrBlank() -> cursor.getString(thumbIdx)
                        photoIdx >= 0 && !cursor.getString(photoIdx).isNullOrBlank() -> cursor.getString(photoIdx)
                        else -> null
                    }

                    if (rowName.equals(cleanName, ignoreCase = true)) {
                        matchedId = rowId
                        matchedLookupKey = rowLookup
                        matchedName = rowName
                        matchedPhotoUri = rowPhoto
                        break
                    } else if (candidateCount == 1 && rowName.startsWith(cleanName, ignoreCase = true)) {
                        matchedId = rowId
                        matchedLookupKey = rowLookup
                        matchedName = rowName
                        matchedPhotoUri = rowPhoto
                    } else if (candidateCount > 1) {
                        matchedName = ""
                    }
                }

                if (matchedName.isEmpty()) return@use null
                val avatarImage = decodeContactAvatar(
                    context = context,
                    photoUriString = matchedPhotoUri,
                    contactId = matchedId,
                    contactLookupKey = matchedLookupKey
                )
                CallContactInfo(
                    displayName = matchedName,
                    avatar = avatarImage
                )
            }
        }.getOrNull()

        if (resolved != null) {
            synchronized(contactCache) {
                contactCache.put(cacheKey, resolved)
            }
        } else {
            synchronized(negativeCache) {
                negativeCache.put(cacheKey, true)
            }
        }
        return resolved
    }

    private fun decodeContactAvatar(
        context: Context,
        photoUriString: String?,
        contactId: Long,
        contactLookupKey: String?
    ): ImageBitmap? {
        val rawBitmap = if (photoUriString != null) {
            runCatching {
                context.contentResolver.openInputStream(Uri.parse(photoUriString))?.use { stream ->
                    BitmapFactory.decodeStream(stream)
                }
            }.getOrNull()
        } else {
            null
        } ?: if (contactId > 0L && !contactLookupKey.isNullOrBlank()) {
            runCatching {
                val contactUri = ContactsContract.Contacts.getLookupUri(contactId, contactLookupKey)
                ContactsContract.Contacts.openContactPhotoInputStream(
                    context.contentResolver,
                    contactUri,
                    true
                )?.use { stream ->
                    BitmapFactory.decodeStream(stream)
                }
            }.getOrNull()
        } else {
            null
        } ?: return null

        return iconCache.getOrLoadFromBitmap(
            packageName = "contacts",
            rawBitmap = rawBitmap,
            targetSizePx = CONTACT_AVATAR_SIZE_PX
        )
    }

    fun clear() {
        synchronized(contactCache) { contactCache.evictAll() }
        synchronized(negativeCache) { negativeCache.evictAll() }
        iconCache.clear()
    }

    companion object {
        private const val CONTACT_CACHE_MAX_ENTRIES = 16
        private const val NEGATIVE_CACHE_MAX_ENTRIES = 32
        private const val CONTACT_AVATAR_SIZE_PX = 128

        /**
         * Rehber önbellek eşleşmesi için telefon numarasından ayırıcıları temizleyip
         * ülke kodu farklarından etkilenmeyen son-10-hane anahtarını üretir.
         */
        fun normalizePhoneLookupKey(rawNumber: String): String {
            val digits = rawNumber.filter { it.isDigit() }
            if (digits.isEmpty()) return ""
            return if (digits.length >= 10) digits.takeLast(10) else digits
        }

        /**
         * Ham GSM/SIP numarasını Dinamik Ada üzerinde okunaklı biçimde formatlar:
         * - `+905321234567` / `905321234567` -> `+90 532 123 45 67`
         * - `05321234567` / `08501234567` -> `0532 123 45 67` / `0850 123 45 67`
         * - `5321234567` -> `0532 123 45 67`
         * - `4440333` -> `444 03 33`
         */
        fun formatPhoneNumberForDisplay(rawNumber: String): String {
            val trimmed = rawNumber.trim()
            if (trimmed.isEmpty()) return ""
            if (trimmed.any { it.isLetter() }) return trimmed

            val hasPlus = trimmed.startsWith("+")
            val digits = trimmed.filter { it.isDigit() }
            if (digits.isEmpty()) return trimmed

            return when {
                digits.startsWith("90") && digits.length == 12 -> {
                    "+90 ${digits.substring(2, 5)} ${digits.substring(5, 8)} ${digits.substring(8, 10)} ${digits.substring(10, 12)}"
                }
                !hasPlus && digits.startsWith("0") && digits.length == 11 -> {
                    "${digits.substring(0, 4)} ${digits.substring(4, 7)} ${digits.substring(7, 9)} ${digits.substring(9, 11)}"
                }
                !hasPlus && digits.length == 10 &&
                    (digits.startsWith("5") || digits.startsWith("8") || digits.startsWith("2") || digits.startsWith("3") || digits.startsWith("4")) -> {
                    "0${digits.substring(0, 3)} ${digits.substring(3, 6)} ${digits.substring(6, 8)} ${digits.substring(8, 10)}"
                }
                !hasPlus && digits.length == 7 && digits.startsWith("444") -> {
                    "${digits.substring(0, 3)} ${digits.substring(3, 5)} ${digits.substring(5, 7)}"
                }
                hasPlus && digits.length == 11 && digits.startsWith("1") -> {
                    "+1 ${digits.substring(1, 4)} ${digits.substring(4, 7)} ${digits.substring(7, 11)}"
                }
                hasPlus && digits.length in 7..15 -> {
                    val countryPart = digits.take(2)
                    val rest = digits.drop(2).chunked(3).joinToString(" ")
                    if (rest.isNotEmpty()) "+$countryPart $rest" else "+$digits"
                }
                else -> trimmed
            }
        }
    }
}
