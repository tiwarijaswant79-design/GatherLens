package com.gatherlens.app

import android.app.Application
import android.content.Context
import com.gatherlens.app.data.EventRepository
import com.gatherlens.app.data.PhotoProcessor
import com.gatherlens.app.data.PhotoRepository
import com.gatherlens.app.data.UploadEngine
import com.gatherlens.app.data.UploadScheduler
import com.gatherlens.app.data.local.GatherLensDatabase
import com.gatherlens.app.data.local.LocalVault
import com.gatherlens.app.data.local.SettingsStore
import com.gatherlens.app.data.remote.HttpFactory
import com.gatherlens.app.data.local.SessionStore
import com.gatherlens.app.data.local.BackendConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.gatherlens.app.data.remote.CloudflareBackend
import kotlinx.serialization.json.Json

class AppContainer(context: Context) {
    val appContext: Context = context.applicationContext

    val json: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
        explicitNulls = false
    }

    val http = HttpFactory.build()

    val database = GatherLensDatabase.build(appContext)
    val eventDao = database.eventDao()
    val memberDao = database.memberDao()
    val photoDao = database.photoDao()
    val jobDao = database.uploadJobDao()

    val settings = SettingsStore(appContext)
    val vault = LocalVault(appContext)
    val processor = PhotoProcessor()
    val scheduler = UploadScheduler(appContext)
    val session = SessionStore(appContext)

    private val cloudflare = CloudflareBackend(BackendConfig(BuildConfig.CLOUDFLARE_BACKEND_URL), http, json, session)
    val backendProvider: suspend () -> CloudflareBackend? = { cloudflare }

    init {
        CoroutineScope(Dispatchers.IO).launch { settings.discardLegacyBackend() }
    }

    val events = EventRepository(eventDao, memberDao, photoDao, jobDao, settings, json, backendProvider)
    val photos = PhotoRepository(appContext, eventDao, memberDao, photoDao, jobDao, vault, backendProvider)
    val uploads = UploadEngine(
        appContext, eventDao, memberDao, photoDao, jobDao, settings, vault, processor, scheduler, backendProvider
    )

    suspend fun backend(): CloudflareBackend? = backendProvider()
}

class GatherLensApp : Application() {
    val container: AppContainer by lazy { AppContainer(this) }
}
