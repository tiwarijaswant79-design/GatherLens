package com.gatherlens.app.data

import android.content.Context
import com.gatherlens.app.data.local.EventDao
import com.gatherlens.app.data.local.LocalVault
import com.gatherlens.app.data.local.MemberDao
import com.gatherlens.app.data.local.PhotoDao
import com.gatherlens.app.data.local.PhotoEntity
import com.gatherlens.app.data.local.PhotoStatus
import com.gatherlens.app.data.local.SettingsStore
import com.gatherlens.app.data.local.UploadJobDao
import com.gatherlens.app.data.local.UploadJobEntity
import com.gatherlens.app.data.remote.BackendException
import com.gatherlens.app.data.remote.CloudflareBackend
import com.gatherlens.app.util.parseIsoMillis
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.UUID

/**
 * Capture -> encrypted vault -> authenticated Worker/R2 upload (thumbnail first, then original)
 * -> idempotent metadata commit -> delete local full-res copy.
 *
 * The photo only becomes CONFIRMED (and visible in the live gallery) after the server
 * confirms the metadata write; bytes and metadata together are the source of truth.
 */
class UploadEngine(
    context: Context,
    private val eventDao: EventDao,
    private val memberDao: MemberDao,
    private val photoDao: PhotoDao,
    private val jobDao: UploadJobDao,
    private val settings: SettingsStore,
    private val vault: LocalVault,
    private val processor: PhotoProcessor,
    private val scheduler: UploadScheduler,
    private val backendProvider: suspend () -> CloudflareBackend?
) {
    private val appContext = context.applicationContext
    private val thumbCacheDir = File(appContext.cacheDir, "thumbs").apply { mkdirs() }
    private val mutex = Mutex()

    private enum class Outcome { DONE, RETRY, ATTENTION }

    private class PermanentUploadException(message: String) : Exception(message)

    suspend fun enqueueCaptured(
        eventId: String,
        memberId: String,
        tempFile: File,
        momentId: String?
    ): Result<PhotoEntity> = runCatching {
        val event = eventDao.getById(eventId) ?: throw IllegalStateException("Event not found on this phone.")
        if (event.status != "active") throw IllegalStateException("This event is closed, so new shots cannot be uploaded.")
        val member = memberDao.getById(memberId) ?: throw IllegalStateException("Your guest profile is missing. Re-join the event.")
        if (member.status == "pending") {
            throw IllegalStateException("Waiting for the host to approve you before you can upload photos.")
        }
        if (member.status != "active") {
            throw IllegalStateException("You are not an active member of this event, so new shots are blocked.")
        }
        val keepOriginal = settings.current().keepOriginal

        val processed = withContext(Dispatchers.Default) { processor.process(tempFile) }

        val photoId = UUID.randomUUID().toString()
        val fullVaultPath = vault.newFullPath(photoId)
        val thumbVaultPath = vault.newThumbPath(photoId)
        val thumbCache = File(thumbCacheDir, "$photoId.jpg")
        val now = System.currentTimeMillis()

        withContext(Dispatchers.IO) {
            vault.writeEncrypted(fullVaultPath, processed.fullJpeg)
            vault.writeEncrypted(thumbVaultPath, processed.thumbJpeg)
            thumbCache.writeBytes(processed.thumbJpeg)
        }

        val entity = PhotoEntity(
            id = photoId,
            eventId = eventId,
            memberId = memberId,
            contributorName = member.displayName,
            storagePath = "events/$eventId/originals/$photoId.jpg",
            thumbPath = "events/$eventId/thumbs/$photoId.jpg",
            bytes = processed.fullJpeg.size.toLong(),
            width = processed.width,
            height = processed.height,
            sha256 = processed.sha256,
            pHash = processed.pHash,
            capturedAt = now,
            uploadedAt = null,
            status = PhotoStatus.QUEUED,
            momentId = momentId,
            tags = "",
            isMine = true,
            localFullPath = fullVaultPath,
            localThumbPath = thumbCache.absolutePath,
            lastError = null
        )
        photoDao.upsert(entity)
        jobDao.upsert(
            UploadJobEntity(
                photoId = photoId,
                eventId = eventId,
                memberId = memberId,
                createdAt = now,
                state = PhotoStatus.QUEUED
            )
        )

        runCatching { if (tempFile.exists()) tempFile.delete() }
        if (keepOriginal) {
            runCatching { MediaExporter.save(appContext, processed.fullJpeg, "GatherLens_${now}.jpg") }
        }

        scheduler.schedule()
        reportPending(eventId, memberId)
        entity
    }

    suspend fun recoverPending() {
        runCatching {
            if (jobDao.getAll().isNotEmpty()) scheduler.schedule()
        }
    }

    suspend fun retryAll(eventId: String) {
        photoDao.resetNeedsAttention(eventId)
        jobDao.resetForEvent(eventId)
        val event = eventDao.getById(eventId)
        if (event != null) reportPending(eventId, event.myMemberId)
        scheduler.scheduleNow()
    }

    suspend fun retryAllPending() {
        val events = jobDao.getAll().map { it.eventId }.distinct()
        events.forEach { eventId ->
            photoDao.resetNeedsAttention(eventId)
            eventDao.getById(eventId)?.let { reportPending(eventId, it.myMemberId) }
        }
        jobDao.resetAll()
        if (events.isNotEmpty()) scheduler.scheduleNow()
    }

    /**
     * Processes every pending job. Returns true when transient failures remain and
     * WorkManager should retry with backoff.
     */
    suspend fun processAllPending(): Boolean = mutex.withLock {
        var needsRetry = false
        while (true) {
            val jobs = jobDao.getAll().filter { it.state != PhotoStatus.NEEDS_ATTENTION }
            if (jobs.isEmpty()) break
            val backend = backendProvider() ?: break
            var hadTransientFailure = false
            for (job in jobs) {
                val fresh = jobDao.getJob(job.photoId) ?: continue
                when (processOne(fresh, backend)) {
                    Outcome.RETRY -> hadTransientFailure = true
                    else -> Unit
                }
            }
            if (hadTransientFailure) {
                needsRetry = true
                break
            }
            val remaining = jobDao.getAll().filter { it.state != PhotoStatus.NEEDS_ATTENTION }
            if (remaining.isEmpty()) break
            // Loop once more to pick up jobs that were queued while this pass was running.
            if (remaining.size == jobs.size && remaining.all { r -> jobs.any { it.photoId == r.photoId && it.attempts == r.attempts && it.state == r.state } }) break
        }
        needsRetry || jobDao.getAll().any { it.state != PhotoStatus.NEEDS_ATTENTION }
    }

    private suspend fun processOne(job: UploadJobEntity, backend: CloudflareBackend): Outcome = withContext(Dispatchers.IO) {
        val photo = photoDao.getById(job.photoId)
        if (photo == null) {
            jobDao.delete(job.photoId)
            return@withContext Outcome.DONE
        }
        if (photo.status == PhotoStatus.CONFIRMED) {
            jobDao.delete(job.photoId)
            return@withContext Outcome.DONE
        }
        if (photo.status == PhotoStatus.NEEDS_ATTENTION || job.state == PhotoStatus.NEEDS_ATTENTION) {
            jobDao.upsert(job.copy(state = PhotoStatus.NEEDS_ATTENTION))
            return@withContext Outcome.ATTENTION
        }
        if (job.attempts >= MAX_ATTEMPTS) {
            return@withContext markAttention(photo, job, job.attempts, "Upload failed after $MAX_ATTEMPTS attempts: ${job.lastError ?: "network error"}")
        }
        val event = eventDao.getById(job.eventId)
            ?: return@withContext markAttention(photo, job, job.attempts, "Event no longer exists on this phone.")
        if (event.status != "active") {
            return@withContext markAttention(photo, job, job.attempts, "Event is closed. This shot was kept as needs-attention.")
        }
        val member = memberDao.getById(photo.memberId)
        if (member?.status == "pending") {
            return@withContext markAttention(photo, job, job.attempts, "Waiting for host approval before upload. Retry after you are approved.")
        }
        if (member?.status != "active") {
            return@withContext markAttention(photo, job, job.attempts, "You are not an active member of this event, so this shot cannot be uploaded.")
        }

        val attempt = job.attempts + 1
        val workingJob = job.copy(attempts = attempt, state = PhotoStatus.UPLOADING, lastError = null)
        jobDao.upsert(workingJob)
        photoDao.updateState(photo.id, PhotoStatus.UPLOADING, null)

        try {
            val thumbBytes = readThumbBytes(photo)
            val fullPath = photo.localFullPath ?: throw PermanentUploadException("The temporary local copy is missing.")
            val fullBytes = runCatching { vault.readEncrypted(fullPath) }
                .getOrElse { throw PermanentUploadException("Could not read the encrypted local copy.") }

            backend.putFile(photo.eventId, photo.thumbPath, thumbBytes)
            backend.putFile(photo.eventId, photo.storagePath, fullBytes)

            photoDao.updateState(photo.id, PhotoStatus.UPLOADED, null)
            jobDao.upsert(workingJob.copy(state = PhotoStatus.UPLOADED))

            // 3. Idempotent metadata commit. Same photoId on retries cannot create a duplicate.
            val committed = backend.commitPhoto(
                photoId = photo.id,
                eventId = photo.eventId,
                bytes = photo.bytes,
                width = photo.width,
                height = photo.height,
                sha256 = photo.sha256,
                phash = photo.pHash,
                capturedAtIso = Instant.ofEpochMilli(photo.capturedAt).toString(),
                momentId = photo.momentId
            )

            // 4. Cloud confirmed both bytes and metadata -> zero-gallery cleanup.
            val uploadedAt = parseIsoMillis(committed.uploadedAt) ?: System.currentTimeMillis()
            photoDao.markConfirmed(photo.id, uploadedAt)
            if (committed.status == "pending") photoDao.updateStatus(photo.id, PhotoStatus.AWAITING_APPROVAL)
            vault.delete(fullPath)
            vault.delete(vault.newThumbPath(photo.id))
            jobDao.delete(photo.id)
            reportPending(photo.eventId, photo.memberId)
            Outcome.DONE
        } catch (e: CancellationException) {
            throw e
        } catch (e: PermanentUploadException) {
            markAttention(photo, workingJob, attempt, e.message ?: "Permanent upload failure")
        } catch (e: BackendException) {
            if (e.isTransient) {
                transientFailure(photo, workingJob, attempt, e.message)
            } else {
                markAttention(photo, workingJob, attempt, e.message)
            }
        } catch (e: IOException) {
            transientFailure(photo, workingJob, attempt, e.message ?: "Network unavailable")
        } catch (e: Exception) {
            markAttention(photo, workingJob, attempt, e.message ?: "Unexpected upload error")
        }
    }

    private suspend fun readThumbBytes(photo: PhotoEntity): ByteArray {
        val cache = photo.localThumbPath?.let { File(it) }
        if (cache != null && cache.exists() && cache.length() > 0) return cache.readBytes()
        val vaultThumb = vault.newThumbPath(photo.id)
        return runCatching { vault.readEncrypted(vaultThumb) }
            .getOrElse { throw PermanentUploadException("The local thumbnail is missing.") }
    }

    private suspend fun transientFailure(photo: PhotoEntity, job: UploadJobEntity, attempt: Int, message: String): Outcome {
        return if (attempt >= MAX_ATTEMPTS) {
            markAttention(photo, job, attempt, message)
        } else {
            photoDao.updateState(photo.id, PhotoStatus.QUEUED, message)
            jobDao.upsert(job.copy(attempts = attempt, state = PhotoStatus.QUEUED, lastError = message))
            reportPending(photo.eventId, photo.memberId)
            Outcome.RETRY
        }
    }

    private suspend fun markAttention(photo: PhotoEntity, job: UploadJobEntity, attempt: Int, message: String): Outcome {
        photoDao.updateState(photo.id, PhotoStatus.NEEDS_ATTENTION, message)
        jobDao.upsert(job.copy(attempts = attempt, state = PhotoStatus.NEEDS_ATTENTION, lastError = message))
        reportPending(photo.eventId, photo.memberId)
        return Outcome.ATTENTION
    }

    /** Keeps members.pending_count fresh so the host dashboard can show "2 photos still pending". */
    private suspend fun reportPending(eventId: String, memberId: String) {
        runCatching {
            val pending = jobDao.getByEvent(eventId).size
            memberDao.updatePending(memberId, pending)
            backendProvider()?.syncPending(eventId, pending)
        }
    }

    companion object {
        const val MAX_ATTEMPTS = 8
    }
}
