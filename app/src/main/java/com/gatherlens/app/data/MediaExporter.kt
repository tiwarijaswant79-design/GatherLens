package com.gatherlens.app.data

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

/**
 * Saves JPEG bytes into the phone's shared Pictures/GatherLens album (MediaStore).
 * Used only when explicitly requested: opt-in "keep original" or a permitted download.
 * On Android 10+ no storage permission is required. On API 26-28 the legacy
 * WRITE_EXTERNAL_STORAGE permission may be needed and failures are reported to the caller.
 */
object MediaExporter {

    fun save(context: Context, bytes: ByteArray, displayName: String): Result<String> = runCatching {
        require(bytes.isNotEmpty()) { "Empty image" }
        val webp = bytes.size >= 12 && String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF" &&
            String(bytes, 8, 4, Charsets.US_ASCII) == "WEBP"
        val mime = if (webp) "image/webp" else "image/jpeg"
        val actualName = if (webp) displayName.substringBeforeLast('.') + ".webp" else displayName
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, actualName)
                put(MediaStore.Images.Media.MIME_TYPE, mime)
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/GatherLens")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val uri = resolver.insert(collection, values) ?: throw IllegalStateException("Could not create media entry")
            resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: throw IllegalStateException("Could not open media output")
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            "Saved to Pictures/GatherLens/$actualName"
        } else {
            @Suppress("DEPRECATION")
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                "GatherLens"
            )
            if (!dir.exists() && !dir.mkdirs()) throw IllegalStateException("Could not create Pictures/GatherLens")
            val file = File(dir, actualName)
            file.writeBytes(bytes)
            MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), arrayOf(mime), null)
            "Saved to ${file.absolutePath}"
        }
    }
}
