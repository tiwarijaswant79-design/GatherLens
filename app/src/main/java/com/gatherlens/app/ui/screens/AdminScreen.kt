package com.gatherlens.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil.compose.AsyncImage
import com.gatherlens.app.AppContainer
import com.gatherlens.app.data.PhotoProcessor
import com.gatherlens.app.data.decodeMoments
import com.gatherlens.app.data.local.EventEntity
import com.gatherlens.app.data.local.MemberEntity
import com.gatherlens.app.data.local.PhotoEntity
import com.gatherlens.app.data.local.PhotoStatus
import com.gatherlens.app.data.local.UploadJobEntity
import com.gatherlens.app.data.remote.AuditDto
import com.gatherlens.app.data.remote.MomentDto
import com.gatherlens.app.ui.ThumbModelCache
import com.gatherlens.app.ui.components.GatherLensCard
import com.gatherlens.app.ui.components.GatherLensTopBar
import com.gatherlens.app.ui.components.ChoiceChip
import com.gatherlens.app.ui.components.InfoNote
import com.gatherlens.app.ui.components.InitialsAvatar
import com.gatherlens.app.ui.components.Pill
import com.gatherlens.app.ui.components.SecondaryButton
import com.gatherlens.app.ui.components.SectionTitle
import com.gatherlens.app.ui.components.StatusBadge
import com.gatherlens.app.ui.components.statusColor
import com.gatherlens.app.ui.theme.Amber
import com.gatherlens.app.ui.theme.Danger
import com.gatherlens.app.ui.theme.Ink
import com.gatherlens.app.ui.theme.LiveGreen
import com.gatherlens.app.ui.theme.Surface2
import com.gatherlens.app.ui.theme.Surface3
import com.gatherlens.app.ui.theme.Teal
import com.gatherlens.app.ui.theme.TextHi
import com.gatherlens.app.ui.theme.TextLo
import com.gatherlens.app.util.formatBytes
import com.gatherlens.app.util.formatDate
import com.gatherlens.app.util.formatRelative
import com.gatherlens.app.util.parseIsoMillis
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class AdminViewModel(private val container: AppContainer, private val eventId: String) : ViewModel() {
    val event: StateFlow<EventEntity?> =
        container.events.observeEvent(eventId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val members: StateFlow<List<MemberEntity>> =
        container.events.observeMembers(eventId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val photos: StateFlow<List<PhotoEntity>> =
        container.photos.observeGallery(eventId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val moderated: StateFlow<List<PhotoEntity>> =
        container.photos.observeModerated(eventId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val jobs: StateFlow<List<UploadJobEntity>> =
        container.jobDao.observeByEvent(eventId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val moments: StateFlow<List<MomentDto>> = event
        .map { ev -> ev?.let { decodeMoments(container.json, it.momentsJson) } ?: emptyList() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // NEW: Pending member display names awaiting host approval
    private val _pendingMembers = MutableStateFlow<List<MemberEntity>>(emptyList())
    val pendingMembers: StateFlow<List<MemberEntity>> = _pendingMembers.asStateFlow()

    // NEW: Upload approval queue - photos waiting for host confirmation
    private val _uploadQueue = MutableStateFlow<List<PhotoEntity>>(emptyList())
    val uploadQueue: StateFlow<List<PhotoEntity>> = _uploadQueue.asStateFlow()

    // NEW: Event management
    private val _event = MutableStateFlow<EventEntity?>(null)
    val event: StateFlow<EventEntity?> = _event.asStateFlow()

    private val _audit = MutableStateFlow<List<AuditDto>>(emptyList())
    val audit: StateFlow<List<AuditDto>> = _audit

    var busy by mutableStateOf(false)
    var working by mutableStateOf<String?>(null)

    val thumbs = ThumbModelCache(container.photos)

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages = _messages.asSharedFlow()

    init {
        viewModelScope.launch {
            container.photos.observeAll(eventId).collect { thumbs.sync(it) }
            // Observe pending members from the backend
            container.events.observePendingMembers(eventId).collect { _pendingMembers.value = it }
            // Observe upload approval queue
            container.photos.observeUploadQueue(eventId).collect { _uploadQueue.value = it }
            // Observe event details
            container.events.observeEvent(eventId).collect { _event.value = it }
        }
        refresh(silent = true)
    }

    fun refresh(silent: Boolean = false) {
        if (busy) return
        viewModelScope.launch {
            busy = true
            container.events.syncEvent(eventId)
            container.photos.refresh(eventId)
            loadAudit()
            busy = false
            if (!silent) _messages.tryEmit("Dashboard refreshed")
        }
    }

    private suspend fun loadAudit() {
        container.events.fetchAudit(eventId).onSuccess { _audit.value = it }
    }

    fun moderate(photo: PhotoEntity, action: String) {
        val ev = event.value ?: return
        viewModelScope.launch {
            working = "$action:${photo.id}"
            container.photos.moderate(ev.myMemberId, photo.id, action)
                .onSuccess { _messages.tryEmit(moderationMessage(action)) }
                .onFailure { _messages.tryEmit(it.message ?: "Moderation failed") }
            loadAudit()
            working = null
        }
    }

    private fun moderationMessage(action: String): String = when (action) {
        "hide" -> "Photo hidden from the live gallery"
        "remove" -> "Photo removed from the gallery"
        "restore" -> "Photo kept in the live gallery"
        else -> "Photo updated"
    }

    fun updatePolicy(retentionDays: Int, downloadPolicy: String, aiOptIn: Boolean) {
        val ev = event.value ?: return
        viewModelScope.launch {
            working = "policy"
            container.events.updatePolicy(ev.myMemberId, eventId, retentionDays, downloadPolicy, aiOptIn)
                .onSuccess { _messages.tryEmit("Event policy updated") }
                .onFailure { _messages.tryEmit(it.message ?: "Could not update policy") }
            loadAudit()
            working = null
        }
    }

    fun retryPending() {
        viewModelScope.launch {
            container.uploads.retryAll(eventId)
            _messages.tryEmit("Retrying pending uploads on this phoneâ€¦")
        }
    }

    // NEW: Create a new event
    fun createEvent(name: String, hostName: String?, startAt: String?, endAt: String?, retentionDays: Int, downloadPolicy: String, aiOptIn: Boolean) {
        val ev = event.value ?: return
        viewModelScope.launch {
            working = "create-event"
            container.events.createEvent(ev.myMemberId, name, hostName ?: "Admin", startAt, endAt, retentionDays, downloadPolicy, aiOptIn)
                .onSuccess { newEvent =>
                    _event.value = newEvent
                    _messages.tryEmit("Event '${newEvent.name}' created successfully")
                }
                .onFailure { err =>
                    _messages.tryEmit(it.message ?: "Failed to create event: ${err.message}")
                }
            working = null
        }
    }

    // NEW: Update an existing event
    fun updateEvent(name: String?, hostName: String?, startAt: String?, endAt: String?, retentionDays: Int, downloadPolicy: String, aiOptIn: Boolean) {
        val ev = event.value ?: return
        viewModelScope.launch {
            working = "update-event"
            container.events.updateEvent(ev.myMemberId, eventId, name ?: ev.name, hostName ?: ev.hostName, startAt ?: ev.startAt, endAt ?: ev.endAt, retentionDays, downloadPolicy, aiOptIn)
                .onSuccess { updatedEvent =>
                    _event.value = updatedEvent
                    _messages.tryEmit("Event '${updatedEvent.name}' updated successfully")
                }
                .onFailure { err =>
                    _messages.tryEmit(it.message ?: "Failed to update event: ${err.message}")
                }
            working = null
        }
    }

    // NEW: Delete an event
    fun deleteEvent() {
        val ev = event.value ?: return
        viewModelScope.launch {
            working = "delete-event"
            container.events.deleteEvent(ev.myMemberId, eventId)
                .onSuccess { _messages.tryEmit("Event '${ev.name}' deleted successfully") }
                .onFailure { err =>
                    _messages.tryEmit(it.message ?: "Failed to delete event: ${err.message}")
                }
            // Navigate back or reset state
            _event.value = null
            working = null
        }
    }

    // NEW: Approve a member's display name
    fun approveMemberDisplayName(memberId: String, displayName: String) {
        val ev = event.value ?: return
        viewModelScope.launch {
            working = "approve-member:$memberId"
            container.events.approveMemberDisplayName(ev.myMemberId, eventId, memberId, displayName)
                .onSuccess { _messages.tryEmit("Display name '$displayName' approved for ${memberId.take(8)}…") }
                .onFailure { _messages.tryEmit(it.message ?: "Failed to approve display name") }
            loadAudit()
            working = null
        }
    }

    // NEW: Reject a member's display name (removes from members)
    fun rejectMemberDisplayName(memberId: String) {
        val ev = event.value ?: return
        viewModelScope.launch {
            working = "reject-member:$memberId"
            container.events.rejectMemberDisplayName(ev.myMemberId, eventId, memberId)
                .onSuccess { _messages.tryEmit("Display name rejected for ${memberId.take(8)}…") }
                .onFailure { _messages.tryEmit(it.message ?: "Failed to reject display name") }
            loadAudit()
            working = null
        }
    }

    // NEW: Approve a photo upload into the gallery
    fun approveUpload(photoId: String) {
        val ev = event.value ?: return
        viewModelScope.launch {
            working = "approve-upload:$photoId"
            container.photos.approveUpload(ev.myMemberId, eventId, photoId)
                .onSuccess { _messages.tryEmit("Photo approved and added to gallery") }
                .onFailure { _messages.tryEmit(it.message ?: "Failed to approve upload") }
            loadAudit()
            working = null
        }
    }

    // NEW: Reject a photo upload (removes from queue)
    fun rejectUpload(photoId: String) {
        val ev = event.value ?: return
        viewModelScope.launch {
            working = "reject-upload:$photoId"
            container.photos.rejectUpload(ev.myMemberId, eventId, photoId)
                .onSuccess { _messages.tryEmit("Photo rejected - not added to gallery") }
                .onFailure { _messages.tryEmit(it.message ?: "Failed to reject upload") }
            loadAudit()
            working = null
        }
    }
}

/** Groups confirmed photos whose SHA-256 matches or whose perceptual hashes are within Hamming distance 8. */
fun findDuplicateClusters(photos: List<PhotoEntity>): List<List<PhotoEntity>> {
    val list = photos.filter { it.status == PhotoStatus.CONFIRMED }
    val parent = IntArray(list.size) { it }
    fun find(x: Int): Int {
        var r = x
        while (parent[r] != r) r = parent[r]
        var c = x
        while (parent[c] != r) {
            val next = parent[c]
            parent[c] = r
            c = next
        }
        return r
    }
    fun union(a: Int, b: Int) {
        val ra = find(a)
        val rb = find(b)
        if (ra != rb) parent[rb] = ra
    }
    for (i in list.indices) {
        for (j in i + 1 until list.size) {
            val a = list[i]
            val b = list[j]
            val sameSha = a.sha256.isNotBlank() && a.sha256 == b.sha256
            val near = a.pHash.isNotBlank() && b.pHash.isNotBlank() &&
                PhotoProcessor.hamming(a.pHash, b.pHash) <= 8
            if (sameSha || near) union(i, j)
        }
    }
    return list.indices.groupBy { find(it) }.values.map { idxs -> idxs.map { list[it] } }.filter { it.size >= 2 }
}

@Composable
fun AdminScreen(vm: AdminViewModel, onBack: () -> Unit) {
    val event by vm.event.collectAsStateWithLifecycle()
    val members by vm.members.collectAsStateWithLifecycle()
    val photos by vm.photos.collectAsStateWithLifecycle()
    val moderated by vm.moderated.collectAsStateWithLifecycle()
    val jobs by vm.jobs.collectAsStateWithLifecycle()
    val moments by vm.moments.collectAsStateWithLifecycle()
    val audit by vm.audit.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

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
                GatherLensTopBar(title = "Host dashboard", onBack = onBack)
                Text("Loading dashboardâ€¦", modifier = Modifier.padding(20.dp), color = TextLo)
            }
            return@Scaffold
        }

        var policyRetention by remember(ev.id) { mutableStateOf(ev.retentionDays) }
        var policyDownload by remember(ev.id) { mutableStateOf(ev.downloadPolicy) }
        var policyAi by remember(ev.id) { mutableStateOf(ev.aiOptIn) }
        LaunchedEffect(ev.retentionDays, ev.downloadPolicy, ev.aiOptIn) {
            policyRetention = ev.retentionDays
            policyDownload = ev.downloadPolicy
            policyAi = ev.aiOptIn
        }

        val clusters = remember(photos) { findDuplicateClusters(photos) }
        val attentionCount = jobs.count { it.state == PhotoStatus.NEEDS_ATTENTION }
        val memberNames = remember(members) { members.associate { it.id to it.displayName } }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
        ) {
            GatherLensTopBar(
                title = "Host dashboard",
                subtitle = ev.name,
                onBack = onBack,
                actions = {
                    if (vm.busy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp).padding(end = 4.dp),
                            strokeWidth = 2.dp,
                            color = Amber
                        )
                    } else {
                        IconButton(onClick = { vm.refresh() }) {
                            Icon(Icons.Outlined.Refresh, contentDescription = "Refresh", tint = TextHi)
                        }
                    }
                }
            )
            Column(Modifier.padding(horizontal = 20.dp)) {

                // 1. Stats
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatCard(value = "${photos.size}", label = "In live gallery", modifier = Modifier.weight(1f))
                    StatCard(value = "${members.size}", label = "Members", modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatCard(
                        value = "${jobs.size}",
                        label = if (attentionCount > 0) "Pending Â· $attentionCount stuck" else "Pending uploads",
                        valueColor = if (attentionCount > 0) Danger else Amber,
                        modifier = Modifier.weight(1f)
                    )
                    StatCard(value = "${moderated.size}", label = "Hidden / removed", modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "Cloud gallery copy: ${formatBytes(photos.sumOf { it.bytes })} across ${photos.size} confirmed shot${if (photos.size == 1) "" else "s"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextLo
                )

                // 2. Policy
                Spacer(Modifier.height(14.dp))
                GatherLensCard {
                    Text("Event policy", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Changes apply to the cloud event record and are written to the audit log.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextLo
                    )
                    Spacer(Modifier.height(12.dp))
                    Text("RETENTION (POLICY FIELD Â· SIMULATED PURGE)", style = MaterialTheme.typography.labelSmall, color = TextLo)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(30 to "30 days", 90 to "90 days", 365 to "1 year").forEach { (days, label) ->
                            ChoiceChip(text = label, selected = policyRetention == days, onClick = { policyRetention = days })
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("GUEST DOWNLOADS", style = MaterialTheme.typography.labelSmall, color = TextLo)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("originals" to "Originals", "thumbnails" to "Thumbnails", "none" to "Off").forEach { (value, label) ->
                            ChoiceChip(text = label, selected = policyDownload == value, onClick = { policyDownload = value })
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Opt-in AI grouping", style = MaterialTheme.typography.titleSmall, color = TextHi)
                            Text(
                                "When on, the dashboard shows metadata-based groups by day and moment.",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextLo
                            )
                        }
                        Switch(checked = policyAi, onCheckedChange = { policyAi = it })
                    }
                    Spacer(Modifier.height(10.dp))
                    SecondaryButton(
                        text = if (vm.working == "policy") "Savingâ€¦" else "Apply policy",
                        onClick = { vm.updatePolicy(policyRetention, policyDownload, policyAi) },
                        enabled = vm.working == null
                    )
                }

                // 3. Pending on this phone
                if (jobs.isNotEmpty()) {
                    SectionTitle("Pending uploads on this phone")
                    GatherLensCard {
                        if (attentionCount > 0) {
                            Text(
                                "$attentionCount shot${if (attentionCount == 1) "" else "s"} need attention. Retry once your connection and backend settings are fixed â€” the original stays in the encrypted local vault until confirmed.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Danger
                            )
                            Spacer(Modifier.height(8.dp))
                        }
                        jobs.take(5).forEach { job ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                StatusBadge(job.state)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "attempts: ${job.attempts}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextLo,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    job.lastError?.take(42) ?: "",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextLo,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        SecondaryButton(
                            text = "Retry pending uploads",
                            onClick = { vm.retryPending() },
                            icon = Icons.Outlined.Refresh
                        )
                    }
                }

                // 4. Duplicate clusters
                SectionTitle("Duplicate review")
                if (clusters.isEmpty()) {
                    InfoNote(
                        "No near-duplicates detected. GatherLens compares each confirmed photo's SHA-256 (exact copy) and a 64-bit perceptual hash " +
                            "(Hamming distance â‰¤ 8, visually similar) and always leaves keep / hide / remove to a human."
                    )
                } else {
                    clusters.forEachIndexed { index, cluster ->
                        GatherLensCard(modifier = Modifier.padding(bottom = 10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "Cluster ${index + 1} Â· ${cluster.size} similar shots",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f)
                                )
                                Pill(text = "Human review", color = Amber)
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Same/near-identical hashes. Nothing is auto-deleted â€” pick which copies stay.",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextLo
                            )
                            Spacer(Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                val bestId = cluster.maxByOrNull { it.bytes }?.id
                                cluster.forEach { photo ->
                                    Column(Modifier.width(136.dp)) {
                                        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)).background(Surface3)) {
                                            AsyncImage(
                                                model = vm.thumbs.model(photo.id) ?: photo.localThumbPath,
                                                contentDescription = "Similar photo by ${photo.contributorName}",
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                            if (photo.id == bestId) {
                                                Box(Modifier.align(Alignment.TopStart).padding(4.dp)) {
                                                    Pill(text = "Largest", color = LiveGreen)
                                                }
                                            }
                                        }
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            photo.contributorName,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = TextHi,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            "${formatRelative(photo.capturedAt)} Â· ${formatBytes(photo.bytes)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = TextLo,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Spacer(Modifier.height(4.dp))
                                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            MiniAction("Keep", LiveGreen, vm.working == null) { vm.moderate(photo, "restore") }
                                            MiniAction("Hide", Amber, vm.working == null) { vm.moderate(photo, "hide") }
                                            MiniAction("Remove", Danger, vm.working == null) { vm.moderate(photo, "remove") }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Text(
                        "â€œKeepâ€ confirms the shot stays in the gallery. Use Hide to take it out of the live gallery but keep it recoverable below, or Remove to mark it removed.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextLo
                    )
                }

                // 5. Members & pending display names
                SectionTitle("Guests & pending queues")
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
                                    Text(
                                        "${roleLabel(member.role)} Â· joined ${formatRelative(member.joinedAt)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextLo
                                    )
                                }
                                if (member.pendingCount > 0) {
                                    Pill(text = "${member.pendingCount} pending", color = Amber)
                                } else {
                                    Pill(text = "Caught up", color = LiveGreen)
                                }
                            }
                            // Show approval badge if display name is pending host approval
                            if (member.pendingCount > 0 && member.role != "host") {
                                Spacer(Modifier.width(4.dp))
                                Badge(text = "Host approval needed", color = Amber, modifier = Modifier.padding(4.dp))
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Pending counts are reported by each guest's device as shots wait in its encrypted local queue.",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextLo
                        )
                    }
                }

                // NEW: Pending display names awaiting host approval
                if (vm.pendingMembers.isNotEmpty()) {
                    SectionTitle("Pending display names")
                    GatherLensCard {
                        vm.pendingMembers.forEachIndexed { index, member ->
                            if (index > 0) Spacer(Modifier.height(8.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                InitialsAvatar(name = member.displayName)
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(member.displayName, style = MaterialTheme.typography.titleSmall, color = TextHi)
                                    Text(
                                        "${member.role} · waiting host approval",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextLo
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.fillMaxWidth()) {
                                    SecondaryButton(
                                        text = "Approve",
                                        onClick = { vm.approveMemberDisplayName(member.id, member.displayName) },
                                        enabled = vm.working == null
                                    )
                                    SecondaryButton(
                                        text = "Reject",
                                        onClick = { vm.rejectMemberDisplayName(member.id) },
                                        enabled = vm.working == null,
                                        icon = Icons.Outlined.Close
                                    )
                                }
                            }
                        }
                    }
                }

                // NEW: Upload approval queue - photos waiting for host confirmation
                if (vm.uploadQueue.isNotEmpty()) {
                    SectionTitle("Upload approval queue")
                    GatherLensCard {
                        vm.uploadQueue.forEachIndexed { index, photo ->
                            if (index > 0) Spacer(Modifier.height(8.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).background(Surface3)) {
                                    AsyncImage(
                                        model = vm.thumbs.model(photo.id) ?: photo.localThumbPath,
                                        contentDescription = "Pending upload by ${photo.contributorName}",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(photo.contributorName, style = MaterialTheme.typography.titleSmall, color = TextHi)
                                    Text(
                                        "${formatRelative(photo.capturedAt)} · ${formatBytes(photo.bytes)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextLo,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.fillMaxWidth()) {
                                    SecondaryButton(
                                        text = "Approve",
                                        onClick = { vm.approveUpload(photo.id) },
                                        enabled = vm.working == null
                                    )
                                    SecondaryButton(
                                        text = "Reject",
                                        onClick = { vm.rejectUpload(photo.id) },
                                        enabled = vm.working == null,
                                        icon = Icons.Outlined.Close
                                    )
                                }
                            }
                        }
                    }
                }

                // NEW: Event management section
                if (vm.event.value != null) {
                    SectionTitle("Event management")
                    GatherLensCard {
                        var eventName by remember(vm.event.value.id) { mutableStateOf(vm.event.value.name) }
                        var hostDisplay by remember(vm.event.value.id) { mutableStateOf(vm.event.value.hostName ?: "Admin") }
                        var retentionDays by remember(vm.event.value.id) { mutableStateOf(vm.event.value.retentionDays) }
                        var downloadPolicy by remember(vm.event.value.id) { mutableStateOf(vm.event.value.downloadPolicy) }
                        var aiOptIn by remember(vm.event.value.id) { mutableStateOf(vm.event.value.aiOptIn) }
                        
                        Spacer(Modifier.height(8.dp))
                        TextField(
                            value = eventName,
                            onValueChange = { eventName = it },
                            label = { Text("Event name", style = MaterialTheme.typography.bodySmall, color = TextHi) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(8.dp))
                        TextField(
                            value = hostDisplay,
                            onValueChange = { hostDisplay = it },
                            label = { Text("Host display name", style = MaterialTheme.typography.bodySmall, color = TextHi) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(30 to "30 days", 90 to "90 days", 365 to "1 year").forEach { (days, label) ->
                                ChoiceChip(text = label, selected = retentionDays == days, onClick = { retentionDays = days })
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("originals" to "Originals", "thumbnails" to "Thumbnails", "none" to "Off").forEach { (value, label) ->
                                ChoiceChip(text = label, selected = downloadPolicy == value, onClick = { downloadPolicy = value })
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Column(Modifier.padding(4.dp)) {
                            Text("Opt-in AI grouping", style = MaterialTheme.typography.titleSmall, color = TextHi)
                            Switch(checked = aiOptIn, onCheckedChange = { aiOptIn = it })
                        }
                        Spacer(Modifier.height(12.dp))
                        SecondaryButton(
                            text = vm.working == null && !eventName.isEmpty() ? "Create Event" : vm.working,
                            onClick = vm.working == null && !eventName.isEmpty() ? { vm.createEvent(eventName, hostDisplay, null, null, retentionDays, downloadPolicy, aiOptIn) } : {},
                            enabled = vm.working == null && !eventName.isEmpty()
                        )
                        Spacer(Modifier.height(8.dp))
                        if (vm.working != null) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), color = Amber)
                        }
                        Spacer(Modifier.height(8.dp))
                        SecondaryButton(
                            text = "Delete Event",
                            onClick = { vm.deleteEvent() },
                            modifier = Modifier.fillMaxWidth(),
                            icon = Icons.Outlined.Delete,
                            colors = SecondaryButtonColors(default = Danger, pressed = Danger)
                        )
                    }
                }

                // 6. Opt-in AI grouping
                SectionTitle("AI grouping (opt-in)")
                GatherLensCard {
                    if (!ev.aiOptIn) {
                        Text(
                            "AI grouping is off for this event.",
                            style = MaterialTheme.typography.titleSmall,
                            color = TextHi
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Turn it on in Event policy above to see live photos grouped by capture day and chosen moment. Grouping uses metadata only â€” no face or outfit recognition.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextLo
                        )
                    } else {
                        Text(
                            "Grouped from metadata (capture date + moment chosen in the camera). Not image recognition.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextLo
                        )
                        val byDay = remember(photos) { photos.groupBy { formatDate(it.capturedAt) } }
                        byDay.forEach { (day, list) ->
                            Spacer(Modifier.height(12.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(day, style = MaterialTheme.typography.titleSmall, color = TextHi, modifier = Modifier.weight(1f))
                                Text("${list.size} photo${if (list.size == 1) "" else "s"}", style = MaterialTheme.typography.labelSmall, color = TextLo)
                            }
                            Spacer(Modifier.height(6.dp))
                            AiThumbRow(list, vm)
                        }
                        val momentGroups = buildList {
                            moments.forEach { moment ->
                                val list = photos.filter { it.momentId == moment.id }
                                if (list.isNotEmpty()) add(moment.name to list)
                            }
                            val noMoment = photos.filter { p -> moments.none { it.id == p.momentId } }
                            if (noMoment.isNotEmpty() && moments.isNotEmpty()) add("No moment" to noMoment)
                        }
                        if (momentGroups.isNotEmpty()) {
                            Spacer(Modifier.height(14.dp))
                            Text("By moment", style = MaterialTheme.typography.titleSmall, color = TextHi)
                            momentGroups.forEach { (name, list) ->
                                Spacer(Modifier.height(8.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Pill(text = name, color = Teal)
                                    Spacer(Modifier.width(8.dp))
                                    Text("${list.size} photo${if (list.size == 1) "" else "s"}", style = MaterialTheme.typography.labelSmall, color = TextLo)
                                }
                                Spacer(Modifier.height(6.dp))
                                AiThumbRow(list, vm)
                            }
                        }
                        if (photos.isEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            Text("Grouping appears once photos are confirmed in the gallery.", style = MaterialTheme.typography.bodySmall, color = TextLo)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Surface(shape = RoundedCornerShape(12.dp), color = Surface3) {
                        Column(Modifier.padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Planned Â· not implemented", style = MaterialTheme.typography.labelMedium, color = Amber, modifier = Modifier.weight(1f))
                                Pill(text = "Mock", color = TextLo)
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "Outfit grouping, face grouping and natural-language search are roadmap items only. This build does not analyze image pixels with AI and does not do server-side face recognition.",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextLo
                            )
                        }
                    }
                }

                // 7. Hidden / removed
                SectionTitle("Hidden & removed photos")
                GatherLensCard {
                    if (moderated.isEmpty()) {
                        Text(
                            "Nothing hidden or removed. Photos you hide or remove land here so you can restore them.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextLo
                        )
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            moderated.forEach { photo ->
                                Column(Modifier.width(132.dp)) {
                                    Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)).background(Surface3)) {
                                        AsyncImage(
                                            model = vm.thumbs.model(photo.id) ?: photo.localThumbPath,
                                            contentDescription = "Moderated photo by ${photo.contributorName}",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                        Box(Modifier.align(Alignment.TopStart).padding(4.dp)) {
                                            StatusBadge(photo.status)
                                        }
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        photo.contributorName,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = TextHi,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        MiniAction("Restore", LiveGreen, vm.working == null) { vm.moderate(photo, "restore") }
                                        MiniAction("Remove", Danger, vm.working == null) { vm.moderate(photo, "remove") }
                                    }
                                }
                            }
                        }
                    }
                }

                // 8. Audit
                SectionTitle("Audit log")
                GatherLensCard {
                    if (audit.isEmpty()) {
                        Text(
                            "No audit entries yet. Host actions (policy changes, moderation) and joins are recorded server-side.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextLo
                        )
                    } else {
                        audit.forEachIndexed { index, entry ->
                            if (index > 0) Spacer(Modifier.height(8.dp))
                            Row(verticalAlignment = Alignment.Top) {
                                Box(
                                    Modifier.padding(top = 5.dp).size(7.dp).clip(RoundedCornerShape(50)).background(Amber)
                                )
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        auditLabel(entry.action),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = TextHi
                                    )
                                    val actor = entry.actorId?.let { memberNames[it] } ?: "System"
                                    val time = parseIsoMillis(entry.at)?.let { formatRelative(it) } ?: ""
                                    Text(
                                        buildString {
                                            append(actor)
                                            if (!entry.targetId.isNullOrBlank()) append(" Â· target ${entry.targetId.take(8)}â€¦")
                                            if (time.isNotBlank()) append(" Â· $time")
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextLo
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))
                InfoNote(
                    "Prototype honesty: retention/expiry are stored policies with simulated purge, and Supabase anon access is permissive in the bundled schema for a 5-day demo. " +
                        "Add real auth and stricter RLS before using GatherLens at a private event."
                )
                Spacer(Modifier.height(28.dp))
            }
        }
    }
}

@Composable
private fun StatCard(value: String, label: String, modifier: Modifier = Modifier, valueColor: Color = TextHi) {
    Surface(modifier = modifier, shape = RoundedCornerShape(16.dp), color = Surface2, contentColor = TextHi) {
        Column(Modifier.padding(14.dp)) {
            Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = valueColor)
            Text(label, style = MaterialTheme.typography.bodySmall, color = TextLo)
        }
    }
}

@Composable
private fun MiniAction(text: String, color: Color, enabled: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(8.dp),
        color = color.copy(alpha = 0.16f),
        contentColor = color
    ) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun AiThumbRow(list: List<PhotoEntity>, vm: AdminViewModel) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        list.forEach { photo ->
            Box(Modifier.size(76.dp).clip(RoundedCornerShape(12.dp)).background(Surface3)) {
                AsyncImage(
                    model = vm.thumbs.model(photo.id) ?: photo.localThumbPath,
                    contentDescription = "Grouped photo by ${photo.contributorName}",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}

private fun auditLabel(action: String): String = when (action) {
    "create_event" -> "Event created"
    "join_event" -> "Guest joined"
    "commit_photo" -> "Photo committed"
    "moderate_photo" -> "Photo moderated"
    "update_event_policy" -> "Event policy updated"
    "sync_pending" -> "Pending count updated"
    else -> action.replace('_', ' ').replaceFirstChar { it.uppercase() }
}
