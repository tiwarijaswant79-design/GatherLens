package com.gatherlens.app.data.local

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.gatherlens.app.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

const val ROLE_HOST = "host"
const val ROLE_GUEST = "guest"

data class CloudflareSession(val cookie: String, val token: String?)

interface BackendSession {
    fun current(baseUrl: String): CloudflareSession?
    fun save(baseUrl: String, email: String, cookie: String, accountType: String, token: String)
    fun replaceToken(baseUrl: String, cookie: String, token: String): Boolean
    fun clearIfCookie(baseUrl: String, cookie: String)
    fun clear()
}

/** Encrypts the session cookie and bearer token with Android Keystore, bound to the compiled origin. */
class SessionStore(context: Context) : BackendSession {
    private val origin = BuildConfig.CLOUDFLARE_BACKEND_URL
    private val prefs = context.getSharedPreferences("gl_cloudflare_session_v1", Context.MODE_PRIVATE)
    private val alias = "gatherlens_cloudflare_session_v1"
    private var active: CloudflareSession? = null
    private val _signedIn = MutableStateFlow(false)
    val signedIn: StateFlow<Boolean> = _signedIn
    private val _accountType = MutableStateFlow(ROLE_HOST)
    val accountType: StateFlow<String> = _accountType
    val email: String get() = prefs.getString("email", "").orEmpty()

    init {
        // Never reuse cookies or tokens from a legacy endpoint. Existing users sign in once again.
        context.getSharedPreferences("gl_session", Context.MODE_PRIVATE).edit().clear().commit()
        val restored = runCatching {
            if (prefs.getString("url", null) != origin) null else {
                val cookie = decrypt("cookie", prefs.getString("cookie", null) ?: error("No cookie"))
                require(cookie.matches(Regex("gl_session=[a-f0-9]{64}")))
                val token = prefs.getString("token", null)?.let { decrypt("token", it) }
                CloudflareSession(cookie, token)
            }
        }.getOrNull()
        if (restored != null) {
            active = restored
            _accountType.value = prefs.getString("account_type", ROLE_HOST) ?: ROLE_HOST
            _signedIn.value = true
        } else clear()
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
        }.generateKey()
    }

    private fun encrypt(field: String, value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD("$origin:$field".toByteArray())
        return Base64.getEncoder().encodeToString(cipher.iv + cipher.doFinal(value.toByteArray()))
    }

    private fun decrypt(field: String, value: String): String {
        val bytes = Base64.getDecoder().decode(value)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        cipher.updateAAD("$origin:$field".toByteArray())
        return String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8)
    }

    @Synchronized override fun current(baseUrl: String): CloudflareSession? =
        if (baseUrl == origin) active else null

    @Synchronized override fun save(baseUrl: String, email: String, cookie: String, accountType: String, token: String) {
        require(baseUrl == origin && cookie.matches(Regex("gl_session=[a-f0-9]{64}")))
        val role = if (accountType == ROLE_GUEST) ROLE_GUEST else ROLE_HOST
        check(prefs.edit().putString("url", origin).putString("email", email)
            .putString("cookie", encrypt("cookie", cookie)).putString("token", encrypt("token", token))
            .putString("account_type", role).commit()) { "Could not securely save your session." }
        active = CloudflareSession(cookie, token)
        _accountType.value = role
        _signedIn.value = true
    }

    @Synchronized override fun replaceToken(baseUrl: String, cookie: String, token: String): Boolean {
        if (current(baseUrl)?.cookie != cookie) return false
        check(prefs.edit().putString("token", encrypt("token", token)).commit()) {
            "Could not securely update your session."
        }
        active = CloudflareSession(cookie, token)
        return true
    }

    @Synchronized override fun clearIfCookie(baseUrl: String, cookie: String) {
        if (current(baseUrl)?.cookie == cookie) clear()
    }

    @Synchronized override fun clear() {
        prefs.edit().clear().commit()
        active = null
        _accountType.value = ROLE_HOST
        _signedIn.value = false
    }
}
