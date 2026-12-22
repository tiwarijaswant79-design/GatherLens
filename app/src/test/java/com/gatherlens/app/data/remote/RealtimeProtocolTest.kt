package com.gatherlens.app.data.remote

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RealtimeProtocolTest {

    private val json = Json { ignoreUnknownKeys = true }

    private val record = """{"id":"photo-1","event_id":"event-1","member_id":"member-1","storage_path":"events/event-1/originals/photo-1.jpg","thumb_path":"events/event-1/thumbs/photo-1.jpg","bytes":54321,"width":1600,"height":1200,"sha256":"abc123","phash":"deadbeef","captured_at":"2026-12-22T00:00:00+00:00","uploaded_at":"2026-12-22T00:00:05+00:00","status":"confirmed","moment_id":null,"tags":["Ceremony","Reception"],"server_only_column":"ignored"}"""

    @Test fun joinMessageMatchesSupabaseRealtimeContract() {
        val frame = json.parseToJsonElement(
            RealtimeProtocol.joinMessage("event-1", "sb_publishable_test")
        ).jsonObject

        assertEquals("realtime:event-event-1", frame["topic"]!!.jsonPrimitive.content)
        assertEquals("phx_join", frame["event"]!!.jsonPrimitive.content)
        assertEquals("blink-join", frame["ref"]!!.jsonPrimitive.content)

        val payload = frame["payload"]!!.jsonObject
        assertEquals("sb_publishable_test", payload["access_token"]!!.jsonPrimitive.content)

        val config = payload["config"]!!.jsonObject
        val broadcast = config["broadcast"]!!.jsonObject
        assertFalse(broadcast["ack"]!!.jsonPrimitive.boolean)
        assertFalse(broadcast["self"]!!.jsonPrimitive.boolean)
        val presence = config["presence"]!!.jsonObject
        assertEquals("", presence["key"]!!.jsonPrimitive.content)
        assertFalse(presence["enabled"]!!.jsonPrimitive.boolean)
        assertFalse(config["private"]!!.jsonPrimitive.boolean)

        val changes = config["postgres_changes"]!!.jsonArray
        assertEquals(1, changes.size)
        val binding = changes[0].jsonObject
        assertEquals("INSERT", binding["event"]!!.jsonPrimitive.content)
        assertEquals("public", binding["schema"]!!.jsonPrimitive.content)
        assertEquals("photos", binding["table"]!!.jsonPrimitive.content)
        assertEquals("event_id=eq.event-1", binding["filter"]!!.jsonPrimitive.content)
    }

    @Test fun joinMessageOmitsBlankAccessToken() {
        val frame = json.parseToJsonElement(RealtimeProtocol.joinMessage("event-1", " ")).jsonObject
        val payload = frame["payload"]!!.jsonObject
        assertFalse(payload.containsKey("access_token"))
    }

    @Test fun heartbeatMessageMatchesPhoenixShape() {
        val frame = json.parseToJsonElement(RealtimeProtocol.heartbeatMessage()).jsonObject
        assertEquals("phoenix", frame["topic"]!!.jsonPrimitive.content)
        assertEquals("heartbeat", frame["event"]!!.jsonPrimitive.content)
        assertTrue(frame["payload"]!!.jsonObject.isEmpty())
        assertTrue(frame["ref"]!!.jsonPrimitive.content.isNotBlank())
    }

    @Test fun decodesControlFrames() {
        assertEquals(
            RealtimeSignal.Joined(listOf(456L)),
            RealtimeProtocol.decodeSignal(
                """{"topic":"realtime:event-event-1","event":"phx_reply","ref":"blink-join","payload":{"status":"ok","response":{"postgres_changes":[{"id":456,"event":"INSERT","schema":"public","table":"photos"}]}}}""",
                "event-1", json
            )
        )
        assertEquals(
            RealtimeSignal.Joined(emptyList()),
            RealtimeProtocol.decodeSignal(
                """{"topic":"realtime:event-event-1","event":"phx_reply","ref":"blink-join","payload":{"status":"ok","response":{}}}""",
                "event-1", json
            )
        )
        assertEquals(
            RealtimeSignal.JoinRejected,
            RealtimeProtocol.decodeSignal(
                """{"topic":"realtime:event-event-1","event":"phx_reply","ref":"blink-join","payload":{"status":"error","response":{"reason":"Unable to subscribe"}}}""",
                "event-1", json
            )
        )
        assertEquals(
            RealtimeSignal.HeartbeatAck,
            RealtimeProtocol.decodeSignal(
                """{"topic":"phoenix","event":"phx_reply","ref":"blink-hb","payload":{"status":"ok","response":{}}}""",
                "event-1", json
            )
        )
        assertEquals(
            RealtimeSignal.ChannelFailed,
            RealtimeProtocol.decodeSignal(
                """{"topic":"realtime:event-event-1","event":"phx_error","payload":{}}""",
                "event-1", json
            )
        )
        assertEquals(
            RealtimeSignal.ChannelFailed,
            RealtimeProtocol.decodeSignal(
                """{"topic":"realtime:event-event-1","event":"phx_close","payload":{}}""",
                "event-1", json
            )
        )
        assertEquals(
            RealtimeSignal.SubscriptionReady,
            RealtimeProtocol.decodeSignal(
                """{"topic":"realtime:event-event-1","event":"system","payload":{"message":"Subscribed to PostgreSQL","status":"ok","extension":"postgres_changes","channel":"main"}}""",
                "event-1", json
            )
        )
        assertEquals(
            RealtimeSignal.SubscriptionFailed,
            RealtimeProtocol.decodeSignal(
                """{"topic":"realtime:event-event-1","event":"system","payload":{"message":"Subscription insert failed","status":"error","extension":"postgres_changes","channel":"main"}}""",
                "event-1", json
            )
        )

        // Unrelated frames must not disturb the session.
        assertNull(RealtimeProtocol.decodeSignal("""{"topic":"phoenix","event":"phx_close"}""", "event-1", json))
        assertNull(
            RealtimeProtocol.decodeSignal(
                """{"topic":"realtime:event-event-1","event":"phx_reply","ref":"other-push","payload":{"status":"error"}}""",
                "event-1", json
            )
        )
        assertNull(
            RealtimeProtocol.decodeSignal(
                """{"event":"system","payload":{"extension":"system","status":"error"}}""",
                "event-1", json
            )
        )
        assertNull(
            RealtimeProtocol.decodeSignal(
                """{"event":"system","payload":{"extension":"postgres_changes","status":"timeout"}}""",
                "event-1", json
            )
        )
    }

    @Test fun decodesPostgresChangesV1Shape() {
        val frame = """{"topic":"realtime:event-event-1","event":"postgres_changes","ref":null,"payload":{"data":{"schema":"public","table":"photos","type":"INSERT","commit_timestamp":"2026-12-22T00:00:06Z","record":$record,"old_record":null,"columns":[{"name":"id","type":"uuid"}],"errors":null},"ids":[123]}}"""
        val signal = RealtimeProtocol.decodeSignal(frame, "event-1", json)
        assertTrue(signal is RealtimeSignal.PhotoInsert)
        val insert = signal as RealtimeSignal.PhotoInsert
        assertEquals(listOf(123L), insert.ids)
        val photo = insert.photo

        assertEquals("photo-1", photo.id)
        assertEquals("event-1", photo.eventId)
        assertEquals("member-1", photo.memberId)
        assertEquals("events/event-1/originals/photo-1.jpg", photo.storagePath)
        assertEquals("events/event-1/thumbs/photo-1.jpg", photo.thumbPath)
        assertEquals(54321L, photo.bytes)
        assertEquals(1600, photo.width)
        assertEquals(1200, photo.height)
        assertEquals("abc123", photo.sha256)
        assertEquals("deadbeef", photo.phash)
        assertEquals("2026-12-22T00:00:00+00:00", photo.capturedAt)
        assertEquals("2026-12-22T00:00:05+00:00", photo.uploadedAt)
        assertEquals("confirmed", photo.status)
        assertNull(photo.momentId)
        assertEquals(listOf("Ceremony", "Reception"), photo.tags)
    }

    @Test fun decodesNewerAndPayloadLevelShapes() {
        val newShape = """{"event":"postgres_changes","payload":{"data":{"eventType":"INSERT","new":$record}}}"""
        val fallbackShape = """{"event":"postgres_changes","payload":{"type":"INSERT","record":$record}}"""

        val fromNew = RealtimeProtocol.decodeSignal(newShape, "event-1", json)
        val fromFallback = RealtimeProtocol.decodeSignal(fallbackShape, "event-1", json)

        assertTrue(fromNew is RealtimeSignal.PhotoInsert)
        assertTrue(fromFallback is RealtimeSignal.PhotoInsert)
        val newInsert = fromNew as RealtimeSignal.PhotoInsert
        val fallbackInsert = fromFallback as RealtimeSignal.PhotoInsert
        assertEquals("photo-1", newInsert.photo.id)
        assertEquals("photo-1", fallbackInsert.photo.id)
        assertEquals(emptyList<Long>(), newInsert.ids)
        assertEquals(emptyList<Long>(), fallbackInsert.ids)
    }

    @Test fun ignoresNonInsertsOtherEventsAndMalformedFrames() {
        val update = """{"event":"postgres_changes","payload":{"data":{"type":"UPDATE","record":$record}}}"""
        val otherEvent = """{"event":"postgres_changes","payload":{"data":{"type":"INSERT","record":${record.replace("event-1", "event-2")}}}}}"""
        val delete = """{"event":"postgres_changes","payload":{"data":{"type":"DELETE","old_record":$record}}}"""
        val missingId = """{"event":"postgres_changes","payload":{"data":{"type":"INSERT","record":{"event_id":"event-1"}}}}"""

        assertNull(RealtimeProtocol.decodeSignal(update, "event-1", json))
        assertNull(RealtimeProtocol.decodeSignal(otherEvent, "event-1", json))
        assertNull(RealtimeProtocol.decodeSignal(delete, "event-1", json))
        assertNull(RealtimeProtocol.decodeSignal(missingId, "event-1", json))
        assertNull(RealtimeProtocol.decodeSignal("not json", "event-1", json))
        assertNull(RealtimeProtocol.decodeSignal("""{"event":"postgres_changes","payload":{}}""", "event-1", json))
    }
}
