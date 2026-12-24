package com.gatherlens.app.data.remote

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class MomentDto(
    val id: String,
    val name: String,
    @SerialName("starts_at") val startsAt: String? = null,
    @SerialName("ends_at") val endsAt: String? = null
)

@Serializable
data class EventDto(
    val id: String,
    val name: String = "",
    @SerialName("join_token") val joinToken: String = "",
    @SerialName("start_at") val startAt: String? = null,
    @SerialName("end_at") val endAt: String? = null,
    @SerialName("retention_days") val retentionDays: Int = 90,
    @SerialName("download_policy") val downloadPolicy: String = "originals",
    @SerialName("ai_opt_in") val aiOptIn: Boolean = false,
    val status: String = "active",
    @SerialName("require_member_approval") val requireMemberApproval: Boolean = false,
    @SerialName("require_upload_approval") val requireUploadApproval: Boolean = false,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("host_name") val hostName: String? = null
)

@Serializable
data class MemberDto(
    val id: String,
    @SerialName("event_id") val eventId: String = "",
    @SerialName("display_name") val displayName: String = "Guest",
    val role: String = "guest",
    @SerialName("device_id") val deviceId: String = "",
    val status: String = "active",
    @SerialName("pending_count") val pendingCount: Int = 0,
    @SerialName("joined_at") val joinedAt: String? = null
)

@Serializable
data class PhotoDto(
    val id: String,
    @SerialName("event_id") val eventId: String = "",
    @SerialName("member_id") val memberId: String = "",
    @SerialName("storage_path") val storagePath: String = "",
    @SerialName("thumb_path") val thumbPath: String = "",
    val bytes: Long = 0,
    val width: Int = 0,
    val height: Int = 0,
    val sha256: String = "",
    val phash: String? = null,
    @SerialName("captured_at") val capturedAt: String? = null,
    @SerialName("uploaded_at") val uploadedAt: String? = null,
    val status: String = "confirmed",
    @SerialName("moment_id") val momentId: String? = null,
    val tags: List<String> = emptyList()
)

@Serializable
data class AuditDto(
    val id: Long? = null,
    @SerialName("event_id") val eventId: String = "",
    @SerialName("actor_id") val actorId: String? = null,
    val action: String = "",
    @SerialName("target_id") val targetId: String? = null,
    val at: String? = null
)

@Serializable
data class CreateEventResult(
    val event: EventDto,
    @SerialName("join_token") val joinToken: String = "",
    val member: MemberDto,
    val moments: List<MomentDto> = emptyList()
)

@Serializable
data class JoinEventResult(
    val event: EventDto,
    val member: MemberDto,
    val moments: List<MomentDto> = emptyList(),
    @SerialName("host_name") val hostName: String? = null
)

@Serializable
data class AccountRoleDto(
    // Unknown or missing values must never silently grant host capabilities.
    @SerialName("account_type") val accountType: String = ""
)

@Serializable
data class ErrorBody(
    val message: String? = null,
    val error: String? = null,
    val error_description: String? = null,
    val hint: String? = null,
    val details: String? = null
)

class BackendException(val code: Int, override val message: String) : Exception(message) {
    val isTransient: Boolean get() = code == 408 || code == 429 || code >= 500 || code == 0
}
