package com.gatherlens.app.data.remote

import com.gatherlens.app.data.local.BackendConfig
import com.gatherlens.app.data.local.ROLE_GUEST
import com.gatherlens.app.data.local.ROLE_HOST
import com.gatherlens.app.data.local.BackendSession
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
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
import java.util.Base64
import java.util.concurrent.TimeUnit

/** Cleans a pasted backend URL. Returns null when it is not a usable https URL. */
fun normalizeBackendUrl(raw: String): String? {
    var url = raw.trim().trimEnd('/')
    for (suffix in listOf("/rest", "/auth")) url = url.removeSuffix(suffix)
    val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return null
    if (!"https".equals(uri.scheme, ignoreCase = true) || uri.host == null) return null
    if (uri.rawQuery != null || uri.rawFragment != null || uri.rawUserInfo != null || !uri.rawPath.isNullOrEmpty()) return null
    if (uri.host.endsWith(".amplifyapp.com", true) || uri.host.endsWith(".supabase.co", true)) return null
    return url
}

/**
 * Resolves the local UI role from the signed-in user's profile rows.
 * - no row: legacy account, keep host capabilities;
 * - explicit "host": host;
 * - anything else (including a malformed or missing field): guest.
 */
internal fun accountRoleFromProfileRows(rows: List<AccountRoleDto>): String {
    val row = rows.firstOrNull() ?: return ROLE_HOST
    return if (row.accountType == ROLE_HOST) ROLE_HOST else ROLE_GUEST
}

/** Only a missing profiles relation should fall back to the pre-roles behaviour. */
internal fun isMissingProfilesTableMessage(message: String): Boolean {
    val text = message.lowercase()
    val missingRelation = "does not exist" in text || "could not find" in text ||
        "schema cache" in text || "undefined table" in text
    return "profiles" in text && missingRelation
}

