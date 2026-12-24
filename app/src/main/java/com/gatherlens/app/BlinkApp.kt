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
import com.gatherlens.app.data.remote.RealtimeClient
import com.gatherlens.app.data.remote.SupabaseBackend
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

    private val database = GatherLensDatabase.build(appContext)
    val eventDao = database.eventDao()
    val memberDao = database.memberDao()
    val photoDao = database.photoDao()
    val jobDao = database.uploadJobDao()

    val settings = SettingsStore(appContext)
    val vault = LocalVault(appContext)
    val processor = PhotoProcessor()
    val scheduler = UploadScheduler(appContext)
    val realtime = RealtimeClient(http, json)

    val backendProvider: suspend () -> SupabaseBackend? = {
        settings.backendConfig()?.let { SupabaseBackend(it, http, json) }
    }

    val events = EventRepository(eventDao, memberDao, photoDao, jobDao, settings, json, backendProvider)
    val photos = PhotoRepository(appContext, eventDao, memberDao, photoDao, jobDao, vault, backendProvider)
    val uploads = UploadEngine(
        appContext, eventDao, memberDao, photoDao, jobDao, settings, vault, processor, scheduler, backendProvider
    )

    suspend fun backend(): SupabaseBackend? = backendProvider()
}

class GatherLensApp : Application() {
    val container: AppContainer by lazy { AppContainer(this) }
}
