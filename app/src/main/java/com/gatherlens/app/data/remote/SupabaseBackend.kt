package com.gatherlens.app.data.remote

import com.gatherlens.app.data.local.BackendConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class SignedUploadTarget(val uploadUrl: String, val objectPath: String)

/**
 * Cleans the Project URL pasted into Settings and rejects obvious non-API URLs.
 * Accepts http:// from an older install (upgraded to https://), trailing slashes,
 * and a copied /rest/v1, /storage/v1 or /realtime/v1 endpoint suffix. Rejects
 * dashboard/web URLs and URLs with any other path. Returns null when unusable.
 */
fun normalizeSupabaseUrl(raw: String): String? {
    var url = raw.trim()
    if (url.isEmpty()) return null
    if (url.startsWith("http://", ignoreCase = true)) {
        url = "https://" + url.substring("http://".length)
    }
    if (!url.startsWith("https://", ignoreCase = true)) return null
    url = url.trimEnd('/')
    for (suffix in listOf("/rest/v1", "/storage/v1", "/realtime/v1")) {
        if (url.endsWith(suffix, ignoreCase = true)) {
            url = url.dropLast(suffix.length).trimEnd('/')
            break
        }
    }
    val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return null
    val host = uri.host?.lowercase() ?: return null
    if (host in setOf("supabase.com", "www.supabase.com", "app.supabase.com")) return null
    if (!uri.path.isNullOrEmpty() || uri.rawQuery != null || uri.rawFragment != null) return null
    return url
}

private fun normalizeBackendUrl(raw: String): String {
    var url = raw.trim().trimEnd('/')
    for (suffix in listOf("/rest/v1", "/storage/v1", "/realtime/v1")) {
        if (url.endsWith(suffix, ignoreCase = true)) {
            url = url.dropLast(suffix.length).trimEnd('/')
            break
        }
    }
    val isLocal = url.startsWith("http://localhost", ignoreCase = true) ||
        url.startsWith("http://127.0.0.1", ignoreCase = true) ||
        url.startsWith("http://10.0.2.2", ignoreCase = true)
    if (url.startsWith("http://", ignoreCase = true) && !isLocal) {
        // OkHttp turns a redirected POST into GET, which breaks RPC with HTTP 405.
        url = "https://" + url.substring("http://".length)
    }
    return url
}

/**
 * Thin, dependency-light Supabase client:
 *  - PostgREST for data + RPC (security definer functions enforce permissions)
 *  - Storage REST API for short-lived signed upload / download URLs
 *  - Realtime websocket gives instant gallery updates (polling acts as fallback)
 *
 * Only the public anon/publishable key is ever on the device. No service-role key,
 * no JWT secret, no bytes proxied through an app server.
 */
