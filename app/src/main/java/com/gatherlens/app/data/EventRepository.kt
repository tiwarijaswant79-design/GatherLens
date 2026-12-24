package com.gatherlens.app.data

import com.gatherlens.app.data.local.EventDao
import com.gatherlens.app.data.local.EventEntity
import com.gatherlens.app.data.local.MemberDao
import com.gatherlens.app.data.local.MemberEntity
import com.gatherlens.app.data.local.PhotoDao
import com.gatherlens.app.data.local.SettingsStore
import com.gatherlens.app.data.local.UploadJobDao
import com.gatherlens.app.data.remote.AuditDto
import com.gatherlens.app.data.remote.EventDto
import com.gatherlens.app.data.remote.JoinEventResult
import com.gatherlens.app.data.remote.MemberDto
import com.gatherlens.app.data.remote.MomentDto
import com.gatherlens.app.data.remote.SupabaseBackend
import com.gatherlens.app.util.joinTokenFromQr
import com.gatherlens.app.util.parseInviteQr
import com.gatherlens.app.util.parseIsoMillis
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Instant

fun MemberDto.toEntity(): MemberEntity = MemberEntity(
    id = id,
    eventId = eventId,
    displayName = displayName,
    role = role,
    deviceId = deviceId,
    status = status,
    pendingCount = pendingCount,
    joinedAt = parseIsoMillis(joinedAt) ?: System.currentTimeMillis()
)

fun decodeMoments(json: Json, momentsJson: String): List<MomentDto> =
    runCatching { json.decodeFromString<List<MomentDto>>(momentsJson) }.getOrDefault(emptyList())

