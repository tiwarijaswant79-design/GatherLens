package com.gatherlens.app.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

/**
 * Turns a CameraX capture into:
 *  - an oriented full-resolution JPEG (capped at ~3000px long side to survive low-RAM phones)
 *  - a 512px thumbnail shown instantly in the live gallery
 *  - SHA-256 (exact duplicate guard) and a 64-bit perceptual dHash (near-duplicate clusters)
 */
class PhotoProcessor {

    data class Processed(
        val fullJpeg: ByteArray,
        val thumbJpeg: ByteArray, // WebP thumbnail bytes; logical legacy .jpg path retained
        val width: Int,
        val height: Int,
        val sha256: String,
        val pHash: String
    )

    fun process(source: File): Processed {
        val orientation = runCatching {
            ExifInterface(source.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(source.absolutePath, bounds)
        var sample = 1
        val rawMax = maxOf(bounds.outWidth, bounds.outHeight)
        while (rawMax / (sample * 2) >= MAX_DIMENSION) sample *= 2

        val decoded = BitmapFactory.decodeFile(
            source.absolutePath,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
        ) ?: throw IllegalStateException("Could not decode captured photo")

        val rotation = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        val needsMirror = orientation == ExifInterface.ORIENTATION_FLIP_HORIZONTAL ||
            orientation == ExifInterface.ORIENTATION_FLIP_VERTICAL
        val oriented: Bitmap = if (rotation != 0f || needsMirror) {
            val matrix = Matrix()
            if (rotation != 0f) matrix.postRotate(rotation)
            if (needsMirror) matrix.postScale(-1f, 1f)
            Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        } else {
            decoded
        }

        val fullBytes: ByteArray = if (rotation == 0f && !needsMirror) {
            source.readBytes()
        } else {
            ByteArrayOutputStream().use { out ->
                oriented.compress(Bitmap.CompressFormat.JPEG, 92, out)
                out.toByteArray()
            }
        }

        val thumbScale = THUMB_MAX.toFloat() / maxOf(oriented.width, oriented.height).toFloat()
        val thumbBitmap = if (thumbScale < 1f) {
            Bitmap.createScaledBitmap(
                oriented,
                (oriented.width * thumbScale).toInt().coerceAtLeast(1),
                (oriented.height * thumbScale).toInt().coerceAtLeast(1),
                true
            )
        } else {
            oriented
        }
        val thumbBytes = ByteArrayOutputStream().use { out ->
            @Suppress("DEPRECATION")
            val format = if (android.os.Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
            check(thumbBitmap.compress(format, 82, out)) { "Could not encode thumbnail" }
            out.toByteArray()
        }

        val sha = sha256Hex(fullBytes)
        val phash = dHashHex(oriented)
        val w = oriented.width
        val h = oriented.height

        if (thumbBitmap !== oriented) thumbBitmap.recycle()
        if (oriented !== decoded) oriented.recycle()
        decoded.recycle()

        return Processed(fullBytes, thumbBytes, w, h, sha, phash)
    }

    private fun dHashHex(bitmap: Bitmap): String {
        val small = Bitmap.createScaledBitmap(bitmap, 9, 8, true)
        val pixels = IntArray(9 * 8)
        small.getPixels(pixels, 0, 9, 0, 0, 9, 8)
        var hash = 0L
        var bit = 0
        for (y in 0 until 8) {
            for (x in 0 until 8) {
                val left = luminance(pixels[y * 9 + x])
                val right = luminance(pixels[y * 9 + x + 1])
                if (left > right) hash = hash or (1L shl bit)
                bit++
            }
        }
        if (small !== bitmap) small.recycle()
        return hash.toULong().toString(16).padStart(16, '0')
    }

    private fun luminance(pixel: Int): Int {
        val r = (pixel shr 16) and 0xFF
        val g = (pixel shr 8) and 0xFF
        val b = pixel and 0xFF
        return (r * 299 + g * 587 + b * 114) / 1000
    }

    companion object {
        const val MAX_DIMENSION = 3000
        const val THUMB_MAX = 512

        fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            return digest.joinToString("") { "%02x".format(it) }
        }

        /** Hamming distance between two 16-char hex dHashes. */
        fun hamming(a: String?, b: String?): Int {
            if (a.isNullOrBlank() || b.isNullOrBlank() || a.length != 16 || b.length != 16) return 64
            return try {
                java.lang.Long.bitCount(
                    java.lang.Long.parseUnsignedLong(a, 16) xor java.lang.Long.parseUnsignedLong(b, 16)
                )
            } catch (e: Exception) {
                64
            }
        }
    }
}
