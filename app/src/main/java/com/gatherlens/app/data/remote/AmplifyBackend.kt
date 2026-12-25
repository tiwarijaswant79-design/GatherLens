package com.gatherlens.app.data.remote

import com.gatherlens.app.data.local.BackendConfig
import com.gatherlens.app.data.local.ROLE_GUEST
import com.gatherlens.app.data.local.ROLE_HOST
import com.gatherlens.app.data.local.SessionStore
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
    if (uri.rawQuery != null || uri.rawFragment != null) return null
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

/**
 * Client for the AWS Amplify backend: Better Auth under /auth and the
 * PostgREST-compatible data API under /rest. Only the publishable key is on the
 * device; row-level security decides what the signed-in user can reach.
 */
class AmplifyBackend(
    config: BackendConfig,
    private val http: OkHttpClient,
    private val json: Json,
    private val session: SessionStore
) {
    val baseUrl: String = config.url.trim().trimEnd('/')
    private val apiKey: String = config.anonKey.trim()
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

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
        session.token = fetchToken(cookie)
        try {
            rpc("register_account", buildJsonObject { put("p_account_type", ROLE_GUEST) })
        } catch (e: CancellationException) {
            session.token = null
            throw e
        } catch (e: Exception) {
            session.token = null
            throw BackendException(
                500,
                "Your account was created, but GatherLens could not finish setting up your guest profile " +
                    "(${e.message ?: "unknown error"}). Please try again once the server is updated, or contact support."
            )
        }
        session.save(baseUrl, email, cookie, ROLE_GUEST)
    }

    suspend fun signIn(email: String, password: String) {
        val cookie = authenticate(
            "sign-in/email",
            buildJsonObject { put("email", email); put("password", password) }
        )
        session.token = fetchToken(cookie)
        val role = try {
            fetchAccountType()
        } catch (e: Exception) {
            // Do not leave a half-authenticated session behind if the role lookup failed.
            session.token = null
            throw e
        }
        session.save(baseUrl, email, cookie, role)
    }

    /**
     * Only an existing row is trusted for the role. A missing row means a legacy
     * account (host-capable), or an older deployment without the profiles migration;
     * in both cases the original host experience is preserved. Network/server errors
     * are rethrown instead of being mistaken for a legacy account.
     */
    private suspend fun fetchAccountType(): String {
        val rows = try {
            getList<AccountRoleDto>("profiles?select=account_type&limit=1")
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
            val cookie = res.headers("Set-Cookie")
                .map { it.substringBefore(';') }
                .filter { it.substringAfter('=').isNotBlank() }
                .joinToString("; ")
            if (cookie.isBlank()) throw BackendException(
                401,
                if (path.startsWith("sign-up")) {
                    "Account created, but no session started. Check your email for a verification link, then sign in."
                } else {
                    "Could not start a session. Please try signing in again."
                }
            )
            cookie
        }
    }

    suspend fun signOut() {
        runCatching {
            val cookie = session.cookieFor(baseUrl) ?: return@runCatching
            execute(base("$baseUrl/auth/sign-out").header("Cookie", cookie)
                .post("{}".toRequestBody(jsonMedia)).build())
        }
        session.clear()
    }

    private suspend fun fetchToken(cookie: String): String {
        val text = execute(base("$baseUrl/auth/token").header("Cookie", cookie).get().build())
        return runCatching {
            json.parseToJsonElement(text).jsonObject["token"]?.jsonPrimitive?.contentOrNull
        }.getOrNull() ?: throw BackendException(401, "Please sign in again.")
    }

    private suspend fun token(): String {
        session.token?.let { return it }
        val cookie = session.cookieFor(baseUrl) ?: throw BackendException(401, "Please sign in again.")
        val token = try {
            fetchToken(cookie)
        } catch (e: BackendException) {
            if (e.code == 401) session.clear()
            throw e
        }
        session.token = token
        return token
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
        try {
            execute(base("$baseUrl/rest/events?select=id&limit=1").get().build())
        } catch (e: BackendException) {
            // Visitors have no table access, so "permission denied" proves the API is there.
            if (!e.message.contains("permission denied", ignoreCase = true)) throw e
        }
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

    /** Runs a data API call with the user's token, refreshing it once after a 401. */
    private suspend fun authed(url: String, build: Request.Builder.() -> Request.Builder): JsonElement {
        suspend fun call(): String {
            val bearer = token()
            val builder = base(url).header("Authorization", "Bearer $bearer")
            return execute(builder.let(build).build())
        }
        val text = try {
            call()
        } catch (e: BackendException) {
            if (e.code != 401) throw e
            session.token = null
            call()
        }
        if (text.isBlank()) return JsonNull
        return runCatching { json.parseToJsonElement(text) }
            .getOrElse { throw BackendException(500, "Unexpected response from server.") }
    }

    private fun base(url: String): Request.Builder = Request.Builder()
        .url(url)
        .header("apikey", apiKey)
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
        .retryOnConnectionFailure(true)
        .build()
}
