package com.gatherlens.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.gatherlens.app.AppContainer
import com.gatherlens.app.BuildConfig
import com.gatherlens.app.data.remote.normalizeBackendUrl
import com.gatherlens.app.ui.components.GatherLensCard
import com.gatherlens.app.ui.components.GatherLensTextField
import com.gatherlens.app.ui.components.GatherLensTopBar
import com.gatherlens.app.ui.components.ErrorBanner
import com.gatherlens.app.ui.components.InfoNote
import com.gatherlens.app.ui.components.PrimaryButton
import com.gatherlens.app.ui.components.SecondaryButton
import com.gatherlens.app.ui.components.SectionTitle
import com.gatherlens.app.ui.theme.Ink
import com.gatherlens.app.ui.theme.LiveGreen
import com.gatherlens.app.ui.theme.TextHi
import com.gatherlens.app.ui.theme.TextLo
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(private val container: AppContainer) : ViewModel() {
    var url by mutableStateOf("")
    var anonKey by mutableStateOf("")
    var displayName by mutableStateOf("")
    var keepOriginal by mutableStateOf(false)

    val deviceId = container.settings.settings
        .map { it.deviceId }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "")

    var saving by mutableStateOf(false)
    var testing by mutableStateOf(false)
    var status by mutableStateOf<String?>(null)
    var error by mutableStateOf<String?>(null)

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages = _messages.asSharedFlow()

    init {
        viewModelScope.launch {
            val current = container.settings.current()
            url = current.backendUrl
            anonKey = current.backendKey
            displayName = current.displayName
            keepOriginal = current.keepOriginal
            container.settings.ensureDeviceId()
        }
    }

    fun saveBackend() {
        if (saving) return
        val rawUrl = url.trim()
        val cleanKey = anonKey.trim()
        if (rawUrl.isEmpty() || cleanKey.isEmpty()) {
            error = "Enter both the backend URL and publishable key."
            status = null
            return
        }
        val cleanUrl = normalizeBackendUrl(rawUrl)
        if (cleanUrl == null) {
            error = "Enter the https AMPLIFY_BACKEND_URL from your deployment."
            status = null
            return
        }
        viewModelScope.launch {
            saving = true
            error = null
            status = null
            container.settings.saveBackend(cleanUrl, cleanKey)
            url = cleanUrl
            val backend = runCatching { container.backend() }.getOrNull()
            val result = if (backend == null) {
                Result.failure(IllegalStateException("Backend settings did not save."))
            } else {
                runCatching { backend.testConnection() }
            }
            saving = false
            result.onSuccess {
                status = "Connected to Amplify. Backend saved on this phone."
                container.uploads.retryAllPending()
            }.onFailure {
                error = "Saved on this phone, but the connection test failed: ${it.message ?: "unknown error"}"
            }
        }
    }

    fun testConnection() {
        if (testing) return
        viewModelScope.launch {
            testing = true
            error = null
            status = null
            val backend = runCatching { container.backend() }.getOrNull()
            val result = if (backend == null) {
                Result.failure<Unit>(IllegalStateException("Add and save your backend URL and publishable key first."))
            } else {
                runCatching { backend.testConnection() }
            }
            testing = false
            result.onSuccess { status = "Connection OK - Amplify responded." }
                .onFailure { error = "Connection failed: ${it.message ?: "unknown error"}" }
        }
    }

    fun saveName() {
        val name = displayName.trim()
        viewModelScope.launch {
            container.settings.saveDisplayName(name)
            displayName = name
            _messages.tryEmit(if (name.isEmpty()) "Display name cleared" else "Display name saved")
        }
    }

    fun toggleKeepOriginal(value: Boolean) {
        keepOriginal = value
        viewModelScope.launch { container.settings.setKeepOriginal(value) }
    }

    fun retryPending() {
        viewModelScope.launch {
            container.uploads.retryAllPending()
            _messages.tryEmit("Pending uploads will retry now")
        }
    }
}

