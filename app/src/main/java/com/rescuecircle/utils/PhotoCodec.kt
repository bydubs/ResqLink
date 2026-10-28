package com.rescuecircle.utils

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import java.io.ByteArrayOutputStream

/**
 * Report photos live inside the report document as a small Base64 JPEG (no Storage bucket needed,
 * and it queues offline with the rest of the report). Kept under the `photo` size cap in firestore.rules.
 */
object PhotoCodec {
    private const val MAX_SIDE = 800
    private const val MAX_CHARS = 400_000

    /** shortcut: ignores EXIF rotation, so a sideways gallery photo stays sideways; add ExifInterface if it matters. */
    fun encode(cr: ContentResolver, uri: Uri): String? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_SIDE * 2) sample *= 2
        val raw = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
        raw?.let { bmp ->
            val scale = MAX_SIDE.toFloat() / maxOf(bmp.width, bmp.height)
            val out = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) else bmp
            var quality = 70
            var text: String
            do {
                val bytes = ByteArrayOutputStream().also { out.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
                text = Base64.encodeToString(bytes, Base64.NO_WRAP)
                quality -= 15
            } while (text.length > MAX_CHARS && quality > 10)
            text.takeIf { it.length <= MAX_CHARS }
        }
    } catch (e: Exception) { null }

    fun decode(photo: String): Bitmap? = try {
        Base64.decode(photo, Base64.NO_WRAP).let { BitmapFactory.decodeByteArray(it, 0, it.size) }
    } catch (e: Exception) { null }
}
