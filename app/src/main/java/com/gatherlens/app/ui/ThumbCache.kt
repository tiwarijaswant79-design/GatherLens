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
        val ids = list.mapTo(HashSet()) { it.id }
        entries.keys.toList().filter { it !in ids }.forEach { entries.remove(it) }
        val missing = list.filter { entries[it.id]?.exists() != true }
        for (chunk in missing.chunked(12)) {
            val remote = mutableListOf<PhotoEntity>()
            for (photo in chunk) {
                val local = photos.localThumbFile(photo)
                if (local != null) entries[photo.id] = local else remote.add(photo)
            }
            val files = photos.cloudThumbFiles(remote.map { it.thumbPath })
            remote.forEach { photo -> files[photo.thumbPath]?.let { entries[photo.id] = it } }
        }
    }

    fun model(photoId: String): Any? = entries[photoId]
}
