package com.gatherlens.app.data.remote

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

enum class RealtimeState { DISCONNECTED, CONNECTING, CONNECTED }

/** Results of interpreting one frame from the Realtime websocket. */
internal sealed interface RealtimeSignal {
    data class Joined(val changeIds: List<Long>) : RealtimeSignal
    object JoinRejected : RealtimeSignal
    object HeartbeatAck : RealtimeSignal
    object ChannelFailed : RealtimeSignal
    object SubscriptionReady : RealtimeSignal
    object SubscriptionFailed : RealtimeSignal
    data class PhotoInsert(val photo: PhotoDto, val ids: List<Long>) : RealtimeSignal
}

/**
 * Pure protocol pieces of Supabase Realtime v1 (Phoenix socket + postgres_changes),
 * kept separate from networking so they can be unit tested.
 */
internal object RealtimeProtocol {
    const val JOIN_REF = "blink-join"
    private const val HEARTBEAT_REF = "blink-hb"

    fun topicFor(eventId: String): String = "realtime:event-$eventId"

    /**
     * phx_join payload shaped like supabase-js: channel config defaults plus
     * `access_token` at payload level (the public anon/publishable key).
     */
    fun joinMessage(eventId: String, accessToken: String): String = buildJsonObject {
        put("topic", topicFor(eventId))
        put("event", "phx_join")
        put("ref", JOIN_REF)
        put("payload", buildJsonObject {
            put("config", buildJsonObject {
                putJsonObject("broadcast") {
                    put("ack", false)
                    put("self", false)
                }
                putJsonObject("presence") {
                    put("key", "")
                    put("enabled", false)
                }
                put("private", false)
                putJsonArray("postgres_changes") {
                    add(buildJsonObject {
                        put("event", "INSERT")
                        put("schema", "public")
                        put("table", "photos")
                        put("filter", "event_id=eq.$eventId")
                    })
                }
            })
            if (accessToken.isNotBlank()) put("access_token", accessToken)
        })
    }.toString()

    fun heartbeatMessage(): String = buildJsonObject {
        put("topic", "phoenix")
        put("event", "heartbeat")
        put("ref", HEARTBEAT_REF)
        put("payload", buildJsonObject {})
    }.toString()

    fun decodeSignal(text: String, eventId: String, json: Json): RealtimeSignal? {
        val obj = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
        val event = obj["event"]?.jsonPrimitive?.contentOrNull ?: return null
        val msgTopic = obj["topic"]?.jsonPrimitive?.contentOrNull
        val ref = obj["ref"]?.jsonPrimitive?.contentOrNull
        val payload = obj["payload"] as? JsonObject

        return when (event) {
            "phx_reply" -> when {
                msgTopic == "phoenix" -> RealtimeSignal.HeartbeatAck
                ref == JOIN_REF -> {
                    val status = payload?.get("status")?.jsonPrimitive?.contentOrNull
                    if (status == "ok") {
                        val response = payload["response"] as? JsonObject
                        val changes = response?.get("postgres_changes") as? JsonArray
                        val ids = changes.orEmpty().mapNotNull { item ->
                            (item as? JsonObject)?.get("id")?.let { it as? JsonPrimitive }?.longOrNull
                        }
                        RealtimeSignal.Joined(ids)
                    } else {
                        RealtimeSignal.JoinRejected
                    }
                }
                else -> null
            }

            "phx_error", "phx_close" -> {
                if (msgTopic == "phoenix") null else RealtimeSignal.ChannelFailed
            }

            "system" -> {
                val extension = payload?.get("extension")?.jsonPrimitive?.contentOrNull
                val status = payload?.get("status")?.jsonPrimitive?.contentOrNull
                when {
                    extension != "postgres_changes" -> null
                    status == "ok" -> RealtimeSignal.SubscriptionReady
                    status == "error" -> RealtimeSignal.SubscriptionFailed
                    else -> null
                }
            }

            "postgres_changes" -> decodePhotoInsert(payload, eventId, json)

            else -> null
        }
    }

    private fun decodePhotoInsert(payload: JsonObject?, eventId: String, json: Json): RealtimeSignal? {
        val data = payload?.get("data") as? JsonObject
        // Realtime v1 sends data.record/data.type; newer payloads use
        // data.new/data.eventType. Accept both shapes, plus payload-level ones.
        val record = (data?.get("record") as? JsonObject)
            ?: (data?.get("new") as? JsonObject)
            ?: (payload?.get("record") as? JsonObject)
            ?: (payload?.get("new") as? JsonObject)
            ?: return null
        val type = data?.get("type")?.jsonPrimitive?.contentOrNull
            ?: data?.get("eventType")?.jsonPrimitive?.contentOrNull
            ?: payload?.get("type")?.jsonPrimitive?.contentOrNull
            ?: payload?.get("eventType")?.jsonPrimitive?.contentOrNull
            ?: "INSERT"
        if (!type.equals("INSERT", ignoreCase = true)) return null
        val dto = runCatching {
            json.decodeFromJsonElement(PhotoDto.serializer(), record)
        }.getOrNull() ?: return null
        if (dto.eventId != eventId) return null
        val ids = (payload?.get("ids") as? JsonArray).orEmpty().mapNotNull { item ->
            (item as? JsonPrimitive)?.longOrNull
        }
        return RealtimeSignal.PhotoInsert(dto, ids)
    }
}

/**
 * Supabase Realtime (Phoenix websocket protocol v1). Subscribes to INSERTs on
 * public.photos filtered to one event and re-emits them as PhotoDto.
 *
 * CONNECTED is only reported after the server acknowledges `phx_join` with
 * status "ok"; a rejected join, a silent join, or a dead heartbeat forces a
 * reconnect. Gallery screens also poll every 4 seconds, so a blocked websocket
 * degrades to a few seconds of latency instead of breaking the live gallery.
 */
