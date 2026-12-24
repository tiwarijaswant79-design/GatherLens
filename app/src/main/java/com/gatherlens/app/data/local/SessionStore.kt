package com.gatherlens.app.data.local

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

const val ROLE_HOST = "host"
const val ROLE_GUEST = "guest"

/** Keeps the Amplify session cookie, bound to the backend it came from, in app-private storage. */
class SessionStore(context: Context) {
    private val prefs = context.getSharedPreferences("gl_session", Context.MODE_PRIVATE)

    /** Short-lived data API token. Memory only. */
    @Volatile var token: String? = null

    private val _signedIn = MutableStateFlow(prefs.getString("cookie", null) != null)
    val signedIn: StateFlow<Boolean> = _signedIn

    /**
     * "host" or "guest". Accounts created before account roles existed have no
     * saved value and keep the original host-capable experience.
     */
    private val _accountType = MutableStateFlow(prefs.getString("account_type", null) ?: ROLE_HOST)
    val accountType: StateFlow<String> = _accountType

    val email: String get() = prefs.getString("email", "").orEmpty()

    fun cookieFor(baseUrl: String): String? =
        if (prefs.getString("url", null) == baseUrl) prefs.getString("cookie", null) else null

    fun save(baseUrl: String, email: String, cookie: String, accountType: String = ROLE_HOST) {
        val role = if (accountType == ROLE_GUEST) ROLE_GUEST else ROLE_HOST
        prefs.edit()
            .putString("url", baseUrl)
            .putString("email", email)
            .putString("cookie", cookie)
            .putString("account_type", role)
            .apply()
        token = null
        // Set the role before flipping signedIn so Home never flashes host controls to a guest.
        _accountType.value = role
        _signedIn.value = true
    }

    fun clear() {
        prefs.edit().clear().apply()
        token = null
        _accountType.value = ROLE_HOST
        _signedIn.value = false
    }
}
