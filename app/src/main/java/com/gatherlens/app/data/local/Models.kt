package com.gatherlens.app.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

object PhotoStatus {
    const val QUEUED = "QUEUED"
    const val UPLOADING = "UPLOADING"
    const val UPLOADED = "UPLOADED"
    const val CONFIRMED = "CONFIRMED"
    const val NEEDS_ATTENTION = "NEEDS_ATTENTION"
    const val HIDDEN = "HIDDEN"
    const val REMOVED = "REMOVED"
    const val AWAITING_APPROVAL = "AWAITING_APPROVAL"

    val PENDING = setOf(QUEUED, UPLOADING, UPLOADED)
    fun isPending(status: String): Boolean = status in PENDING
}

@Entity(tableName = "events")
data class EventEntity(
    @PrimaryKey val id: String,
    val name: String,
    val joinToken: String,
    val startAt: Long,
    val endAt: Long?,
    val retentionDays: Int,
    val downloadPolicy: String,
    val aiOptIn: Boolean,
    val status: String,
    val myRole: String,
    val myMemberId: String,
    val hostName: String?,
    val momentsJson: String,
    val createdAt: Long,
    val syncedAt: Long
)

@Entity(tableName = "members", indices = [Index("eventId")])
data class MemberEntity(
    @PrimaryKey val id: String,
    val eventId: String,
    val displayName: String,
    val role: String,
    val deviceId: String,
    val status: String,
    val pendingCount: Int,
    val joinedAt: Long
)

@Entity(tableName = "photos", indices = [Index("eventId")])
data class PhotoEntity(
    @PrimaryKey val id: String,
    val eventId: String,
    val memberId: String,
    val contributorName: String,
    val storagePath: String,
    val thumbPath: String,
    val bytes: Long,
    val width: Int,
    val height: Int,
    val sha256: String,
    val pHash: String,
    val capturedAt: Long,
    val uploadedAt: Long?,
    val status: String,
    val momentId: String?,
    val tags: String,
    val isMine: Boolean,
    val localFullPath: String?,
    val localThumbPath: String?,
    val lastError: String?
)

@Entity(tableName = "upload_jobs")
data class UploadJobEntity(
    @PrimaryKey val photoId: String,
    val eventId: String,
    val memberId: String,
    val attempts: Int = 0,
    val lastError: String? = null,
    val createdAt: Long,
    val state: String = PhotoStatus.QUEUED
)
