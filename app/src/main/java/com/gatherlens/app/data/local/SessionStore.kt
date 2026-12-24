package com.gatherlens.app.data.local

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Keeps the Amplify session cookie, bound to the backend it came from, in app-private storage. */
class SessionStore(context: Context) {
    private val prefs = context.getSharedPreferences("gl_session", Context.MODE_PRIVATE)

    /** Short-lived data API token. Memory only. */
    @Volatile var token: String? = null

    private val _signedIn = MutableStateFlow(prefs.getString("cookie", null) != null)
    val signedIn: StateFlow<Boolean> = _signedIn

    val email: String get() = prefs.getString("email", "").orEmpty()

    fun cookieFor(baseUrl: String): String? =
        if (prefs.getString("url", null) == baseUrl) prefs.getString("cookie", null) else null

    fun save(baseUrl: String, email: String, cookie: String) {
        prefs.edit().putString("url", baseUrl).putString("email", email).putString("cookie", cookie).apply()
        token = null
        _signedIn.value = true
    }

    fun clear() {
        prefs.edit().clear().apply()
        token = null
        _signedIn.value = false
    }
}
