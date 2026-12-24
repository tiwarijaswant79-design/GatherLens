package com.gatherlens.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface EventDao {
    @Query("SELECT * FROM events ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<EventEntity>>

    @Query("SELECT * FROM events WHERE id = :id")
    fun observeById(id: String): Flow<EventEntity?>

    @Query("SELECT * FROM events WHERE id = :id")
    suspend fun getById(id: String): EventEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(event: EventEntity)

    @Query("DELETE FROM events WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface MemberDao {
    @Query(
        "SELECT * FROM members WHERE eventId = :eventId ORDER BY " +
            "CASE role WHEN 'host' THEN 0 WHEN 'co-host' THEN 1 WHEN 'viewer' THEN 3 ELSE 2 END, joinedAt ASC"
    )
    fun observeByEvent(eventId: String): Flow<List<MemberEntity>>

    @Query("SELECT * FROM members WHERE eventId = :eventId")
    suspend fun getByEvent(eventId: String): List<MemberEntity>

    @Query("SELECT * FROM members WHERE id = :id")
    suspend fun getById(id: String): MemberEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(members: List<MemberEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(member: MemberEntity)

    @Query("UPDATE members SET pendingCount = :pending WHERE id = :id")
    suspend fun updatePending(id: String, pending: Int)

    @Query("DELETE FROM members WHERE eventId = :eventId")
    suspend fun deleteByEvent(eventId: String)
}

@Dao
interface PhotoDao {
    @Query(
        "SELECT * FROM photos WHERE eventId = :eventId AND status NOT IN ('REMOVED','HIDDEN','AWAITING_APPROVAL') " +
            "ORDER BY capturedAt DESC"
    )
    fun observeGallery(eventId: String): Flow<List<PhotoEntity>>

    @Query("SELECT * FROM photos WHERE eventId = :eventId ORDER BY capturedAt DESC")
    fun observeAll(eventId: String): Flow<List<PhotoEntity>>

    @Query(
        "SELECT * FROM photos WHERE eventId = :eventId AND status IN ('HIDDEN','REMOVED') " +
            "ORDER BY capturedAt DESC"
    )
    fun observeModerated(eventId: String): Flow<List<PhotoEntity>>

    @Query(
        "SELECT * FROM photos WHERE eventId = :eventId AND isMine = 1 ORDER BY capturedAt DESC LIMIT :limit"
    )
    fun observeMineRecent(eventId: String, limit: Int): Flow<List<PhotoEntity>>

    @Query("SELECT * FROM photos WHERE eventId = :eventId")
    suspend fun getAllByEventOnce(eventId: String): List<PhotoEntity>

    @Query("SELECT * FROM photos WHERE id = :id")
    suspend fun getById(id: String): PhotoEntity?

    @Query("SELECT * FROM photos WHERE eventId = :eventId AND status = 'NEEDS_ATTENTION'")
    suspend fun getNeedsAttention(eventId: String): List<PhotoEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(photo: PhotoEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(photos: List<PhotoEntity>)

    @Query("UPDATE photos SET status = :status, lastError = :error WHERE id = :id")
    suspend fun updateState(id: String, status: String, error: String?)

    @Query("UPDATE photos SET status = :status WHERE id = :id")
    suspend fun updateStatus(id: String, status: String)

    @Query(
        "UPDATE photos SET status = 'CONFIRMED', uploadedAt = :uploadedAt, lastError = NULL, " +
            "localFullPath = NULL WHERE id = :id"
    )
    suspend fun markConfirmed(id: String, uploadedAt: Long)

    @Query("UPDATE photos SET status = 'QUEUED', lastError = NULL WHERE eventId = :eventId AND status = 'NEEDS_ATTENTION'")
    suspend fun resetNeedsAttention(eventId: String)

    @Query("DELETE FROM photos WHERE eventId = :eventId")
    suspend fun deleteByEvent(eventId: String)
}

@Dao
interface UploadJobDao {
    @Query("SELECT * FROM upload_jobs WHERE eventId = :eventId ORDER BY createdAt ASC")
    suspend fun getByEvent(eventId: String): List<UploadJobEntity>

    @Query("SELECT * FROM upload_jobs ORDER BY createdAt ASC")
    suspend fun getAll(): List<UploadJobEntity>

    @Query("SELECT * FROM upload_jobs WHERE eventId = :eventId ORDER BY createdAt ASC")
    fun observeByEvent(eventId: String): Flow<List<UploadJobEntity>>

    @Query("SELECT * FROM upload_jobs")
    fun observeAll(): Flow<List<UploadJobEntity>>

    @Query("SELECT * FROM upload_jobs WHERE photoId = :photoId")
    suspend fun getJob(photoId: String): UploadJobEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(job: UploadJobEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(jobs: List<UploadJobEntity>)

    @Query("DELETE FROM upload_jobs WHERE photoId = :photoId")
    suspend fun delete(photoId: String)

    @Query("DELETE FROM upload_jobs WHERE eventId = :eventId")
    suspend fun deleteByEvent(eventId: String)

    @Query("UPDATE upload_jobs SET attempts = 0, state = 'QUEUED', lastError = NULL WHERE eventId = :eventId")
    suspend fun resetForEvent(eventId: String)

    @Query("UPDATE upload_jobs SET attempts = 0, state = 'QUEUED', lastError = NULL")
    suspend fun resetAll()
}
