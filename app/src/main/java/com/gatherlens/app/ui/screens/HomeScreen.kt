package com.gatherlens.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.gatherlens.app.AppContainer
import com.gatherlens.app.data.local.EventEntity
import com.gatherlens.app.ui.components.EmptyState
import com.gatherlens.app.ui.components.GatherLensCard
import com.gatherlens.app.ui.components.Pill
import com.gatherlens.app.ui.components.SecondaryButton
import com.gatherlens.app.ui.components.SectionTitle
import com.gatherlens.app.ui.theme.Amber
import com.gatherlens.app.ui.theme.Ink
import com.gatherlens.app.ui.theme.LiveGreen
import com.gatherlens.app.ui.theme.Surface2
import com.gatherlens.app.ui.theme.Teal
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
    canHost: Boolean,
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
            Spacer(Modifier.height(14.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("GatherLens", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = TextHi)
                    Text("Your shared event camera", style = MaterialTheme.typography.bodySmall, color = TextLo)
                }
                Surface(onClick = onSettings, shape = RoundedCornerShape(50), color = Surface2) {
                    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.Settings, contentDescription = "Settings", tint = TextHi)
                    }
                }
            }

            Spacer(Modifier.height(20.dp))

            // Hero: a clay block with a sage base, like a mounted photo print.
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 56.dp, topEnd = 16.dp, bottomStart = 16.dp, bottomEnd = 56.dp))) {
                Column(Modifier.fillMaxWidth().background(Amber).padding(24.dp)) {
                    Icon(Icons.Outlined.CameraAlt, contentDescription = null, tint = TextHi, modifier = Modifier.size(34.dp))
                    Spacer(Modifier.height(20.dp))
                    Text("Everyone shoots.\nOne album.", style = MaterialTheme.typography.displaySmall, color = TextHi)
                }
                Column(Modifier.fillMaxWidth().background(Teal).padding(20.dp)) {
                    if (canHost) {
                        Surface(
                            onClick = onCreate, shape = RoundedCornerShape(50), color = TextHi, contentColor = Surface2
                        ) {
                            Text("Create an event", Modifier.fillMaxWidth().padding(16.dp), textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold)
                        }
                        Spacer(Modifier.height(10.dp))
                        SecondaryButton(text = "Join with QR or code", onClick = onJoin, icon = Icons.Outlined.QrCodeScanner, iconTint = TextHi)
                    } else {
                        // Guests are here to join someone else's event, so joining is the one clear action.
                        Surface(
                            onClick = onJoin, shape = RoundedCornerShape(50), color = TextHi, contentColor = Surface2
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(16.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Outlined.QrCodeScanner, contentDescription = null, tint = Surface2, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Join with QR or code", textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(22.dp))
            SectionTitle(
                text = "Your events",
                trailing = {
                    if (events.isNotEmpty()) {
                        Pill(text = "${events.size}", color = LiveGreen)
                    }
                }
            )

            if (events.isEmpty()) {
                EmptyState(
                    icon = Icons.Outlined.Event,
                    title = "No events on this phone yet",
                    body = if (canHost) {
                        "Create one as a host, or join a friend's event by scanning their QR code."
                    } else {
                        "Join an event with your host's QR code or invite code. It will appear here once you're in."
                    }
                )
            } else {
                events.forEach { event ->
                    GatherLensCard(onClick = { onOpenEvent(event.id) }, modifier = Modifier.padding(bottom = 12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(46.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(
                                        Brush.linearGradient(
                                            listOf(Amber, Teal)
                                        )
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Outlined.Event,
                                    contentDescription = null,
                                    tint = TextHi,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    event.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = TextHi,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    formatDateRange(event.startAt, event.endAt),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextLo
                                )
                                Spacer(Modifier.height(8.dp))
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Pill(
                                        text = if (event.status == "active") "Live" else event.status.replaceFirstChar { it.uppercase() },
                                        color = if (event.status == "active") LiveGreen else TextLo
                                    )
                                    Pill(text = roleLabel(event.myRole), color = Amber)
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                            Icon(
                                Icons.Outlined.ChevronRight,
                                contentDescription = null,
                                tint = TextLo,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            }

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