class SupabaseBackend(
    config: BackendConfig,
    private val http: OkHttpClient,
    private val json: Json
) {
    val baseUrl: String = normalizeBackendUrl(config.url)
    /** Public anon/publishable key only; also sent as Realtime's access_token. */
    val apiKey: String = config.anonKey.trim()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val jpegMedia = "image/jpeg".toMediaType()

    val realtimeWebSocketUrl: String
        get() = "$baseUrl/realtime/v1/websocket?apikey=${enc(apiKey)}&vsn=1.0.0"

    // ---------------------------------------------------------------- RPC

    suspend fun createEvent(
        name: String,
        hostName: String,
        deviceId: String,
        startAtIso: String,
        endAtIso: String?,
        retentionDays: Int,
        downloadPolicy: String,
        aiOptIn: Boolean,
        moments: List<String>
    ): CreateEventResult {
        val params = buildJsonObject {
            put("p_name", name)
            put("p_host_name", hostName)
            put("p_device_id", deviceId)
            put("p_start_at", startAtIso)
            if (endAtIso != null) put("p_end_at", endAtIso)
            put("p_retention_days", retentionDays)
            put("p_download_policy", downloadPolicy)
            put("p_ai_opt_in", aiOptIn)
            putJsonArray("p_moments") { moments.forEach { add(it) } }
        }
        return decode(rpc("create_event", params))
    }

    suspend fun joinEvent(token: String, displayName: String, deviceId: String): JoinEventResult {
        val params = buildJsonObject {
            put("p_token", token)
            put("p_display_name", displayName)
            put("p_device_id", deviceId)
        }
        return decode(rpc("join_event", params))
    }

    suspend fun commitPhoto(
        photoId: String,
        eventId: String,
        memberId: String,
        storagePath: String,
        thumbPath: String,
        bytes: Long,
        width: Int,
        height: Int,
        sha256: String,
        phash: String,
        capturedAtIso: String,
        momentId: String?
    ): PhotoDto {
        val params = buildJsonObject {
            put("p_photo_id", photoId)
            put("p_event_id", eventId)
            put("p_member_id", memberId)
            put("p_storage_path", storagePath)
            put("p_thumb_path", thumbPath)
            put("p_bytes", bytes)
            put("p_width", width)
            put("p_height", height)
            put("p_sha256", sha256)
            put("p_phash", phash)
            put("p_captured_at", capturedAtIso)
            if (momentId != null) put("p_moment_id", momentId)
        }
        return decode(rpc("commit_photo", params))
    }

    suspend fun moderatePhoto(actorId: String, photoId: String, action: String): PhotoDto {
        val params = buildJsonObject {
            put("p_actor_id", actorId)
            put("p_photo_id", photoId)
            put("p_action", action)
        }
        return decode(rpc("moderate_photo", params))
    }

    suspend fun updatePolicy(
        actorId: String,
        eventId: String,
        retentionDays: Int,
        downloadPolicy: String,
        aiOptIn: Boolean
    ): EventDto {
        val params = buildJsonObject {
            put("p_actor_id", actorId)
            put("p_event_id", eventId)
            put("p_retention_days", retentionDays)
            put("p_download_policy", downloadPolicy)
            put("p_ai_opt_in", aiOptIn)
        }
        return decode(rpc("update_event_policy", params))
    }

    suspend fun syncPending(memberId: String, pending: Int) {
        val params = buildJsonObject {
            put("p_member_id", memberId)
            put("p_pending", pending)
        }
        runCatching { rpc("sync_pending", params) }
    }

    // ---------------------------------------------------------------- REST reads

    suspend fun testConnection() {
        val req = authBuilder("$baseUrl/rest/v1/events?select=id&limit=1").get().build()
        val text = execute(req)
        val parsed = runCatching { json.parseToJsonElement(text) }.getOrNull()
        if (parsed !is kotlinx.serialization.json.JsonArray) {
            // A web page (for example the Supabase dashboard) can answer GET 200
            // with HTML while rejecting POST with 405. Only a Data API JSON array
            // proves this is the project's API URL.
            throw BackendException(
                502,
                "That URL answered, but not like a Supabase Data API. Use the Project URL from " +
                    "Project Settings â†’ Data API (https://<project-ref>.supabase.co), not the dashboard URL."
            )
        }
    }

    suspend fun fetchEvent(eventId: String): EventDto? {
        val rows: List<EventDto> = getList("events?select=*&id=eq.${enc(eventId)}&limit=1")
        return rows.firstOrNull()
    }

    suspend fun fetchMembers(eventId: String): List<MemberDto> =
        getList("members?select=*&event_id=eq.${enc(eventId)}&order=joined_at.asc")

    suspend fun fetchMoments(eventId: String): List<MomentDto> =
        getList("moments?select=*&event_id=eq.${enc(eventId)}&order=sort_order.asc,name.asc")

    suspend fun fetchPhotos(eventId: String, limit: Int = 300): List<PhotoDto> =
        getList("photos?select=*&event_id=eq.${enc(eventId)}&order=captured_at.desc&limit=$limit")

    suspend fun fetchAudit(eventId: String, limit: Int = 50): List<AuditDto> =
        getList("audit_log?select=*&event_id=eq.${enc(eventId)}&order=at.desc&limit=$limit")

    // ---------------------------------------------------------------- Storage

    suspend fun createSignedUploadUrl(objectPath: String): SignedUploadTarget {
        val url = "$baseUrl/storage/v1/object/upload/sign/$BUCKET/${encPath(objectPath)}"
        val el = requestJson(authBuilder(url).post("{}".toRequestBody(jsonMedia)).build())
        val obj = el.jsonObject
        val raw = obj["url"]?.jsonPrimitive?.contentOrNull
            ?: obj["signedURL"]?.jsonPrimitive?.contentOrNull
            ?: throw BackendException(500, "Storage did not return a signed upload URL")
        val token = obj["token"]?.jsonPrimitive?.contentOrNull
        var full = resolveStorageUrl(raw)
        if (!token.isNullOrBlank() && !full.contains("token=")) {
            full += (if (full.contains("?")) "&" else "?") + "token=" + enc(token)
        }
        return SignedUploadTarget(full, objectPath)
    }

    suspend fun uploadToSignedUrl(target: SignedUploadTarget, bytes: ByteArray, contentType: String = "image/jpeg") {
        val media = contentType.toMediaType()
        val body = bytes.toRequestBody(media)
        val req = Request.Builder()
            .url(target.uploadUrl)
            .header("apikey", apiKey)
            .header("Authorization", "Bearer $apiKey")
            .header("x-upsert", "false")
            .put(body)
            .build()
        try {
            execute(req)
        } catch (e: BackendException) {
            // x-upsert=false makes Storage answer 409 Duplicate if the object
            // already exists. Object keys derive from the device-generated
            // photo UUID, so an existing object can only come from an earlier
            // attempt of this same upload (for example PUT succeeded but its
            // response was lost). Treat it as uploaded; commit_photo is
            // idempotent and remains the source of truth for the gallery.
            if (e.code == 409) return
            throw e
        }
    }

    suspend fun createSignedDownloadUrl(objectPath: String, expiresInSeconds: Int = 3600): String {
        val url = "$baseUrl/storage/v1/object/sign/$BUCKET/${encPath(objectPath)}"
        val body = buildJsonObject { put("expiresIn", expiresInSeconds) }.toString()
        val el = requestJson(authBuilder(url).post(body.toRequestBody(jsonMedia)).build())
        val obj = el.jsonObject
        val raw = obj["signedURL"]?.jsonPrimitive?.contentOrNull
            ?: obj["signedUrl"]?.jsonPrimitive?.contentOrNull
            ?: throw BackendException(500, "Storage did not return a signed download URL")
        return resolveStorageUrl(raw)
    }

    suspend fun downloadBytes(objectPath: String): ByteArray {
        val signed = createSignedDownloadUrl(objectPath)
        val req = Request.Builder().url(signed).header("apikey", apiKey).get().build()
        return withContext(Dispatchers.IO) {
            http.newCall(req).execute().use { response ->
                if (!response.isSuccessful) throw errorFrom(response.code, response.body?.string())
                response.body?.bytes() ?: ByteArray(0)
            }
        }
    }

    // ---------------------------------------------------------------- internals

    private suspend fun rpc(name: String, params: JsonObject): kotlinx.serialization.json.JsonElement {
        val req = authBuilder("$baseUrl/rest/v1/rpc/$name")
            .post(params.toString().toRequestBody(jsonMedia))
            .build()
        return requestJson(req)
    }

    private suspend inline fun <reified T> getList(pathAndQuery: String): List<T> {
        val req = authBuilder("$baseUrl/rest/v1/$pathAndQuery").get().build()
        val el = requestJson(req)
        return decode(el)
    }

    private fun authBuilder(url: String): Request.Builder =
        Request.Builder()
            .url(url)
            .header("apikey", apiKey)
            .header("Authorization", "Bearer $apiKey")
            .header("Accept", "application/json")

    private suspend fun requestJson(req: Request): kotlinx.serialization.json.JsonElement {
        val bodyText = execute(req)
        if (bodyText.isBlank()) return JsonNull
        return try {
            json.parseToJsonElement(bodyText)
        } catch (e: Exception) {
            throw BackendException(500, "Unexpected response from server: ${bodyText.take(200)}")
        }
    }

    private suspend fun execute(req: Request): String = withContext(Dispatchers.IO) {
        try {
            http.newCall(req).execute().use { response ->
                val text = response.body?.string() ?: ""
                if (!response.isSuccessful) throw errorFrom(response.code, text)
                text
            }
        } catch (e: BackendException) {
            throw e
        } catch (e: IOException) {
            throw BackendException(0, e.message ?: "Network unavailable")
        }
    }

    private fun errorFrom(code: Int, body: String?): BackendException {
        val text = body?.trim().orEmpty()
        val parsed = runCatching { json.decodeFromString(SupabaseErrorBody.serializer(), text) }.getOrNull()
        val detail = parsed?.message
            ?: parsed?.error_description
            ?: parsed?.error
            ?: parsed?.hint
            ?: text.take(240).ifBlank { "Request failed ($code)" }
        val message = if (code == 405) {
            "HTTP 405 Method Not Allowed. Check that Settings uses the Supabase Project URL " +
                "(https://<project-ref>.supabase.co), not the dashboard or a /rest/v1 URL, and that the " +
                "project database is not in read-only mode. Server said: $detail"
        } else {
            detail
        }
        return BackendException(code, message)
    }

    private inline fun <reified T> decode(el: kotlinx.serialization.json.JsonElement): T =
        json.decodeFromJsonElement(kotlinx.serialization.serializer(), el)

    private fun resolveStorageUrl(raw: String): String = when {
        raw.startsWith("http://") || raw.startsWith("https://") -> raw
        raw.startsWith("/storage/v1/") -> baseUrl + raw
        raw.startsWith("/") -> "$baseUrl/storage/v1$raw"
        else -> "$baseUrl/storage/v1/$raw"
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
    private fun encPath(path: String): String = path.split("/").joinToString("/") { enc(it) }

    companion object {
        const val BUCKET = "event-photos"
    }
}

/** Helper so call sites can build a shared client without leaking timing config. */
object HttpFactory {
    fun build(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(90, TimeUnit.SECONDS)
        .callTimeout(120, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()
}
