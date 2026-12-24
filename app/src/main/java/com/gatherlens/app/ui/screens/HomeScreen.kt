package com.gatherlens.app.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.gatherlens.app.AppContainer
import com.gatherlens.app.data.local.EventEntity
import com.gatherlens.app.ui.components.EmptyState
import com.gatherlens.app.ui.components.GatherLensCard
import com.gatherlens.app.ui.components.InfoNote
import com.gatherlens.app.ui.components.Pill
import com.gatherlens.app.ui.components.PrimaryButton
import com.gatherlens.app.ui.components.SecondaryButton
import com.gatherlens.app.ui.components.SectionTitle
import com.gatherlens.app.ui.theme.Amber
import com.gatherlens.app.ui.theme.AmberDeep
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

            // Brand header with a warm gradient monogram and a settings shortcut.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Brush.linearGradient(listOf(Amber, AmberDeep))),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Outlined.CameraAlt,
                        contentDescription = null,
                        tint = Ink,
                        modifier = Modifier.size(24.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "GatherLens",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = TextHi
                    )
                    Text("Live event camera", style = MaterialTheme.typography.bodySmall, color = TextLo)
                }
                Surface(
                    onClick = onSettings,
                    shape = RoundedCornerShape(50),
                    color = Surface2,
                    contentColor = TextHi,
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.06f))
                ) {
                    Box(Modifier.size(42.dp), contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Outlined.Settings,
                            contentDescription = "Settings",
                            tint = TextHi,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(22.dp))

            // Hero card: dark glass surface with an amber-to-teal tinted wash.
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = Surface2,
                contentColor = TextHi,
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.07f))
            ) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    Amber.copy(alpha = 0.18f),
                                    Teal.copy(alpha = 0.06f),
                                    Color.Transparent
                                )
                            )
                        )
                ) {
                    Column(Modifier.padding(20.dp)) {
                        Pill(text = "LIVE GALLERY", color = Amber)
                        Spacer(Modifier.height(14.dp))
                        Text(
                            "Every guest's shot, one live gallery.",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = TextHi
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Create an event, share the QR code, and watch photos appear as they are taken - credited to each guest. No accounts needed.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextLo
                        )
                        Spacer(Modifier.height(18.dp))
                        PrimaryButton(text = "Create event", onClick = onCreate, icon = Icons.Outlined.Add)
                        Spacer(Modifier.height(10.dp))
                        SecondaryButton(text = "Join with QR or code", onClick = onJoin, icon = Icons.Outlined.QrCodeScanner)
                    }
                }
            }

            Spacer(Modifier.height(22.dp))
            SectionTitle(
                text = "Your events",
                trailing = {
                    if (events.isNotEmpty()) {
                        Pill(text = "${events.size}", color = Teal)
                    }
                }
            )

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
                            Box(
                                modifier = Modifier
                                    .size(46.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(
                                        Brush.linearGradient(
                                            listOf(Amber.copy(alpha = 0.28f), AmberDeep.copy(alpha = 0.12f))
                                        )
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Outlined.Event,
                                    contentDescription = null,
                                    tint = Amber,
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