/** Cloudflare Worker client. All requests use the configured HTTPS origin. */
class CloudflareBackend(
    config: BackendConfig,
    private val http: OkHttpClient,
    private val json: Json,
    private val session: BackendSession
) {
    val baseUrl: String = requireNotNull(normalizeBackendUrl(config.url)) { "Invalid CLOUDFLARE_BACKEND_URL." }
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val refreshLock = Mutex()

    // ---------------------------------------------------------------- auth

    /**
     * Self-service app registration is for customers/guests: they can join
     * events, shoot and view galleries. Hosting accounts register on the website.
     * The session only becomes active after the guest role is saved, so a failed
     * setup stays on the auth screen with a readable error.
     */
    suspend fun signUp(email: String, password: String, name: String) {
        val cookie = authenticate(
            "sign-up/email",
            buildJsonObject { put("email", email); put("password", password); put("name", name) }
        )
        try {
            val bearer = fetchToken(cookie)
            val params = buildJsonObject { put("p_account_type", ROLE_GUEST) }
            bearerCall("$baseUrl/rest/rpc/register_account", bearer) { post(params.toString().toRequestBody(jsonMedia)) }
            session.save(baseUrl, email, cookie, ROLE_GUEST, bearer)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            revoke(cookie)
            throw BackendException(500, "Your account was created, but the guest profile/session could not be saved: ${e.message}. Please sign in again.")
        }
    }

    suspend fun signIn(email: String, password: String) {
        val cookie = authenticate(
            "sign-in/email",
            buildJsonObject { put("email", email); put("password", password) }
        )
        try {
            val bearer = fetchToken(cookie)
            val role = fetchAccountType(bearer)
            session.save(baseUrl, email, cookie, role, bearer)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            revoke(cookie)
            throw e
        }
    }

    private suspend fun fetchAccountType(bearer: String): String {
        val rows = try {
            decode<List<AccountRoleDto>>(parseBody(bearerCall("$baseUrl/rest/profiles?select=account_type&limit=1", bearer) { get() }))
        } catch (e: BackendException) {
            if (isMissingProfilesTableMessage(e.message)) return ROLE_HOST
            throw e
        }
        return accountRoleFromProfileRows(rows)
    }

    /** Returns the auth session cookie without activating the local session yet. */
    private suspend fun authenticate(path: String, body: JsonObject): String = withContext(Dispatchers.IO) {
        val req = base("$baseUrl/auth/$path").post(body.toString().toRequestBody(jsonMedia)).build()
        http.newCall(req).execute().use { res ->
            val text = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw errorFrom(res.code, text)
            res.headers("Set-Cookie").map { it.substringBefore(';').trim() }
                .firstOrNull { it.matches(Regex("gl_session=[a-f0-9]{64}")) }
                ?: throw BackendException(401, "Cloudflare did not start a session. Please sign in again.")
        }
    }

    private suspend fun revoke(cookie: String) {
        try {
            execute(base("$baseUrl/auth/sign-out").header("Cookie", cookie)
                .post("{}".toRequestBody(jsonMedia)).build())
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* Still clear local state if offline. */ }
    }

    suspend fun signOut() {
        val active = session.current(baseUrl)
        if (active != null) {
            session.clearIfCookie(baseUrl, active.cookie)
            revoke(active.cookie)
        } else session.clear()
    }

    private suspend fun fetchToken(cookie: String): String {
        val text = execute(base("$baseUrl/auth/token").header("Cookie", cookie).get().build())
        return runCatching {
            json.parseToJsonElement(text).jsonObject["token"]?.jsonPrimitive?.contentOrNull
        }.getOrNull() ?: throw BackendException(401, "Please sign in again.")
    }

    private suspend fun token(cookie: String, rejected: String? = null): String = refreshLock.withLock {
        val active = session.current(baseUrl)?.takeIf { it.cookie == cookie }
            ?: throw BackendException(401, "Please sign in again.")
        active.token?.takeIf { it != rejected }?.let { return@withLock it }
        val token = try {
            fetchToken(cookie)
        } catch (e: BackendException) {
            if (e.code == 401) session.clearIfCookie(baseUrl, cookie)
            throw e
        }
        if (!session.replaceToken(baseUrl, cookie, token)) throw BackendException(401, "Session changed. Please sign in again.")
        token
    }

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

    suspend fun putFile(eventId: String, path: String, bytes: ByteArray) {
        rpc("put_photo_file", buildJsonObject {
            put("p_event_id", eventId)
            put("p_path", path)
            put("p_data", Base64.getEncoder().encodeToString(bytes))
        })
    }

    suspend fun commitPhoto(
        photoId: String,
        eventId: String,
        bytes: Long,
        width: Int,
        height: Int,
        sha256: String,
        phash: String,
        capturedAtIso: String,
        momentId: String?
    ): PhotoDto = decode(rpc("commit_photo", buildJsonObject {
        put("p_photo_id", photoId)
        put("p_event_id", eventId)
        put("p_bytes", bytes)
        put("p_width", width)
        put("p_height", height)
        put("p_sha256", sha256)
        put("p_phash", phash)
        put("p_captured_at", capturedAtIso)
        if (momentId != null) put("p_moment_id", momentId)
    }))

    suspend fun moderatePhoto(photoId: String, action: String): PhotoDto =
        decode(rpc("moderate_photo", buildJsonObject { put("p_photo_id", photoId); put("p_action", action) }))

    suspend fun updatePolicy(eventId: String, retentionDays: Int, downloadPolicy: String, aiOptIn: Boolean): EventDto =
        decode(rpc("update_event_policy", buildJsonObject {
            put("p_event_id", eventId)
            put("p_retention_days", retentionDays)
            put("p_download_policy", downloadPolicy)
            put("p_ai_opt_in", aiOptIn)
        }))

    suspend fun syncPending(eventId: String, pending: Int) {
        runCatching { rpc("sync_pending", buildJsonObject { put("p_event_id", eventId); put("p_pending", pending) }) }
    }

    suspend fun setApprovalRules(eventId: String, members: Boolean, uploads: Boolean) {
        rpc("set_approval_rules", buildJsonObject {
            put("p_event_id", eventId); put("p_members", members); put("p_uploads", uploads)
        })
    }

    /** action is "approve" or "remove". */
    suspend fun setMemberStatus(memberId: String, action: String) {
        rpc("set_member_status", buildJsonObject { put("p_member_id", memberId); put("p_action", action) })
    }

    suspend fun deleteEvent(eventId: String) {
        rpc("delete_event", buildJsonObject { put("p_event_id", eventId) })
    }

    // ---------------------------------------------------------------- reads

    suspend fun testConnection() {
        val ready = parseBody(execute(base("$baseUrl/healthz").get().build())).jsonObject["status"]?.jsonPrimitive?.contentOrNull
        if (ready != "configured") throw BackendException(503, "Cloudflare backend is not configured.")
    }

    suspend fun fetchEvent(eventId: String): EventDto? =
        getList<EventDto>("events?select=*&id=eq.${enc(eventId)}&limit=1").firstOrNull()

    suspend fun fetchMembers(eventId: String): List<MemberDto> =
        getList("members?select=*&event_id=eq.${enc(eventId)}&order=joined_at.asc")

    suspend fun fetchMoments(eventId: String): List<MomentDto> =
        getList("moments?select=*&event_id=eq.${enc(eventId)}&order=sort_order.asc,name.asc")

    suspend fun fetchPhotos(eventId: String, limit: Int = 300): List<PhotoDto> =
        getList("photos?select=*&event_id=eq.${enc(eventId)}&order=captured_at.desc&limit=$limit")

    suspend fun fetchAudit(eventId: String, limit: Int = 50): List<AuditDto> =
        getList("audit_log?select=*&event_id=eq.${enc(eventId)}&order=at.desc&limit=$limit")

    suspend fun downloadThumbnails(paths: List<String>): Map<String, ByteArray> {
        require(paths.size in 1..12)
        val params = buildJsonObject { putJsonArray("paths") { paths.forEach { add(it) } } }
        val rows = authed("$baseUrl/rest/thumbnails") { post(params.toString().toRequestBody(jsonMedia)) }.jsonObject
        return rows.mapValues { (_, value) -> Base64.getDecoder().decode(value.jsonPrimitive.content) }
    }

    suspend fun downloadBytes(path: String): ByteArray {
        val rows = authed("$baseUrl/rest/photo_files?select=data&path=eq.${enc(path)}") { get() }.jsonArray
        val data = rows.firstOrNull()?.jsonObject?.get("data")?.jsonPrimitive?.contentOrNull
            ?: throw BackendException(404, "Photo not found.")
        return Base64.getDecoder().decode(data)
    }

    // ---------------------------------------------------------------- internals

    private suspend fun rpc(name: String, params: JsonObject): JsonElement =
        authed("$baseUrl/rest/rpc/$name") { post(params.toString().toRequestBody(jsonMedia)) }

    private suspend inline fun <reified T> getList(pathAndQuery: String): List<T> =
        decode(authed("$baseUrl/rest/$pathAndQuery") { get() })

    private suspend fun bearerCall(url: String, token: String, build: Request.Builder.() -> Request.Builder): String =
        execute(base(url).header("Authorization", "Bearer $token").let(build).build())

    /** Refresh once after 401; never retry the request under a different account. */
    private suspend fun authed(url: String, build: Request.Builder.() -> Request.Builder): JsonElement {
        val cookie = session.current(baseUrl)?.cookie ?: throw BackendException(401, "Please sign in again.")
        val bearer = token(cookie)
        val text = try {
            bearerCall(url, bearer, build)
        } catch (e: BackendException) {
            if (e.code != 401) throw e
            bearerCall(url, token(cookie, bearer), build)
        }
        return parseBody(text)
    }

    private fun parseBody(text: String): JsonElement {
        if (text.isBlank()) return JsonNull
        return runCatching { json.parseToJsonElement(text) }
            .getOrElse { throw BackendException(500, "Unexpected response from server.") }
    }

    private fun base(url: String): Request.Builder = Request.Builder()
        .url(url)
        .header("Origin", baseUrl)
        .header("Accept", "application/json")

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
        val parsed = runCatching { json.decodeFromString(ErrorBody.serializer(), text) }.getOrNull()
        return BackendException(
            code,
            parsed?.message ?: parsed?.error ?: parsed?.hint ?: text.take(240).ifBlank { "Request failed ($code)" }
        )
    }

    private inline fun <reified T> decode(el: JsonElement): T =
        json.decodeFromJsonElement(kotlinx.serialization.serializer(), el)

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
}

/** Helper so call sites can build a shared client without leaking timing config. */
object HttpFactory {
    fun build(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(90, TimeUnit.SECONDS)
        .callTimeout(120, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(true)
        .build()
}