class RealtimeSession(
    private val http: OkHttpClient,
    private val json: Json,
    private val socketUrl: String,
    private val accessToken: String,
    private val eventId: String
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _status = MutableStateFlow(RealtimeState.DISCONNECTED)
    val status: StateFlow<RealtimeState> = _status.asStateFlow()

    private val _photos = MutableSharedFlow<PhotoDto>(extraBufferCapacity = 64)
    val photos: SharedFlow<PhotoDto> = _photos.asSharedFlow()

    @Volatile private var closed = false
    @Volatile private var socket: WebSocket? = null
    @Volatile private var reconnectJob: Job? = null
    @Volatile private var heartbeatJob: Job? = null
    @Volatile private var joinTimeoutJob: Job? = null
    @Volatile private var awaitingHeartbeatAck = false
    @Volatile private var subscriptionIds: Set<Long> = emptySet()

    fun start() {
        if (!closed) connect()
    }

    private fun connect() {
        if (closed) return
        if (socket != null) return
        _status.value = RealtimeState.CONNECTING
        val request = Request.Builder().url(socketUrl).build()
        socket = http.newWebSocket(request, listener)
    }

    /** Drops the current socket (if any) and schedules a single reconnect. */
    private fun reconnectNow() {
        if (closed) return
        dropSocket()
        _status.value = RealtimeState.DISCONNECTED
        scheduleReconnect()
    }

    private fun dropSocket() {
        heartbeatJob?.cancel()
        heartbeatJob = null
        joinTimeoutJob?.cancel()
        joinTimeoutJob = null
        val current = socket
        socket = null
        subscriptionIds = emptySet()
        runCatching { current?.close(1000, "reconnect") }
    }

    private val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            if (closed || socket !== webSocket) {
                runCatching { webSocket.close(1000, "stale") }
                return
            }
            awaitingHeartbeatAck = false
            webSocket.send(RealtimeProtocol.joinMessage(eventId, accessToken))

            // Wait for the server's phx_join reply. No reply -> drop and retry.
            joinTimeoutJob?.cancel()
            joinTimeoutJob = scope.launch {
                delay(JOIN_TIMEOUT_MS)
                if (!closed && socket === webSocket && _status.value != RealtimeState.CONNECTED) {
                    reconnectNow()
                }
            }

            heartbeatJob?.cancel()
            heartbeatJob = scope.launch {
                while (isActive && !closed && socket === webSocket) {
                    delay(HEARTBEAT_INTERVAL_MS)
                    if (awaitingHeartbeatAck) {
                        // Server did not answer the previous heartbeat.
                        reconnectNow()
                        break
                    }
                    awaitingHeartbeatAck = true
                    runCatching { webSocket.send(RealtimeProtocol.heartbeatMessage()) }
                }
            }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (closed || socket !== webSocket) return
            handleMessage(text)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            runCatching { webSocket.close(1000, null) }
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            if (socket !== webSocket) return
            dropSocket()
            _status.value = RealtimeState.DISCONNECTED
            scheduleReconnect()
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (socket !== webSocket) return
            dropSocket()
            _status.value = RealtimeState.DISCONNECTED
            scheduleReconnect()
        }
    }

    private fun handleMessage(text: String) {
        when (val signal = RealtimeProtocol.decodeSignal(text, eventId, json)) {
            is RealtimeSignal.Joined -> {
                joinTimeoutJob?.cancel()
                joinTimeoutJob = null
                subscriptionIds = signal.changeIds.toSet()
                _status.value = RealtimeState.CONNECTED
            }

            RealtimeSignal.HeartbeatAck -> awaitingHeartbeatAck = false
            RealtimeSignal.JoinRejected, RealtimeSignal.ChannelFailed -> reconnectNow()

            // A postgres_changes binding can fail after the channel joined
            // (for example if photos is not in the publication). The server
            // retries on its own, so keep the socket and show Connecting
            // (polling continues) instead of claiming a live feed.
            RealtimeSignal.SubscriptionFailed -> _status.value = RealtimeState.CONNECTING
            RealtimeSignal.SubscriptionReady -> if (socket != null) _status.value = RealtimeState.CONNECTED

            is RealtimeSignal.PhotoInsert -> {
                val expected = subscriptionIds
                if (expected.isNotEmpty() && signal.ids.isNotEmpty() && signal.ids.none { it in expected }) {
                    // Subscription id mismatch: client/server state is out of sync.
                    reconnectNow()
                } else {
                    _photos.tryEmit(signal.photo)
                }
            }

            null -> Unit
        }
    }

    private fun scheduleReconnect() {
        if (closed) return
        if (reconnectJob?.isActive == true) return
        reconnectJob = scope.launch {
            delay(RECONNECT_DELAY_MS)
            reconnectJob = null
            if (!closed && _status.value != RealtimeState.CONNECTED) connect()
        }
    }

    fun close() {
        closed = true
        reconnectJob?.cancel()
        reconnectJob = null
        dropSocket()
        _status.value = RealtimeState.DISCONNECTED
        scope.cancel()
    }

    private companion object {
        const val JOIN_TIMEOUT_MS = 10_000L
        const val HEARTBEAT_INTERVAL_MS = 25_000L
        const val RECONNECT_DELAY_MS = 3_000L
    }
}

class RealtimeClient(private val http: OkHttpClient, private val json: Json) {
    fun open(backend: SupabaseBackend, eventId: String): RealtimeSession =
        RealtimeSession(
            http = http,
            json = json,
            socketUrl = backend.realtimeWebSocketUrl,
            accessToken = backend.apiKey,
            eventId = eventId
        ).also { it.start() }
}