class EventRepository(
    private val eventDao: EventDao,
    private val memberDao: MemberDao,
    private val photoDao: PhotoDao,
    private val jobDao: UploadJobDao,
    private val settings: SettingsStore,
    private val json: Json,
    private val backendProvider: suspend () -> SupabaseBackend?
) {
    fun observeEvents(): Flow<List<EventEntity>> = eventDao.observeAll()
    fun observeEvent(id: String): Flow<EventEntity?> = eventDao.observeById(id)
    fun observeMembers(eventId: String): Flow<List<MemberEntity>> = memberDao.observeByEvent(eventId)

    suspend fun createEvent(
        name: String,
        hostName: String,
        startAt: Long,
        endAt: Long?,
        retentionDays: Int,
        downloadPolicy: String,
        aiOptIn: Boolean,
        moments: List<String>
    ): Result<EventEntity> = runCatching {
        val backend = backendProvider()
            ?: throw IllegalStateException("Backend not configured. Open Settings and add your Supabase URL and anon key.")
        val deviceId = settings.ensureDeviceId()
        val result = backend.createEvent(
            name = name.trim(),
            hostName = hostName.trim(),
            deviceId = deviceId,
            startAtIso = Instant.ofEpochMilli(startAt).toString(),
            endAtIso = endAt?.let { Instant.ofEpochMilli(it).toString() },
            retentionDays = retentionDays,
            downloadPolicy = downloadPolicy,
            aiOptIn = aiOptIn,
            moments = moments.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        )
        val event = result.event
        val entity = EventEntity(
            id = event.id,
            name = event.name,
            joinToken = result.joinToken.ifBlank { event.joinToken },
            startAt = parseIsoMillis(event.startAt) ?: startAt,
            endAt = parseIsoMillis(event.endAt) ?: endAt,
            retentionDays = event.retentionDays,
            downloadPolicy = event.downloadPolicy,
            aiOptIn = event.aiOptIn,
            status = event.status,
            myRole = result.member.role,
            myMemberId = result.member.id,
            hostName = hostName.trim(),
            momentsJson = json.encodeToString(result.moments),
            createdAt = parseIsoMillis(event.createdAt) ?: System.currentTimeMillis(),
            syncedAt = System.currentTimeMillis()
        )
        eventDao.upsert(entity)
        memberDao.upsertAll(listOf(result.member.toEntity()))
        entity
    }

    suspend fun joinEvent(rawToken: String, displayName: String): Result<EventEntity> = runCatching {
        val invite = parseInviteQr(rawToken)
        if (invite.hasBackend) {
            settings.saveBackend(invite.supabaseUrl!!, invite.supabaseAnonKey!!)
        }
        val backend = backendProvider()
            ?: throw IllegalStateException("Backend not configured. Scan the host's QR code or open Settings to add your Supabase URL and anon key.")
        val token = invite.token
        if (token.length < 6) throw IllegalArgumentException("That does not look like a valid GatherLens invite QR or token.")
        val name = displayName.trim()
        if (name.isEmpty()) throw IllegalArgumentException("Enter a display name so guests know who shot the photo.")
        val deviceId = settings.ensureDeviceId()
        val result: JoinEventResult = backend.joinEvent(token, name, deviceId)
        val event = result.event
        val entity = EventEntity(
            id = event.id,
            name = event.name,
            joinToken = event.joinToken.ifBlank { token },
            startAt = parseIsoMillis(event.startAt) ?: System.currentTimeMillis(),
            endAt = parseIsoMillis(event.endAt),
            retentionDays = event.retentionDays,
            downloadPolicy = event.downloadPolicy,
            aiOptIn = event.aiOptIn,
            status = event.status,
            myRole = result.member.role,
            myMemberId = result.member.id,
            hostName = result.hostName ?: event.hostName,
            momentsJson = json.encodeToString(result.moments),
            createdAt = parseIsoMillis(event.createdAt) ?: System.currentTimeMillis(),
            syncedAt = System.currentTimeMillis()
        )
        eventDao.upsert(entity)
        memberDao.upsertAll(listOf(result.member.toEntity()))
        entity
    }

    /** Pulls event policy/status, members and moments for an existing local event. */
    suspend fun syncEvent(eventId: String): Result<Unit> = runCatching {
        val backend = backendProvider() ?: return@runCatching
        val local = eventDao.getById(eventId) ?: return@runCatching
        val remote: EventDto? = backend.fetchEvent(eventId)
        val members = runCatching { backend.fetchMembers(eventId) }.getOrDefault(emptyList())
        val moments = runCatching { backend.fetchMoments(eventId) }.getOrDefault(emptyList())
        if (remote != null) {
            eventDao.upsert(
                local.copy(
                    name = remote.name,
                    joinToken = remote.joinToken.ifBlank { local.joinToken },
                    startAt = parseIsoMillis(remote.startAt) ?: local.startAt,
                    endAt = parseIsoMillis(remote.endAt) ?: local.endAt,
                    retentionDays = remote.retentionDays,
                    downloadPolicy = remote.downloadPolicy,
                    aiOptIn = remote.aiOptIn,
                    status = remote.status,
                    hostName = remote.hostName ?: local.hostName,
                    momentsJson = if (moments.isNotEmpty()) json.encodeToString(moments) else local.momentsJson,
                    syncedAt = System.currentTimeMillis()
                )
            )
        }
        if (members.isNotEmpty()) memberDao.upsertAll(members.map { it.toEntity() })
    }

    suspend fun updatePolicy(
        actorMemberId: String,
        eventId: String,
        retentionDays: Int,
        downloadPolicy: String,
        aiOptIn: Boolean
    ): Result<EventEntity> = runCatching {
        val backend = backendProvider()
            ?: throw IllegalStateException("Backend not configured.")
        val dto = backend.updatePolicy(actorMemberId, eventId, retentionDays, downloadPolicy, aiOptIn)
        val local = eventDao.getById(eventId) ?: throw IllegalStateException("Event not found locally.")
        val updated = local.copy(
            retentionDays = dto.retentionDays,
            downloadPolicy = dto.downloadPolicy,
            aiOptIn = dto.aiOptIn,
            status = dto.status,
            syncedAt = System.currentTimeMillis()
        )
        eventDao.upsert(updated)
        updated
    }

    suspend fun fetchAudit(eventId: String): Result<List<AuditDto>> = runCatching {
        val backend = backendProvider() ?: error("Backend not configured.")
        backend.fetchAudit(eventId)
    }

    /**
     * Removes an event and every local row that belongs to it (photos, queued
     * upload jobs and members). This only changes this phone's database; the
     * event on the server is untouched.
     */
    suspend fun deleteLocalEvent(eventId: String): Result<Unit> = runCatching {
        jobDao.deleteByEvent(eventId)
        photoDao.deleteByEvent(eventId)
        memberDao.deleteByEvent(eventId)
        eventDao.deleteById(eventId)
    }
}