@Composable
fun SettingsScreen(vm: SettingsViewModel, onBack: () -> Unit, account: @Composable () -> Unit = {}) {
    val deviceId by vm.deviceId.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    // Official builds already carry the server connection; only a developer build
    // without baked-in values should ever expose URL/key fields.
    val showBackendEditor = BuildConfig.AMPLIFY_BACKEND_URL.isBlank() || BuildConfig.AMPLIFY_BACKEND_PUBLISHABLE_KEY.isBlank()

    LaunchedEffect(Unit) {
        vm.messages.collect { snackbarHostState.showSnackbar(it) }
    }

    Scaffold(
        containerColor = Ink,
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
        ) {
            GatherLensTopBar(title = "Settings", subtitle = "Profile, storage & uploads", onBack = onBack)
            Column(Modifier.padding(horizontal = 20.dp)) {

                account()

                if (showBackendEditor) {
                    SectionTitle("AWS Amplify backend (developer build)")
                    GatherLensCard {
                        GatherLensTextField(
                            value = vm.url,
                            onValueChange = { vm.url = it },
                            label = "Backend URL",
                            placeholder = "Backend URL from your deployment"
                        )
                        Spacer(Modifier.height(10.dp))
                        GatherLensTextField(
                            value = vm.anonKey,
                            onValueChange = { vm.anonKey = it },
                            label = "Publishable key",
                            placeholder = "Publishable key value"
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "This build was compiled without a server connection. For normal use, install a build that includes AMPLIFY_BACKEND_URL and AMPLIFY_BACKEND_PUBLISHABLE_KEY; people using the app never need to enter these.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextLo
                        )
                        Spacer(Modifier.height(10.dp))
                        ErrorBanner(vm.error)
                        vm.status?.let { ok ->
                            Spacer(Modifier.height(8.dp))
                            Surface(shape = MaterialTheme.shapes.medium, color = LiveGreen.copy(alpha = 0.14f), contentColor = LiveGreen) {
                                Text(ok, modifier = Modifier.fillMaxWidth().padding(10.dp), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            PrimaryButton(
                                text = if (vm.saving) "Saving..." else "Save & test",
                                onClick = { vm.saveBackend() },
                                loading = vm.saving,
                                modifier = Modifier.weight(1f)
                            )
                            SecondaryButton(
                                text = if (vm.testing) "Testing..." else "Test",
                                onClick = { vm.testConnection() },
                                enabled = !vm.testing,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                SectionTitle("Profile")
                GatherLensCard {
                    GatherLensTextField(
                        value = vm.displayName,
                        onValueChange = { vm.displayName = it },
                        label = "Display name",
                        placeholder = "Appears on your photos and as host name"
                    )
                    Spacer(Modifier.height(10.dp))
                    SecondaryButton(text = "Save name", onClick = { vm.saveName() })
                    Spacer(Modifier.height(12.dp))
                    Text("DEVICE ID", style = MaterialTheme.typography.labelSmall, color = TextLo)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        deviceId.ifBlank { "Generated on first use" },
                        style = MaterialTheme.typography.bodySmall,
                        color = TextHi
                    )
                }

                SectionTitle("Storage & uploads")
                GatherLensCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Keep a copy in my gallery", style = MaterialTheme.typography.titleSmall, color = TextHi, fontWeight = FontWeight.SemiBold)
                            Text(
                                "Off by default (zero-gallery). When on, a full-res JPEG is also exported to Pictures/GatherLens on this phone.",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextLo
                            )
                        }
                        Switch(checked = vm.keepOriginal, onCheckedChange = { vm.toggleKeepOriginal(it) })
                    }
                    Spacer(Modifier.height(12.dp))
                    SecondaryButton(text = "Retry pending uploads", onClick = { vm.retryPending() })
                }

                SectionTitle("Honest limits")
                InfoNote(
                    "- Zero-gallery default, not zero RAM - the camera still needs memory while a shot is processed.\n" +
                        "- Pending shots sit encrypted on this phone (Android Keystore AES-GCM) and are deleted after cloud confirmation. " +
                        "Cloud copies rely on Amplify row-level security; do not describe them as end-to-end encrypted.\n" +
                        "- Storage is limited by your Amplify plan - GatherLens does not offer unlimited free storage.\n" +
                        "- Uploads need a network; offline shots sync automatically via WorkManager when you reconnect.\n" +
                        "- AI grouping is metadata-only by day and moment (opt-in). Face/outfit grouping and natural-language search are roadmap mocks, not implemented.\n" +
                        "- Retention and event expiry fields are policy placeholders with a simulated purge in this prototype."
                )

                Spacer(Modifier.height(16.dp))
                Text(
                    "GatherLens 0.1.0 - prototype for the INNOVART 2027 demo\nKotlin - Jetpack Compose - CameraX - Room - WorkManager - ML Kit",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextLo
                )
                Spacer(Modifier.height(28.dp))
            }
        }
    }
}
