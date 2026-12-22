package com.gatherlens.app.data.remote

import com.gatherlens.app.data.local.BackendConfig
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SupabaseBackendTest {

    private val json = Json { ignoreUnknownKeys = true }
    private lateinit var server: MockWebServer
    private lateinit var backend: SupabaseBackend

    @Before fun setUp() {
        server = MockWebServer()
        server.start()
        backend = SupabaseBackend(
            BackendConfig(server.url("/").toString().trimEnd('/'), "sb_publishable_test"),
            OkHttpClient(),
            json
        )
    }

    @After fun tearDown() {
        server.shutdown()
    }

    private fun enqueue(code: Int, body: String) {
        server.enqueue(
            MockResponse()
                .setResponseCode(code)
                .setHeader("Content-Type", "application/json")
                .setBody(body)
        )
    }

    private fun take(): RecordedRequest = server.takeRequest()

    @Test fun createEventUsesPostgrestRpcShapeAndHeaders() = runBlocking {
        enqueue(
            200,
            """{"event":{"id":"e1","name":"Demo","join_token":"tok"},"join_token":"tok","member":{"id":"m1","event_id":"e1","role":"host"},"moments":[]}"""
        )
        val result = backend.createEvent(
            name = "Demo",
            hostName = "Host",
            deviceId = "dev-1",
            startAtIso = "2026-12-22T00:00:00Z",
            endAtIso = null,
            retentionDays = 90,
            downloadPolicy = "originals",
            aiOptIn = true,
            moments = listOf("Ceremony", "Reception")
        )
        assertEquals("e1", result.event.id)
        assertEquals("tok", result.joinToken)
        assertEquals("host", result.member.role)

        val request = take()
        assertEquals("POST", request.method)
        assertEquals("/rest/v1/rpc/create_event", request.path)
        assertEquals("sb_publishable_test", request.getHeader("apikey"))
        assertEquals("Bearer sb_publishable_test", request.getHeader("Authorization"))
        assertTrue(request.getHeader("Content-Type").orEmpty().startsWith("application/json"))

        val body = json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals("Demo", body["p_name"]!!.jsonPrimitive.content)
        assertEquals("Host", body["p_host_name"]!!.jsonPrimitive.content)
        assertEquals("dev-1", body["p_device_id"]!!.jsonPrimitive.content)
        assertEquals("2026-12-22T00:00:00Z", body["p_start_at"]!!.jsonPrimitive.content)
        assertEquals("90", body["p_retention_days"]!!.jsonPrimitive.content)
        assertEquals("originals", body["p_download_policy"]!!.jsonPrimitive.content)
        assertEquals("true", body["p_ai_opt_in"]!!.jsonPrimitive.content)
        assertFalse(body.containsKey("p_end_at"))
        assertEquals(
            listOf("Ceremony", "Reception"),
            body["p_moments"]!!.jsonArray.map { it.jsonPrimitive.content }
        )
    }

    @Test fun signedUploadAndDownloadUrlsMatchStorageRestApi() = runBlocking {
        enqueue(200, """{"url":"/object/upload/sign/event-photos/events/e1/thumbs/p1.jpg?token=up-token"}""")
        enqueue(200, """{"Key":"event-photos/events/e1/thumbs/p1.jpg"}""")
        enqueue(200, """{"signedURL":"/object/sign/event-photos/events/e1/originals/p1.jpg?token=down-token"}""")

        val target = backend.createSignedUploadUrl("events/e1/thumbs/p1.jpg")
        assertEquals("events/e1/thumbs/p1.jpg", target.objectPath)
        assertEquals(
            "${server.url("/")}storage/v1/object/upload/sign/event-photos/events/e1/thumbs/p1.jpg?token=up-token",
            target.uploadUrl
        )
        var request = take()
        assertEquals("POST", request.method)
        assertEquals("/storage/v1/object/upload/sign/event-photos/events/e1/thumbs/p1.jpg", request.path)
        assertEquals("{}", request.body.readUtf8())

        backend.uploadToSignedUrl(target, byteArrayOf(1, 2, 3))
        request = take()
        assertEquals("PUT", request.method)
        assertEquals(
            "/storage/v1/object/upload/sign/event-photos/events/e1/thumbs/p1.jpg?token=up-token",
            request.path
        )
        assertEquals("false", request.getHeader("x-upsert"))
        assertEquals("Bearer sb_publishable_test", request.getHeader("Authorization"))
        assertTrue(request.getHeader("Content-Type").orEmpty().startsWith("image/jpeg"))

        val download = backend.createSignedDownloadUrl("events/e1/originals/p1.jpg", 3600)
        assertEquals(
            "${server.url("/")}storage/v1/object/sign/event-photos/events/e1/originals/p1.jpg?token=down-token",
            download
        )
        request = take()
        assertEquals("POST", request.method)
        assertEquals("/storage/v1/object/sign/event-photos/events/e1/originals/p1.jpg", request.path)
        assertEquals(
            "3600",
            json.parseToJsonElement(request.body.readUtf8()).jsonObject["expiresIn"]!!.jsonPrimitive.content
        )
    }

    @Test fun signedUploadUrlAddsTokenIfServerOmitsIt() = runBlocking {
        enqueue(200, """{"url":"/object/upload/sign/event-photos/events/e1/thumbs/p2.jpg","token":"only-token"}""")
        val target = backend.createSignedUploadUrl("events/e1/thumbs/p2.jpg")
        assertEquals(
            "${server.url("/")}storage/v1/object/upload/sign/event-photos/events/e1/thumbs/p2.jpg?token=only-token",
            target.uploadUrl
        )
    }

    @Test fun signedUploadTreatsDuplicateObjectAsEarlierAttempt() = runBlocking {
        // Simulates "PUT succeeded earlier but its response was lost": the
        // retry's PUT is rejected with 409 because x-upsert=false. It must not
        // push the photo to NEEDS_ATTENTION; commit_photo will confirm the row.
        enqueue(200, """{"url":"/object/upload/sign/event-photos/events/e1/thumbs/p1.jpg?token=up-token"}""")
        enqueue(409, """{"statusCode":"409","error":"Duplicate","message":"The resource already exists"}""")
        val target = backend.createSignedUploadUrl("events/e1/thumbs/p1.jpg")
        backend.uploadToSignedUrl(target, byteArrayOf(1, 2, 3))
        take()
        assertEquals("PUT", take().method)

        // Real failures (e.g. 403 RLS) must still surface.
        enqueue(200, """{"url":"/object/upload/sign/event-photos/events/e1/originals/p1.jpg?token=up-token"}""")
        enqueue(403, """{"statusCode":"403","error":"Unauthorized","message":"new row violates row-level security policy"}""")
        val original = backend.createSignedUploadUrl("events/e1/originals/p1.jpg")
        val failure = runCatching { backend.uploadToSignedUrl(original, byteArrayOf(1, 2, 3)) }.exceptionOrNull()
        assertTrue(failure is BackendException)
        assertEquals(403, (failure as BackendException).code)
        assertFalse(failure.isTransient)
    }

    @Test fun restErrorsBecomeBackendExceptionsWithTransience() = runBlocking {
        enqueue(400, """{"message":"No event matches that invite token.","code":"P0002"}""")
        val permanent = runCatching { backend.joinEvent("zzzzzzzzzzzz", "Guest", "dev-1") }.exceptionOrNull()
        assertTrue(permanent is BackendException)
        assertEquals(400, (permanent as BackendException).code)
        assertEquals("No event matches that invite token.", permanent.message)
        assertFalse(permanent.isTransient)

        enqueue(503, """{"message":"upstream unavailable"}""")
        val transient = runCatching { backend.joinEvent("zzzzzzzzzzzz", "Guest", "dev-1") }.exceptionOrNull()
        assertTrue(transient is BackendException)
        assertEquals(503, (transient as BackendException).code)
        assertTrue(transient.isTransient)
    }

    @Test fun fetchMomentsUsesSortOrderLikeTheSqlAggregation() = runBlocking {
        enqueue(200, "[]")
        assertTrue(backend.fetchMoments("e1").isEmpty())
        assertEquals(
            "/rest/v1/moments?select=*&event_id=eq.e1&order=sort_order.asc,name.asc",
            take().path
        )
    }

    @Test fun normalizeSupabaseUrlHandlesCommonPastesAndRejectsDashboard() {
        assertEquals("https://abcd.supabase.co", normalizeSupabaseUrl("https://abcd.supabase.co/"))
        assertEquals("https://abcd.supabase.co", normalizeSupabaseUrl("http://abcd.supabase.co/rest/v1/"))
        assertEquals("https://abcd.supabase.co", normalizeSupabaseUrl("https://abcd.supabase.co/storage/v1"))
        assertEquals("https://photos.example.com", normalizeSupabaseUrl("https://photos.example.com"))
        assertNull(normalizeSupabaseUrl(""))
        assertNull(normalizeSupabaseUrl("abcd.supabase.co"))
        assertNull(normalizeSupabaseUrl("https://supabase.com/dashboard/project/abcd"))
        assertNull(normalizeSupabaseUrl("https://abcd.supabase.co/dashboard"))
        assertNull(normalizeSupabaseUrl("https://abcd.supabase.co/rest/v1/events?select=*"))
    }

    @Test fun backendNormalizesLegacyHttpAndEndpointSuffix() {
        val legacy = SupabaseBackend(
            BackendConfig("http://abcd.supabase.co/rest/v1/", "sb_publishable_test"),
            OkHttpClient(),
            json
        )
        assertEquals("https://abcd.supabase.co", legacy.baseUrl)
        assertTrue(backend.baseUrl.startsWith("http://127.0.0.1:"))
    }

    @Test fun testConnectionRejectsHtmlPageEvenWhenGetIs200() = runBlocking {
        enqueue(200, "<!doctype html><html><body>Supabase dashboard</body></html>")
        val failure = runCatching { backend.testConnection() }.exceptionOrNull()
        assertTrue(failure is BackendException)
        assertEquals(502, (failure as BackendException).code)
        assertTrue(failure.message!!.contains("not like a Supabase Data API"))
        assertEquals("/rest/v1/events?select=id&limit=1", take().path)
    }

    @Test fun testConnectionAcceptsDataApiJsonArray() = runBlocking {
        enqueue(200, """[{"id":"e1"}]""")
        backend.testConnection()
        assertEquals("/rest/v1/events?select=id&limit=1", take().path)
    }

    @Test fun rpc405ExplainsUrlAndReadOnlyCauses() = runBlocking {
        enqueue(405, "Method Not Allowed")
        val failure = runCatching {
            backend.createEvent(
                name = "Demo", hostName = "Host", deviceId = "dev-1",
                startAtIso = "2026-12-22T00:00:00Z", endAtIso = null,
                retentionDays = 90, downloadPolicy = "originals",
                aiOptIn = false, moments = emptyList()
            )
        }.exceptionOrNull()
        assertNotNull(failure)
        assertTrue(failure is BackendException)
        assertEquals(405, (failure as BackendException).code)
        assertTrue(failure.message!!.contains("HTTP 405"))
        assertTrue(failure.message!!.contains("Project URL"))
        assertTrue(failure.message!!.contains("read-only"))
    }
}
