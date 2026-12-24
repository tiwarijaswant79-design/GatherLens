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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.gatherlens.app.AppContainer
import com.gatherlens.app.data.local.EventEntity
import com.gatherlens.app.ui.QrScannerView
import com.gatherlens.app.ui.components.ErrorBanner
import com.gatherlens.app.ui.components.GatherLensCard
import com.gatherlens.app.ui.components.GatherLensTextField
import com.gatherlens.app.ui.components.GatherLensTopBar
import com.gatherlens.app.ui.components.InfoNote
import com.gatherlens.app.ui.components.Pill
import com.gatherlens.app.ui.components.PrimaryButton
import com.gatherlens.app.ui.components.SecondaryButton
import com.gatherlens.app.ui.components.SectionTitle
import com.gatherlens.app.ui.theme.Amber
import com.gatherlens.app.ui.theme.Ink
import com.gatherlens.app.ui.theme.LiveGreen
import com.gatherlens.app.ui.theme.TextHi
import com.gatherlens.app.ui.theme.TextLo
import com.gatherlens.app.util.parseInviteQr
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class JoinViewModel(private val container: AppContainer, initialInvite: String? = null) : ViewModel() {
    var displayName by mutableStateOf("")
    var tokenInput by mutableStateOf(initialInvite.orEmpty())
    var scanning by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var joined by mutableStateOf<EventEntity?>(null)
    var pendingEventName by mutableStateOf<String?>(null)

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

    /**
     * Calls the idempotent join_event RPC. A pending member is kept on the waiting
     * screen; calling it again checks whether the host has approved them yet.
     */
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
            result.onSuccess { outcome ->
                container.settings.saveDisplayName(name)
                when (outcome.memberStatus) {
                    "active" -> {
                        pendingEventName = null
                        joined = outcome.event
                    }
                    "pending" -> {
                        pendingEventName = outcome.event.name
                        joined = null
                    }
                    else -> {
                        pendingEventName = null
                        error = "The host removed you from this event."
                    }
                }
            }.onFailure {
                error = it.message ?: "Could not join that event. Check the invite code and your connection."
                if (error?.contains("removed", ignoreCase = true) == true) {
                    // The host declined this guest; stop polling and return to the join form.
                    pendingEventName = null
                    joined = null
                }
            }
        }
    }

    fun cancelPending() {
        pendingEventName = null
        joined = null
        error = null
    }
}

@Composable
fun JoinScreen(vm: JoinViewModel, onBack: () -> Unit, onJoined: (String) -> Unit) {
    LaunchedEffect(vm.joined) {
        vm.joined?.let { onJoined(it.id) }
    }

    // While waiting for host approval, check automatically without leaving the screen.
    LaunchedEffect(vm.pendingEventName) {
        if (vm.pendingEventName == null) return@LaunchedEffect
        while (isActive) {
            delay(4_000)
            if (!vm.loading && vm.pendingEventName != null) vm.submit()
        }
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

    val pendingEvent = vm.pendingEventName
    if (pendingEvent != null) {
        Scaffold(containerColor = Ink) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
            ) {
                GatherLensTopBar(
                    title = "Waiting for approval",
                    subtitle = "Your join request was sent",
                    onBack = {
                        vm.cancelPending()
                        onBack()
                    }
                )
                Column(Modifier.padding(horizontal = 20.dp)) {
                    SectionTitle("Almost there")
                    GatherLensCard {
                        Pill(text = "Pending host approval", color = Amber)
                        Spacer(Modifier.height(14.dp))
                        Text(
                            pendingEvent,
                            style = MaterialTheme.typography.titleLarge,
                            color = TextHi,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "The host sees your display name \"${vm.displayName.trim()}\" in their approval queue. " +
                                "Once they approve you, the camera and live gallery unlock automatically.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextLo
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    ErrorBanner(vm.error)
                    if (vm.error != null) Spacer(Modifier.height(12.dp))
                    PrimaryButton(
                        text = if (vm.loading) "Checking approval..." else "Check approval status",
                        onClick = { vm.submit() },
                        enabled = !vm.loading,
                        loading = vm.loading
                    )
                    Spacer(Modifier.height(10.dp))
                    SecondaryButton(
                        text = "Back to Home",
                        onClick = {
                            vm.cancelPending()
                            onBack()
                        },
                        enabled = !vm.loading
                    )
                    Spacer(Modifier.height(16.dp))
                    InfoNote(
                        "You cannot shoot or upload until the host approves you. Keep this screen open or come back with the same invite code to check again."
                    )
                    Spacer(Modifier.height(24.dp))
                }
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
                        "This name appears on every photo you take and in the host's approval queue.",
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
                    Text("Sending join request...", style = MaterialTheme.typography.bodySmall, color = TextLo)
                }
                Spacer(Modifier.height(16.dp))
                InfoNote(
                    "New guests may need host approval before joining. Your shots stay encrypted on this device " +
                        "while uploads are pending and only appear in the live gallery after the host approves them."
                )
                Spacer(Modifier.height(8.dp))
                InfoNote(
                    "Approved? The gallery updates live. Pending uploads wait with a \"Waiting for host\" badge until approved.",
                    color = LiveGreen
                )
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}
