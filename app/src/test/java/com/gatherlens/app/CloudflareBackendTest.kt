package com.gatherlens.app

import com.gatherlens.app.data.local.BackendConfig
import com.gatherlens.app.data.local.BackendSession
import com.gatherlens.app.data.local.CloudflareSession
import com.gatherlens.app.data.local.ROLE_GUEST
import com.gatherlens.app.data.remote.BackendException
import com.gatherlens.app.data.remote.CloudflareBackend
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class CloudflareBackendTest {
    private val origin = "https://worker.example.test"
    private val cookie = "gl_session=" + "a".repeat(64)

    private class FakeSession : BackendSession {
        var state: CloudflareSession? = null
        var role: String? = null
        private var url: String? = null
        override fun current(baseUrl: String) = state.takeIf { url == baseUrl }
        override fun save(baseUrl: String, email: String, cookie: String, accountType: String, token: String) {
            url = baseUrl
            role = accountType
            state = CloudflareSession(cookie, token)
        }
        override fun replaceToken(baseUrl: String, cookie: String, token: String): Boolean {
            if (current(baseUrl)?.cookie != cookie) return false
            state = CloudflareSession(cookie, token)
            return true
        }
        override fun clearIfCookie(baseUrl: String, cookie: String) {
            if (current(baseUrl)?.cookie == cookie) clear()
        }
        override fun clear() { state = null; role = null; url = null }
    }

    private fun response(request: Request, status: Int, body: String, sessionCookie: String? = null): Response =
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("test")
            .body(body.toResponseBody("application/json".toMediaType())).apply {
                if (sessionCookie != null) addHeader("Set-Cookie", "$sessionCookie; Path=/; Secure; HttpOnly; SameSite=Lax")
            }.build()

    private fun client(session: FakeSession, handler: (Request) -> Response): CloudflareBackend {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            assertEquals(origin, "${req.url.scheme}://${req.url.host}")
            assertNull(req.header("apikey"))
            assertEquals(origin, req.header("Origin"))
            handler(req)
        }.build()
        return CloudflareBackend(BackendConfig(origin), http, Json { ignoreUnknownKeys = true }, session)
    }

    @Test fun signupPersistsCookieAndBearerOnlyAfterRoleRegistration() = runBlocking {
        val session = FakeSession()
        val paths = mutableListOf<String>()
        val api = client(session) { req ->
            val path = req.url.encodedPath
            paths += path
            assertNull(session.state)
            when (path) {
                "/auth/sign-up/email" -> response(req, 200, """{"user":{"id":"abc"}}""", cookie)
                "/auth/token" -> { assertEquals(cookie, req.header("Cookie")); response(req, 200, """{"token":"first"}""") }
                "/rest/rpc/register_account" -> {
                    assertEquals("Bearer first", req.header("Authorization"))
                    assertNull(req.header("Cookie"))
                    response(req, 200, """{"account_type":"guest"}""")
                }
                else -> error("Unexpected $path")
            }
        }
        api.signUp("test@example.test", "example-password", "Test")
        assertEquals(listOf("/auth/sign-up/email", "/auth/token", "/rest/rpc/register_account"), paths)
        assertEquals(CloudflareSession(cookie, "first"), session.state)
        assertEquals(ROLE_GUEST, session.role)
    }

    @Test fun loginRefreshesExpiredBearerAndSignoutClearsSession() = runBlocking {
        val session = FakeSession()
        var refreshes = 0
        var reads = 0
        val api = client(session) { req ->
            when (req.url.encodedPath) {
                "/auth/sign-in/email" -> response(req, 200, """{"user":{"id":"abc"}}""", cookie)
                "/auth/token" -> {
                    assertEquals(cookie, req.header("Cookie"))
                    refreshes++
                    response(req, 200, """{"token":"token$refreshes"}""")
                }
                "/rest/profiles" -> {
                    assertEquals("Bearer token1", req.header("Authorization"))
                    response(req, 200, """[{"account_type":"guest"}]""")
                }
                "/rest/photos" -> {
                    reads++
                    assertEquals("Bearer token$reads", req.header("Authorization"))
                    response(req, if (reads == 1) 401 else 200, if (reads == 1) """{"message":"expired"}""" else "[]")
                }
                "/auth/sign-out" -> {
                    assertEquals(cookie, req.header("Cookie"))
                    response(req, 200, "{}")
                }
                else -> error("Unexpected ${req.url}")
            }
        }
        api.signIn("test@example.test", "example-password")
        assertEquals(ROLE_GUEST, session.role)
        assertTrue(api.fetchPhotos("event").isEmpty())
        assertEquals(2, refreshes)
        assertEquals("token2", session.state?.token)
        api.signOut()
        assertNull(session.state)
    }

    @Test fun rejectsWrongSessionCookie() = runBlocking {
        val session = FakeSession()
        val api = client(session) { req -> response(req, 200, "{}", "unrelated=123") }
        val err = runCatching { api.signIn("test@example.test", "example-password") }.exceptionOrNull()
        assertTrue(err is BackendException)
        assertNull(session.state)
    }

    @Test fun revokedSessionIsClearedOnRefresh() = runBlocking {
        val session = FakeSession()
        session.save(origin, "test@example.test", cookie, ROLE_GUEST, "expired")
        val api = client(session) { req -> response(req, 401, """{"message":"Please sign in again."}""") }
        val err = runCatching { api.fetchPhotos("event") }.exceptionOrNull()
        assertTrue(err is BackendException)
        assertNull(session.state)
    }
}
