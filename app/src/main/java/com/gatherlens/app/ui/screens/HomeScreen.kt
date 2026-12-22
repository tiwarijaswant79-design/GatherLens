package com.gatherlens.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.gatherlens.app.AppContainer
import com.gatherlens.app.data.local.EventEntity
import com.gatherlens.app.ui.components.GatherLensCard
import com.gatherlens.app.ui.components.EmptyState
import com.gatherlens.app.ui.components.InfoNote
import com.gatherlens.app.ui.components.Pill
import com.gatherlens.app.ui.components.PrimaryButton
import com.gatherlens.app.ui.components.SecondaryButton
import com.gatherlens.app.ui.theme.Amber
import com.gatherlens.app.ui.theme.Ink
import com.gatherlens.app.ui.theme.LiveGreen
import com.gatherlens.app.ui.theme.TextHi
import com.gatherlens.app.ui.theme.TextLo
import com.gatherlens.app.util.formatDateRange
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn

class HomeViewModel(container: AppContainer) : ViewModel() {
    val events = container.events.observeEvents()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
}

@Composable
fun HomeScreen(
    events: List<EventEntity>,
    onCreate: () -> Unit,
    onJoin: () -> Unit,
    onOpenEvent: (String) -> Unit,
    onSettings: () -> Unit
) {
    Scaffold(containerColor = Ink) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
        ) {
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("GatherLens", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = Amber)
                    Text("Live event camera", style = MaterialTheme.typography.bodyMedium, color = TextLo)
                }
                IconButton(onClick = onSettings) {
                    Icon(Icons.Outlined.Settings, contentDescription = "Settings", tint = TextHi)
                }
            }
            Spacer(Modifier.height(20.dp))

            GatherLensCard {
                Text("Open the camera roll for your event", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text(
                    "Create an event, share the QR code, and every guest's shot lands in one live gallery â€” credited to them. No app accounts needed.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextLo
                )
                Spacer(Modifier.height(16.dp))
                PrimaryButton(text = "Create event", onClick = onCreate, icon = Icons.Outlined.Add)
                Spacer(Modifier.height(8.dp))
                SecondaryButton(text = "Join with QR or code", onClick = onJoin, icon = Icons.Outlined.QrCodeScanner)
            }

            Spacer(Modifier.height(20.dp))
            Text(
                "YOUR EVENTS",
                style = MaterialTheme.typography.labelMedium,
                color = TextLo,
                letterSpacing = 1.2.sp
            )
            Spacer(Modifier.height(8.dp))

            if (events.isEmpty()) {
                EmptyState(
                    icon = Icons.Outlined.Event,
                    title = "No events on this phone yet",
                    body = "Create one as a host, or join a friend's event by scanning their QR code."
                )
            } else {
                events.forEach { event ->
                    GatherLensCard(onClick = { onOpenEvent(event.id) }, modifier = Modifier.padding(bottom = 12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(event.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(2.dp))
                                Text(formatDateRange(event.startAt, event.endAt), style = MaterialTheme.typography.bodySmall, color = TextLo)
                                Spacer(Modifier.height(8.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Pill(
                                        text = if (event.status == "active") "Active" else event.status.replaceFirstChar { it.uppercase() },
                                        color = if (event.status == "active") LiveGreen else TextLo
                                    )
                                    Pill(text = roleLabel(event.myRole), color = Amber)
                                }
                            }
                            Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = TextLo, modifier = Modifier.size(22.dp))
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            InfoNote(
                "Prototype notes: no accounts or passwords. Photos are kept in cloud storage only after upload + metadata commit is confirmed; " +
                    "pending shots stay encrypted on your phone. GatherLens does not claim unlimited storage or zero RAM usage."
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}

fun roleLabel(role: String): String = when (role) {
    "host" -> "Host"
    "co-host" -> "Co-host"
    "viewer" -> "Viewer"
    else -> "Guest"
}
