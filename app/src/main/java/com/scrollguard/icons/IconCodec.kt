package com.scrollguard.icons

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import java.io.ByteArrayOutputStream
import java.security.MessageDigest

/**
 * Bounded app-icon thumbnails for child → parent icon sync. Strict limits on both sides:
 * encoded bytes (also enforced by firestore.rules) and decoded dimensions, so a malformed or
 * hostile payload can never allocate a large bitmap on the parent device.
 */
object IconCodec {
    const val SIZE_PX = 48
    const val MAX_ENCODED_BYTES = 8 * 1024
    const val MAX_DECODED_PX = 128

    /** 48×48 PNG of [d], or null if it cannot be rendered within [MAX_ENCODED_BYTES]. */
    fun encode(d: Drawable): ByteArray? = try {
        val bmp = Bitmap.createBitmap(SIZE_PX, SIZE_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        d.setBounds(0, 0, SIZE_PX, SIZE_PX)
        d.draw(canvas)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        out.toByteArray().takeIf { it.size in 1..MAX_ENCODED_BYTES }
    } catch (e: Exception) {
        null
    }

    /** Stable content fingerprint: first 16 hex chars of SHA-256. */
    fun fingerprint(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).take(8).joinToString("") { "%02x".format(it) }

    /** Decodes [bytes] only if they are within the encoded and decoded size limits. */
    fun decode(bytes: ByteArray?): Bitmap? {
        if (bytes == null || bytes.isEmpty() || bytes.size > MAX_ENCODED_BYTES) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth !in 1..MAX_DECODED_PX || bounds.outHeight !in 1..MAX_DECODED_PX) return null
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (e: Exception) {
            null
        }
    }
}
