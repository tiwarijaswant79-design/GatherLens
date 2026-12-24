package com.gatherlens.app.ui.screens

import android.content.Intent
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil.compose.AsyncImage
import com.gatherlens.app.AppContainer
import com.gatherlens.app.data.local.BackendConfig
import com.gatherlens.app.data.local.EventEntity
import com.gatherlens.app.data.local.MemberEntity
import com.gatherlens.app.data.local.PhotoEntity
import com.gatherlens.app.data.local.PhotoStatus
import com.gatherlens.app.data.local.UploadJobEntity
import com.gatherlens.app.ui.ThumbModelCache
import com.gatherlens.app.ui.components.GatherLensCard
import com.gatherlens.app.ui.components.GatherLensTopBar
import com.gatherlens.app.ui.components.ErrorBanner
import com.gatherlens.app.ui.components.InfoNote
import com.gatherlens.app.ui.components.InitialsAvatar
import com.gatherlens.app.ui.components.Pill
import com.gatherlens.app.ui.components.PrimaryButton
import com.gatherlens.app.ui.components.QrCodeImage
import com.gatherlens.app.ui.components.SecondaryButton
import com.gatherlens.app.ui.components.SectionTitle
import com.gatherlens.app.ui.components.StatusBadge
import com.gatherlens.app.ui.components.statusColor
import com.gatherlens.app.ui.components.statusLabel
import com.gatherlens.app.ui.theme.Amber
import com.gatherlens.app.ui.theme.Danger
import com.gatherlens.app.ui.theme.Ink
import com.gatherlens.app.ui.theme.LiveGreen
import com.gatherlens.app.ui.theme.Surface3
import com.gatherlens.app.ui.theme.TextHi
import com.gatherlens.app.ui.theme.TextLo
import com.gatherlens.app.util.buildInviteUri
import com.gatherlens.app.util.formatDateRange
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class EventDetailViewModel(private val container: AppContainer, private val eventId: String) : ViewModel() {
    val event: StateFlow<EventEntity?> =
        container.events.observeEvent(eventId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val members: StateFlow<List<MemberEntity>> =
        container.events.observeMembers(eventId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val myRecent: StateFlow<List<PhotoEntity>> =
        container.photos.observeMineRecent(eventId, 12).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val pendingJobs: StateFlow<List<UploadJobEntity>> =
        container.jobDao.observeByEvent(eventId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val backendConfig: StateFlow<BackendConfig?> =
        container.settings.settings.map { it.backend.takeIf { cfg -> cfg.isConfigured } }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val thumbs = ThumbModelCache(container.photos)

    var syncing by mutableStateOf(false)
    var notConfigured by mutableStateOf(false)

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages = _messages.asSharedFlow()

    init {
        viewModelScope.launch {
            container.photos.observeGallery(eventId).collect { thumbs.sync(it) }
        }
        refresh(silent = true)
    }

    fun refresh(silent: Boolean = false) {
        if (syncing) return
        viewModelScope.launch {
            syncing = true
            val backend = container.backend()
            if (backend == null) {
                notConfigured = true
                syncing = false
                if (!silent) _messages.tryEmit("Backend not configured. Add backend URL and publishable key in Settings.")
                return@launch
            }
            notConfigured = false
            val eventResult = container.events.syncEvent(eventId)
            val photosResult = container.photos.refresh(eventId)
            syncing = false
            if (!silent) {
                val failure = eventResult.exceptionOrNull() ?: photosResult.exceptionOrNull()
                _messages.tryEmit(if (failure == null) "Event synced" else "Sync failed: ${failure.message ?: "network error"}")
            }
        }
    }

    fun retryPending() {
        viewModelScope.launch {
            container.uploads.retryAll(eventId)
            _messages.tryEmit("Retrying pending uploads...")
        }
    }
}

@Composable
fun EventDetailScreen(
    vm: EventDetailViewModel,
    onBack: () -> Unit,
    onOpenCamera: () -> Unit,
    onOpenGallery: () -> Unit,
    onOpenAdmin: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val event by vm.event.collectAsStateWithLifecycle()
    val members by vm.members.collectAsStateWithLifecycle()
    val myRecent by vm.myRecent.collectAsStateWithLifecycle()
    val pendingJobs by vm.pendingJobs.collectAsStateWithLifecycle()
    val backendConfig by vm.backendConfig.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    LaunchedEffect(Unit) {
        vm.messages.collect { snackbarHostState.showSnackbar(it) }
    }

    Scaffold(
        containerColor = Ink,
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        val ev = event
        if (ev == null) {
            Column(Modifier.fillMaxSize().padding(padding)) {
                GatherLensTopBar(title = "Event", onBack = onBack)
                InfoNote(
                    "This event is no longer available on this phone. It may have been deleted from the cloud by the host.",
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)
                )
            }
            return@Scaffold
        }
        val myMembership = members.firstOrNull { it.id == ev.myMemberId }
        val memberPending = myMembership?.status == "pending"
        val memberActive = myMembership?.status == "active"
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
        ) {
            GatherLensTopBar(
                title = ev.name,
                subtitle = formatDateRange(ev.startAt, ev.endAt),
                onBack = onBack,
                actions = {
                    if (vm.syncing) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp).padding(end = 4.dp), strokeWidth = 2.dp, color = Amber)
                    } else {
                        IconButton(onClick = { vm.refresh() }) {
                            Icon(Icons.Outlined.Refresh, contentDescription = "Refresh", tint = TextHi)
                        }
                    }
                }
            )
            Column(Modifier.padding(horizontal = 20.dp)) {
                ErrorBanner(
                    message = when {
                        memberPending -> "Waiting for the host to approve you before you can shoot or upload."
                        ev.status == "active" && !memberActive -> "You are not an active member of this event."
                        else -> null
                    }
                )
                ErrorBanner(
                    message = if (vm.notConfigured) "Backend not configured. Add your backend URL and publishable key in Settings to sync and upload." else null,
                    onDismiss = null
                )
                if (vm.notConfigured) {
                    Spacer(Modifier.height(8.dp))
                    SecondaryButton(text = "Open Settings", onClick = onOpenSettings)
                    Spacer(Modifier.height(12.dp))
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill(
                        text = if (ev.status == "active") "Active" else ev.status.replaceFirstChar { it.uppercase() },
                        color = if (ev.status == "active") LiveGreen else TextLo
                    )
                    Pill(text = roleLabel(ev.myRole), color = Amber)
                    Pill(text = "Retention ${ev.retentionDays}d", color = TextLo)
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill(
                        text = when (ev.downloadPolicy) {
                            "originals" -> "Guest downloads: originals"
                            "thumbnails" -> "Guest downloads: thumbnails"
                            else -> "Guest downloads: off"
                        },
                        color = TextLo
                    )
                    Pill(text = if (ev.aiOptIn) "AI grouping opted in" else "AI off", color = if (ev.aiOptIn) Amber else TextLo)
                }

                Spacer(Modifier.height(16.dp))
                GatherLensCard {
                    Text("Invite guests", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Guests scan this once in GatherLens (or type the code). Each guest signs in once.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextLo
                    )
                    Spacer(Modifier.height(14.dp))
                    val inviteUri = buildInviteUri(
                        token = ev.joinToken,
                        backendUrl = backendConfig?.url,
                        backendKey = backendConfig?.anonKey
                    )
                    QrCodeImage(
                        content = inviteUri,
                        modifier = Modifier.size(220.dp).align(Alignment.CenterHorizontally)
                    )
                    Spacer(Modifier.height(14.dp))
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = Surface3
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            Text("INVITE CODE", style = MaterialTheme.typography.labelSmall, color = TextLo)
                            Spacer(Modifier.height(3.dp))
                            Text(ev.joinToken, style = MaterialTheme.typography.bodyMedium, color = TextHi, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        SecondaryButton(
                            text = "Copy code",
                            onClick = {
                                clipboard.setText(AnnotatedString(ev.joinToken))
                                toast(context, "Invite code copied")
                            },
                            modifier = Modifier.weight(1f),
                            icon = Icons.Outlined.ContentCopy
                        )
                        SecondaryButton(
                            text = "Share",
                            onClick = {
                                val invite = "Join \"${ev.name}\" on GatherLens, the live event camera.\n" +
                                    "Invite code: ${ev.joinToken}\n" +
                                    "GatherLens invite link: $inviteUri"
                                val intent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, invite)
                                }
                                runCatching { context.startActivity(Intent.createChooser(intent, "Share invite")) }
                            },
                            modifier = Modifier.weight(1f),
                            icon = Icons.Outlined.Share
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))
                if (ev.status == "active" && memberActive) {
                    PrimaryButton(text = "Open camera", onClick = onOpenCamera, icon = Icons.Outlined.CameraAlt)
                } else if (ev.status == "active" && memberPending) {
                    InfoNote(
                        "Your join request is with the host. You can shoot and upload as soon as they approve you in their dashboard."
                    )
                    Spacer(Modifier.height(8.dp))
                    SecondaryButton(
                        text = "Check approval status",
                        onClick = { vm.refresh() },
                        icon = Icons.Outlined.Refresh
                    )
                } else if (ev.status != "active") {
                    InfoNote("This event is closed. New shots are blocked, but confirmed photos remain in the live gallery.")
                } else {
                    InfoNote("You are not an active member of this event, so new shots are blocked.")
                }
                if (memberActive) {
                    Spacer(Modifier.height(8.dp))
                    SecondaryButton(text = "Live gallery", onClick = onOpenGallery, icon = Icons.Outlined.PhotoLibrary)
                    if (ev.myRole == "host" || ev.myRole == "co-host") {
                        Spacer(Modifier.height(8.dp))
                        SecondaryButton(text = "Host dashboard", onClick = onOpenAdmin, icon = Icons.Outlined.AdminPanelSettings)
                    }
                }

                if (pendingJobs.isNotEmpty()) {
                    Spacer(Modifier.height(18.dp))
                    val needsAttention = pendingJobs.count { it.state == PhotoStatus.NEEDS_ATTENTION }
                    GatherLensCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "${pendingJobs.size} photo${if (pendingJobs.size == 1) "" else "s"} still pending on this phone",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    if (needsAttention > 0)
                                        "$needsAttention need attention. Check your connection and backend settings, then retry."
                                    else
                                        "Encrypted in the local vault. WorkManager uploads automatically when you are online.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (needsAttention > 0) Danger else TextLo
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        pendingJobs.take(4).forEach { job ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "Attempt ${job.attempts}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextLo,
                                    modifier = Modifier.width(78.dp)
                                )
                                StatusBadge(job.state)
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        SecondaryButton(text = "Retry pending uploads", onClick = { vm.retryPending() }, icon = Icons.Outlined.Refresh)
                    }
                }

                Spacer(Modifier.height(18.dp))
                SectionTitle("My recent shots")
                if (myRecent.isEmpty()) {
                    InfoNote("Shots you take show up here with their upload status: queued, uploading, in gallery, or needs attention.")
                } else {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(myRecent, key = { it.id }) { photo ->
                            Box(
                                modifier = Modifier.size(92.dp).clip(RoundedCornerShape(14.dp)).background(Surface3)
                            ) {
                                val model = vm.thumbs.model(photo.id) ?: photo.localThumbPath
                                if (model != null) {
                                    AsyncImage(
                                        model = model,
                                        contentDescription = "My shot",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                                Text(
                                    text = statusLabel(photo.status),
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .fillMaxWidth()
                                        .background(Ink.copy(alpha = 0.68f))
                                        .padding(horizontal = 4.dp, vertical = 3.dp),
                                    color = statusColor(photo.status),
                                    style = MaterialTheme.typography.labelSmall,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(18.dp))
                SectionTitle("People (${members.size})")
                GatherLensCard {
                    if (members.isEmpty()) {
                        Text("No members synced yet.", style = MaterialTheme.typography.bodySmall, color = TextLo)
                    } else {
                        members.forEachIndexed { index, member ->
                            if (index > 0) Spacer(Modifier.height(10.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                InitialsAvatar(name = member.displayName)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(member.displayName, style = MaterialTheme.typography.titleSmall, color = TextHi)
                                    Text(roleLabel(member.role), style = MaterialTheme.typography.bodySmall, color = TextLo)
                                }
                                if (member.pendingCount > 0) {
                                    Pill(text = "${member.pendingCount} pending", color = Amber)
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))
                InfoNote(
                    "How uploads work: each shot is compressed into a thumbnail + original, encrypted in a temporary local vault while pending, " +
                        "uploaded directly to your own cloud bucket with short-lived signed URLs, then committed with a device-generated photo id. " +
                        "The local full-res copy is deleted only after the cloud confirms it. Retention and expiry fields are stored as policy; automated purge is simulated in this prototype."
                )
                Spacer(Modifier.height(28.dp))
            }
        }
    }
}

private fun toast(context: android.content.Context, message: String) {
    android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
}
