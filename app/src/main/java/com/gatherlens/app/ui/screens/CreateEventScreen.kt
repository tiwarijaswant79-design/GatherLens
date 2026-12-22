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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.gatherlens.app.ui.components.GatherLensCard
import com.gatherlens.app.ui.components.GatherLensTextField
import com.gatherlens.app.ui.components.GatherLensTopBar
import com.gatherlens.app.ui.components.ChoiceChip
import com.gatherlens.app.ui.components.DateField
import com.gatherlens.app.ui.components.ErrorBanner
import com.gatherlens.app.ui.components.InfoNote
import com.gatherlens.app.ui.components.PrimaryButton
import com.gatherlens.app.ui.components.SectionTitle
import com.gatherlens.app.ui.theme.Ink
import com.gatherlens.app.ui.theme.TextHi
import com.gatherlens.app.ui.theme.TextLo
import kotlinx.coroutines.launch

class CreateEventViewModel(private val container: AppContainer) : ViewModel() {
    var name by mutableStateOf("")
    var hostName by mutableStateOf("")
    var startAt by mutableStateOf(System.currentTimeMillis())
    var endAt by mutableStateOf<Long?>(null)
    var retentionDays by mutableStateOf(90)
    var downloadPolicy by mutableStateOf("originals")
    var aiOptIn by mutableStateOf(false)
    var momentsInput by mutableStateOf("Arrival, Ceremony, Reception")
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var created by mutableStateOf<EventEntity?>(null)

    init {
        viewModelScope.launch {
            val current = container.settings.current()
            if (hostName.isBlank()) hostName = current.displayName
        }
    }

    fun submit() {
        if (loading) return
        val eventName = name.trim()
        val host = hostName.trim()
        if (eventName.isEmpty()) {
            error = "Give the event a name."
            return
        }
        if (host.isEmpty()) {
            error = "Add your host name so guests know who is running the event."
            return
        }
        viewModelScope.launch {
            loading = true
            error = null
            val moments = momentsInput.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            val result = container.events.createEvent(
                name = eventName,
                hostName = host,
                startAt = startAt,
                endAt = endAt,
                retentionDays = retentionDays,
                downloadPolicy = downloadPolicy,
                aiOptIn = aiOptIn,
                moments = moments
            )
            loading = false
            result.onSuccess {
                container.settings.saveDisplayName(host)
                created = it
            }.onFailure {
                error = it.message ?: "Could not create the event. Check your Supabase connection in Settings."
            }
        }
    }
}

@Composable
fun CreateEventScreen(vm: CreateEventViewModel, onBack: () -> Unit, onCreated: (String) -> Unit) {
    LaunchedEffect(vm.created) {
        vm.created?.let { onCreated(it.id) }
    }
    Scaffold(containerColor = Ink) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
        ) {
            GatherLensTopBar(title = "Create event", subtitle = "You will be the host", onBack = onBack)
            Column(Modifier.padding(horizontal = 20.dp)) {
                GatherLensCard {
                    GatherLensTextField(value = vm.name, onValueChange = { vm.name = it }, label = "Event name", placeholder = "Priya & Arjun â€” Reception")
                    Spacer(Modifier.height(12.dp))
                    GatherLensTextField(value = vm.hostName, onValueChange = { vm.hostName = it }, label = "Your host name", placeholder = "Priya")
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        DateField(label = "Starts", millis = vm.startAt, modifier = Modifier.weight(1f), onPick = { vm.startAt = it })
                        DateField(label = "Ends (optional)", millis = vm.endAt, modifier = Modifier.weight(1f), onPick = { vm.endAt = it })
                    }
                    if (vm.endAt != null) {
                        TextButton(onClick = { vm.endAt = null }) { Text("Clear end date", color = TextLo) }
                    }
                }

                SectionTitle("Moments")
                GatherLensCard {
                    GatherLensTextField(
                        value = vm.momentsInput,
                        onValueChange = { vm.momentsInput = it },
                        label = "Moments (comma separated)",
                        placeholder = "Arrival, Ceremony, Reception"
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Guests pick a moment in the camera so the live gallery can be filtered by it.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextLo
                    )
                }

                SectionTitle("Retention (simulated)")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(30 to "30 days", 90 to "90 days", 365 to "1 year").forEach { (days, label) ->
                        ChoiceChip(text = label, selected = vm.retentionDays == days, onClick = { vm.retentionDays = days })
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Prototype: retention is a stored policy, not an automatic purge job yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextLo
                )

                SectionTitle("Guest downloads")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("originals" to "Originals", "thumbnails" to "Thumbnails", "none" to "Off").forEach { (value, label) ->
                        ChoiceChip(text = label, selected = vm.downloadPolicy == value, onClick = { vm.downloadPolicy = value })
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    when (vm.downloadPolicy) {
                        "originals" -> "Guests can save full-resolution photos. You can always download originals as host."
                        "thumbnails" -> "Guests can save compressed 512px previews. Originals stay host-only."
                        else -> "Downloads are off for guests. Host and co-hosts can still save originals."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = TextLo
                )

                SectionTitle("Opt-in AI grouping")
                GatherLensCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Allow AI grouping", style = MaterialTheme.typography.titleSmall, color = TextHi, fontWeight = FontWeight.SemiBold)
                            Text(
                                "Off by default. When on, the host dashboard can group photos by day and moment.",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextLo
                            )
                        }
                        Switch(checked = vm.aiOptIn, onCheckedChange = { vm.aiOptIn = it })
                    }
                }
                Spacer(Modifier.height(10.dp))
                InfoNote("Day/moment grouping is real metadata grouping. Outfit or face recognition and natural-language search are not implemented â€” they are shown only as clearly labelled demo/planned items.")

                Spacer(Modifier.height(16.dp))
                ErrorBanner(vm.error)
                Spacer(Modifier.height(8.dp))
                PrimaryButton(text = "Create event", onClick = { vm.submit() }, loading = vm.loading)
                Spacer(Modifier.height(28.dp))
            }
        }
    }
}
