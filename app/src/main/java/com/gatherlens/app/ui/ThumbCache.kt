package com.gatherlens.app.ui

import androidx.compose.runtime.mutableStateMapOf
import com.gatherlens.app.data.PhotoRepository
import com.gatherlens.app.data.local.PhotoEntity
import java.io.File

/**
 * Resolves Coil models for gallery thumbnails: an existing local thumbnail file first
 * (pending shots on this phone), otherwise a cached copy of the cloud thumbnail.
 */
class ThumbModelCache(private val photos: PhotoRepository) {
    private val entries = mutableStateMapOf<String, File>()

    suspend fun sync(list: List<PhotoEntity>) {
        for (photo in list) {
            if (entries[photo.id]?.exists() == true) continue
            val file = photos.localThumbFile(photo) ?: photos.cloudFile(photo.thumbPath)
            if (file != null) entries[photo.id] = file
        }
    }

    fun model(photoId: String): Any? = entries[photoId]
}
