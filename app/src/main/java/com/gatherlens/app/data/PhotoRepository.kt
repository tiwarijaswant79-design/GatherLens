package com.gatherlens.app.data

import android.content.Context
import com.gatherlens.app.data.local.EventDao
import com.gatherlens.app.data.local.LocalVault
import com.gatherlens.app.data.local.MemberDao
import com.gatherlens.app.data.local.PhotoDao
import com.gatherlens.app.data.local.PhotoEntity
import com.gatherlens.app.data.local.PhotoStatus
import com.gatherlens.app.data.local.UploadJobDao
import com.gatherlens.app.data.remote.PhotoDto
import com.gatherlens.app.data.remote.CloudflareBackend
import com.gatherlens.app.util.parseIsoMillis
import kotlinx.coroutines.flow.Flow
import java.io.File

class PhotoRepository(
    context: Context,
    private val eventDao: EventDao,
    private val memberDao: MemberDao,
    private val photoDao: PhotoDao,
    private val jobDao: UploadJobDao,
    private val vault: LocalVault,
    private val backendProvider: suspend () -> CloudflareBackend?
) {
    private val appContext = context.applicationContext
    private val thumbCacheDir = File(appContext.cacheDir, "thumbs").apply { mkdirs() }
    private val viewCacheDir = File(appContext.cacheDir, "view").apply { mkdirs() }

    fun observeGallery(eventId: String): Flow<List<PhotoEntity>> = photoDao.observeGallery(eventId)
    fun observeAll(eventId: String): Flow<List<PhotoEntity>> = photoDao.observeAll(eventId)
    fun observeModerated(eventId: String): Flow<List<PhotoEntity>> = photoDao.observeModerated(eventId)
    fun observeMineRecent(eventId: String, limit: Int = 12): Flow<List<PhotoEntity>> =
        photoDao.observeMineRecent(eventId, limit)

    /**
     * Pulls confirmed/hidden/removed photos from the server and merges them into Room.
     * Local queued shots that are not on the server yet are never touched.
     */
    suspend fun refresh(eventId: String): Result<Unit> = runCatching {
        val backend = backendProvider() ?: return@runCatching
        val event = eventDao.getById(eventId) ?: return@runCatching
        val remote = backend.fetchPhotos(eventId)
        val members = memberDao.getByEvent(eventId).associateBy { it.id }
        val existing = photoDao.getAllByEventOnce(eventId).associateBy { it.id }

        val toUpsert = remote.map { dto ->
            val ex = existing[dto.id]
            val mine = dto.memberId == event.myMemberId
            val status = mapRemoteStatus(dto.status)
            if (mine && ex != null && PhotoStatus.isPending(ex.status) && (status == PhotoStatus.CONFIRMED || status == PhotoStatus.AWAITING_APPROVAL)) {
                // The upload finished on the server (for example just before the app was killed).
                ex.localFullPath?.let { vault.delete(it) }
                vault.delete(vault.newThumbPath(dto.id))
                jobDao.delete(dto.id)
            }
            val thumbPath = when {
                ex?.localThumbPath != null && File(ex.localThumbPath).exists() -> ex.localThumbPath
                mine -> File(thumbCacheDir, "${dto.id}.jpg").takeIf { it.exists() }?.absolutePath
                else -> null
            }
            dto.toEntity(
                contributor = members[dto.memberId]?.displayName ?: ex?.contributorName ?: "Guest",
                isMine = mine,
                localThumbPath = thumbPath
            )
        }
        if (toUpsert.isNotEmpty()) photoDao.upsertAll(toUpsert)
        // Row-level security no longer returns other people's hidden photos, so drop them here.
        if (remote.size < 300) {
            val ids = remote.mapTo(HashSet()) { it.id }
            existing.values
                .filter { it.id !in ids && (it.status == PhotoStatus.CONFIRMED || it.status == PhotoStatus.AWAITING_APPROVAL) }
                .forEach { photoDao.updateStatus(it.id, PhotoStatus.REMOVED) }
        }
    }

    private fun mapRemoteStatus(status: String): String = when (status.lowercase()) {
        "hidden" -> PhotoStatus.HIDDEN
        "removed" -> PhotoStatus.REMOVED
        "pending" -> PhotoStatus.AWAITING_APPROVAL
        else -> PhotoStatus.CONFIRMED
    }

    private fun PhotoDto.toEntity(contributor: String, isMine: Boolean, localThumbPath: String?): PhotoEntity =
        PhotoEntity(
            id = id,
            eventId = eventId,
            memberId = memberId,
            contributorName = contributor,
            storagePath = storagePath,
            thumbPath = thumbPath,
            bytes = bytes,
            width = width,
            height = height,
            sha256 = sha256,
            pHash = phash.orEmpty(),
            capturedAt = parseIsoMillis(capturedAt) ?: System.currentTimeMillis(),
            uploadedAt = parseIsoMillis(uploadedAt),
            status = mapRemoteStatus(status),
            momentId = momentId,
            tags = tags.joinToString(","),
            isMine = isMine,
            localFullPath = null,
            localThumbPath = localThumbPath,
            lastError = null
        )

    /** Batch thumbnail fetch; each returned path was authorized by server-side RLS. */
    suspend fun cloudThumbFiles(paths: List<String>): Map<String, File> {
        val distinct = paths.distinct().filter { it.isNotBlank() }
        val result = mutableMapOf<String, File>()
        val missing = distinct.filter { path ->
            val file = File(viewCacheDir, path.replace('/', '_'))
            if (file.exists() && file.length() > 0) { result[path] = file; false } else true
        }
        val backend = backendProvider() ?: return result
        for (batch in missing.chunked(12)) {
            try {
                val data = backend.downloadThumbnails(batch)
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    data.forEach { (path, bytes) ->
                        if (path in batch && bytes.isNotEmpty()) {
                            val file = File(viewCacheDir, path.replace('/', '_'))
                            file.writeBytes(bytes)
                            result[path] = file
                        }
                    }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // R2 storage may not be configured yet; retry on next gallery synchronization.
            }
        }
        return result
    }

    /** Downloads a cloud photo once into the cache and returns the file. */
    suspend fun cloudFile(path: String): File? {
        val file = File(viewCacheDir, path.replace('/', '_'))
        if (file.exists() && file.length() > 0) return file
        val backend = backendProvider() ?: return null
        return runCatching {
            val bytes = backend.downloadBytes(path)
            file.apply { writeBytes(bytes) }
        }.getOrNull()
    }

    /**
     * Returns a Coil-loadable model for the full-size photo:
     * decrypted local file while pending, cached cloud copy once uploaded.
     */
    suspend fun resolveDisplayModel(photo: PhotoEntity): Any? {
        val localFull = photo.localFullPath
        if (!localFull.isNullOrBlank()) {
            val decrypted = runCatching {
                vault.decryptToFile(localFull, File(viewCacheDir, "${photo.id}.jpg"))
            }.getOrNull()
            if (decrypted != null) return decrypted
        }
        val path = photo.storagePath.ifBlank { photo.thumbPath }
        return cloudFile(path)
    }

    suspend fun localThumbFile(photo: PhotoEntity): File? {
        val path = photo.localThumbPath ?: return null
        val file = File(path)
        return file.takeIf { it.exists() && it.length() > 0 }
    }

    suspend fun moderate(actorMemberId: String, photoId: String, action: String): Result<PhotoDto> = runCatching {
        val backend = backendProvider() ?: throw IllegalStateException("Backend not configured.")
        val dto = backend.moderatePhoto(photoId, action)
        val newStatus = mapRemoteStatus(dto.status)
        photoDao.updateStatus(photoId, newStatus)
        dto
    }

    suspend fun reportLocalPending(eventId: String, memberId: String, pending: Int) {
        runCatching {
            memberDao.updatePending(memberId, pending)
            backendProvider()?.syncPending(eventId, pending)
        }
    }

    /**
     * Downloads a photo following the event's download policy (originals / thumbnails / none).
     * Host and co-hosts can always download originals.
     */
    suspend fun downloadToGallery(
        photo: PhotoEntity,
        actorRole: String,
        downloadPolicy: String
    ): Result<String> = runCatching {
        val effective = if (actorRole == "host" || actorRole == "co-host") "originals" else downloadPolicy
        if (effective == "none") {
            throw IllegalStateException("The host has turned downloads off for this event.")
        }
        val bytes: ByteArray = if (effective == "originals" && !photo.localFullPath.isNullOrBlank()) {
            vault.readEncrypted(photo.localFullPath)
        } else {
            val backend = backendProvider() ?: throw IllegalStateException("Backend not configured.")
            val path = if (effective == "thumbnails") photo.thumbPath else photo.storagePath
            backend.downloadBytes(path)
        }
        val name = "GatherLens_${photo.capturedAt}.jpg"
        MediaExporter.save(appContext, bytes, name).getOrThrow()
    }
}
