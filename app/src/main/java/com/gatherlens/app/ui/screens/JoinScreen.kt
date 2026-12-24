package com.gatherlens.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.gatherlens.app.AppContainer
import com.gatherlens.app.data.local.EventEntity
import com.gatherlens.app.ui.QrScannerView
import com.gatherlens.app.ui.components.GatherLensCard
import com.gatherlens.app.ui.components.GatherLensTextField
import com.gatherlens.app.ui.components.GatherLensTopBar
import com.gatherlens.app.ui.components.ErrorBanner
import com.gatherlens.app.ui.components.InfoNote
import com.gatherlens.app.ui.components.PrimaryButton
import com.gatherlens.app.ui.components.SecondaryButton
import com.gatherlens.app.ui.theme.Ink
import com.gatherlens.app.ui.theme.TextHi
import com.gatherlens.app.ui.theme.TextLo
import com.gatherlens.app.util.joinTokenFromQr
import com.gatherlens.app.util.parseInviteQr
import kotlinx.coroutines.launch

class JoinViewModel(private val container: AppContainer, initialInvite: String? = null) : ViewModel() {
    var displayName by mutableStateOf("")
    var tokenInput by mutableStateOf(initialInvite.orEmpty())
    var scanning by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var joined by mutableStateOf<EventEntity?>(null)

    init {
        viewModelScope.launch {
            val current = container.settings.current()
            if (displayName.isBlank()) displayName = current.displayName
        }
    }

    fun onScanned(raw: String) {
        scanning = false
        val parsed = parseInviteQr(raw)
        tokenInput = if (parsed.hasBackend) raw.trim() else parsed.token
        error = null
    }

    fun submit() {
        if (loading) return
        val name = displayName.trim()
        val parsed = parseInviteQr(tokenInput)
        if (name.isEmpty()) {
            error = "Enter a display name so guests know who shot each photo."
            return
        }
        if (parsed.token.isEmpty()) {
            error = "Scan the host's QR code or type the invite code."
            return
        }
        viewModelScope.launch {
            loading = true
            error = null
            val result = container.events.joinEvent(tokenInput, name)
            loading = false
            result.onSuccess {
                container.settings.saveDisplayName(name)
                joined = it
            }.onFailure {
                error = it.message ?: "Could not join that event. Check the invite code and your connection."
            }
        }
    }
}

@Composable
fun JoinScreen(vm: JoinViewModel, onBack: () -> Unit, onJoined: (String) -> Unit) {
    LaunchedEffect(vm.joined) {
        vm.joined?.let { onJoined(it.id) }
    }

    if (vm.scanning) {
        Box(Modifier.fillMaxSize().background(Ink)) {
            QrScannerView(
                modifier = Modifier.fillMaxSize(),
                onResult = { vm.onScanned(it) },
                onError = { vm.error = it }
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .safeDrawingPadding()
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { vm.scanning = false }) {
                    Icon(Icons.Outlined.Close, contentDescription = "Close scanner", tint = TextHi)
                }
                Text("Point at the host's QR code", color = TextHi, style = MaterialTheme.typography.titleMedium)
            }
            Surface(
                modifier = Modifier.align(Alignment.BottomCenter).padding(24.dp).padding(bottom = 24.dp),
                shape = RoundedCornerShape(14.dp),
                color = Ink.copy(alpha = 0.78f),
                contentColor = TextHi
            ) {
                Text(
                    "The QR contains a GatherLens invite token like gatherlens://join?invite=...",
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
        return
    }

    Scaffold(containerColor = Ink) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
        ) {
            GatherLensTopBar(title = "Join an event", subtitle = "Sign in to join securely", onBack = onBack)
            Column(Modifier.padding(horizontal = 20.dp)) {
                GatherLensCard {
                    GatherLensTextField(
                        value = vm.displayName,
                        onValueChange = { vm.displayName = it },
                        label = "Display name",
                        placeholder = "e.g. Meera"
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "This name appears on every photo you take in the live gallery.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextLo
                    )
                }
                Spacer(Modifier.height(16.dp))
                PrimaryButton(
                    text = "Scan invite QR",
                    onClick = { vm.scanning = true },
                    icon = Icons.Outlined.QrCodeScanner
                )
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f).height(1.dp).background(TextLo.copy(alpha = 0.25f)))
                    Text("or enter code", modifier = Modifier.padding(horizontal = 10.dp), style = MaterialTheme.typography.labelSmall, color = TextLo)
                    Box(Modifier.weight(1f).height(1.dp).background(TextLo.copy(alpha = 0.25f)))
                }
                Spacer(Modifier.height(12.dp))
                GatherLensTextField(
                    value = vm.tokenInput,
                    onValueChange = { vm.tokenInput = it },
                    label = "Invite code or link",
                    placeholder = "Paste token or gatherlens://join?invite=..."
                )
                Spacer(Modifier.height(12.dp))
                ErrorBanner(vm.error)
                Spacer(Modifier.height(8.dp))
                SecondaryButton(text = "Join event", onClick = { vm.submit() }, enabled = !vm.loading)
                if (vm.loading) {
                    Spacer(Modifier.height(8.dp))
                    Text("Joining...", style = MaterialTheme.typography.bodySmall, color = TextLo)
                }
                Spacer(Modifier.height(16.dp))
                InfoNote(
                    "Private to this phone until confirmed: shots you take stay encrypted on your device while uploads are pending " +
                        "or you are offline, and only appear in the gallery after the cloud confirms them."
                )
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}
