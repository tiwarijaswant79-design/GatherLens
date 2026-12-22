package com.gatherlens.app.ui

import androidx.compose.runtime.mutableStateMapOf
import com.gatherlens.app.data.PhotoRepository
import com.gatherlens.app.data.local.PhotoEntity
import java.io.File

/**
 * Resolves Coil models for gallery thumbnails: an existing local thumbnail file first
 * (pending shots on this phone), otherwise a short-lived signed URL for the cloud thumbnail.
 */
class ThumbModelCache(private val photos: PhotoRepository) {
    private class Entry(val model: Any, val signedAt: Long)

    private val entries = mutableStateMapOf<String, Entry>()

    suspend fun sync(list: List<PhotoEntity>) {
        val now = System.currentTimeMillis()
        for (photo in list) {
            val existing = entries[photo.id]
            if (existing != null) {
                val model = existing.model
                if (model is File && model.exists() && model.length() > 0) continue
                if (model is String && now - existing.signedAt < 45 * 60_000L) continue
            }
            val local = photos.localThumbFile(photo)
            if (local != null) {
                entries[photo.id] = Entry(local, 0L)
                continue
            }
            val signed = photos.signedUrlFor(photo.thumbPath)
            if (signed != null) entries[photo.id] = Entry(signed, now)
        }
    }

    fun model(photoId: String): Any? = entries[photoId]?.model
}
