package com.gatherlens.app.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.gatherlens.app.BuildConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.UUID

private val Context.gatherLensDataStore by preferencesDataStore(name = "gatherlens_settings")

data class BackendConfig(val url: String) {
    val isConfigured: Boolean get() = url.isNotBlank()
}

data class AppSettings(
    val backendUrl: String = BuildConfig.CLOUDFLARE_BACKEND_URL,
    val displayName: String = "",
    val deviceId: String = "",
    val keepOriginal: Boolean = false
) {
    val backend: BackendConfig get() = BackendConfig(backendUrl.trim())
}

class SettingsStore(private val context: Context) {

    private object Keys {
        val BACKEND_URL = stringPreferencesKey("backend_url")
        val BACKEND_KEY = stringPreferencesKey("backend_key")
        val DISPLAY_NAME = stringPreferencesKey("display_name")
        val DEVICE_ID = stringPreferencesKey("device_id")
        val KEEP_ORIGINAL = booleanPreferencesKey("keep_original")
    }

    val settings: Flow<AppSettings> = context.gatherLensDataStore.data.map { prefs ->
        AppSettings(
            displayName = prefs[Keys.DISPLAY_NAME] ?: "",
            deviceId = prefs[Keys.DEVICE_ID] ?: "",
            keepOriginal = prefs[Keys.KEEP_ORIGINAL] ?: false
        )
    }

    suspend fun current(): AppSettings = settings.first()

    suspend fun backendConfig(): BackendConfig? = current().backend.takeIf { it.isConfigured }

    suspend fun ensureDeviceId(): String {
        val existing = current().deviceId
        if (existing.isNotBlank()) return existing
        val generated = UUID.randomUUID().toString()
        context.gatherLensDataStore.edit { it[Keys.DEVICE_ID] = generated }
        return generated
    }

    /** Remove preferences from older builds; they can never override the compiled origin. */
    suspend fun discardLegacyBackend() {
        context.gatherLensDataStore.edit {
            it.remove(Keys.BACKEND_URL)
            it.remove(Keys.BACKEND_KEY)
        }
    }

    suspend fun saveDisplayName(name: String) {
        context.gatherLensDataStore.edit { it[Keys.DISPLAY_NAME] = name.trim() }
    }

    suspend fun setKeepOriginal(enabled: Boolean) {
        context.gatherLensDataStore.edit { it[Keys.KEEP_ORIGINAL] = enabled }
    }
}
