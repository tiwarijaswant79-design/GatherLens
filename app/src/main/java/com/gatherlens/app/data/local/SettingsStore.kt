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

data class BackendConfig(val url: String, val anonKey: String) {
    val isConfigured: Boolean get() = url.isNotBlank() && anonKey.isNotBlank()
}

data class AppSettings(
    val supabaseUrl: String = BuildConfig.SUPABASE_URL,
    val supabaseAnonKey: String = BuildConfig.SUPABASE_ANON_KEY,
    val displayName: String = "",
    val deviceId: String = "",
    val keepOriginal: Boolean = false
) {
    val backend: BackendConfig get() = BackendConfig(supabaseUrl.trim(), supabaseAnonKey.trim())
}

class SettingsStore(private val context: Context) {

    private object Keys {
        val SUPABASE_URL = stringPreferencesKey("supabase_url")
        val SUPABASE_ANON_KEY = stringPreferencesKey("supabase_anon_key")
        val DISPLAY_NAME = stringPreferencesKey("display_name")
        val DEVICE_ID = stringPreferencesKey("device_id")
        val KEEP_ORIGINAL = booleanPreferencesKey("keep_original")
    }

    val settings: Flow<AppSettings> = context.gatherLensDataStore.data.map { prefs ->
        AppSettings(
            supabaseUrl = prefs[Keys.SUPABASE_URL] ?: BuildConfig.SUPABASE_URL,
            supabaseAnonKey = prefs[Keys.SUPABASE_ANON_KEY] ?: BuildConfig.SUPABASE_ANON_KEY,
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

    suspend fun saveBackend(url: String, anonKey: String) {
        context.gatherLensDataStore.edit {
            it[Keys.SUPABASE_URL] = url.trim().trimEnd('/')
            it[Keys.SUPABASE_ANON_KEY] = anonKey.trim()
        }
    }

    suspend fun saveDisplayName(name: String) {
        context.gatherLensDataStore.edit { it[Keys.DISPLAY_NAME] = name.trim() }
    }

    suspend fun setKeepOriginal(enabled: Boolean) {
        context.gatherLensDataStore.edit { it[Keys.KEEP_ORIGINAL] = enabled }
    }
}
