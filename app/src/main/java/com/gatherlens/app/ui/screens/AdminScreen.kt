package com.gatherlens.app.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.TextButton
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
import com.gatherlens.app.ui.components.ChoiceChip
import com.gatherlens.app.ui.components.GatherLensCard
import com.gatherlens.app.ui.components.GatherLensTopBar
import com.gatherlens.app.ui.components.InfoNote
import com.gatherlens.app.ui.components.InitialsAvatar
import com.gatherlens.app.ui.components.Pill
import com.gatherlens.app.ui.components.SecondaryButton
import com.gatherlens.app.ui.components.SectionTitle
import com.gatherlens.app.ui.components.StatusBadge
import com.gatherlens.app.ui.theme.Amber
import com.gatherlens.app.ui.theme.Danger
import com.gatherlens.app.ui.theme.Ink
import com.gatherlens.app.ui.theme.LiveGreen
import com.gatherlens.app.ui.theme.Surface1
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
            _messages.tryEmit("Retrying pending uploads on this phone...")
        }
    }

    /**
     * Removes the local copy of this event (event row, members, photos and
     * queued upload jobs). Server data on other devices is not touched.
     */
    fun deleteLocalEvent(onDeleted: () -> Unit) {
        if (working != null) return
        viewModelScope.launch {
            working = "delete-event"
            container.events.deleteLocalEvent(eventId)
                .onSuccess {
                    _messages.tryEmit("Event removed from this device")
                    working = null
                    onDeleted()
                }
                .onFailure {
                    _messages.tryEmit(it.message ?: "Failed to remove event")
                    working = null
                }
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
fun AdminScreen(vm: AdminViewModel, onBack: () -> Unit, approvals: @Composable (EventEntity) -> Unit = {}) {
    val event by vm.event.collectAsStateWithLifecycle()
    val members by vm.members.collectAsStateWithLifecycle()
    val photos by vm.photos.collectAsStateWithLifecycle()
    val moderated by vm.moderated.collectAsStateWithLifecycle()
    val jobs by vm.jobs.collectAsStateWithLifecycle()
    val moments by vm.moments.collectAsStateWithLifecycle()
    val audit by vm.audit.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showDeleteDialog by remember { mutableStateOf(false) }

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
                Text("Loading dashboard...", modifier = Modifier.padding(20.dp), color = TextLo)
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
                // 1. Overview stats
                SectionTitle("At a glance")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatCard(
                        value = "${photos.size}",
                        label = "In live gallery",
                        accent = LiveGreen,
                        modifier = Modifier.weight(1f)
                    )
                    StatCard(
                        value = "${members.size}",
                        label = "Members",
                        accent = Teal,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatCard(
                        value = "${jobs.size}",
                        label = if (attentionCount > 0) "Pending uploads - $attentionCount stuck" else "Pending uploads",
                        accent = if (attentionCount > 0) Danger else Amber,
                        modifier = Modifier.weight(1f)
                    )
                    StatCard(
                        value = "${moderated.size}",
                        label = "Hidden / removed",
                        accent = Danger,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "Cloud gallery: ${formatBytes(photos.sumOf { it.bytes })} across ${photos.size} confirmed shot${if (photos.size == 1) "" else "s"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextLo
                )

                approvals(ev)

                // 2. Event policy
                SectionTitle("Event policy")
                GatherLensCard {
                    Text(
                        "Retention, guest downloads and AI grouping. Changes are saved to the cloud event and written to the audit log.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextLo
                    )
                    Spacer(Modifier.height(14.dp))
                    Text("RETENTION", style = MaterialTheme.typography.labelSmall, color = TextLo)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(30 to "30 days", 90 to "90 days", 365 to "1 year").forEach { (days, label) ->
                            ChoiceChip(text = label, selected = policyRetention == days, onClick = { policyRetention = days })
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Text("GUEST DOWNLOADS", style = MaterialTheme.typography.labelSmall, color = TextLo)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("originals" to "Originals", "thumbnails" to "Thumbnails", "none" to "Off").forEach { (value, label) ->
                            ChoiceChip(text = label, selected = policyDownload == value, onClick = { policyDownload = value })
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Opt-in AI grouping", style = MaterialTheme.typography.titleSmall, color = TextHi)
                            Text(
                                "Shows metadata groups by day and moment when on.",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextLo
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Switch(checked = policyAi, onCheckedChange = { policyAi = it })
                    }
                    Spacer(Modifier.height(12.dp))
                    SecondaryButton(
                        text = if (vm.working == "policy") "Saving..." else "Apply policy",
                        onClick = { vm.updatePolicy(policyRetention, policyDownload, policyAi) },
                        enabled = vm.working == null
                    )
                }

                // 3. Pending uploads queued on this phone
                if (jobs.isNotEmpty()) {
                    SectionTitle("Pending uploads on this phone")
                    GatherLensCard {
                        if (attentionCount > 0) {
                            Text(
                                "$attentionCount shot${if (attentionCount == 1) "" else "s"} need attention. Retry once your connection and backend settings are fixed - the original stays in the encrypted local vault until confirmed.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Danger
                            )
                            Spacer(Modifier.height(8.dp))
                        }
                        jobs.take(5).forEach { job ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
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

                // 4. Duplicate review
                SectionTitle("Duplicate review")
                if (clusters.isEmpty()) {
                    InfoNote(
                        "No near-duplicates detected. GatherLens compares each confirmed photo's SHA-256 (exact copy) and a 64-bit " +
                            "perceptual hash (visually similar, Hamming distance <= 8) and always leaves keep / hide / remove to a human."
                    )
                } else {
                    clusters.forEachIndexed { index, cluster ->
                        GatherLensCard(modifier = Modifier.padding(bottom = 10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "Cluster ${index + 1} - ${cluster.size} similar shots",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f)
                                )
                                Pill(text = "Human review", color = Amber)
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Same or near-identical hashes. Nothing is auto-deleted - pick which copies stay.",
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
                                    Column(Modifier.width(168.dp)) {
                                        Box(
                                            Modifier.fillMaxWidth().aspectRatio(1f)
                                                .clip(RoundedCornerShape(12.dp)).background(Surface3)
                                        ) {
                                            AsyncImage(
                                                model = vm.thumbs.model(photo.id) ?: photo.localThumbPath,
                                                contentDescription = "Similar photo by ${photo.contributorName}",
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                            if (photo.id == bestId) {
                                                Box(Modifier.align(Alignment.TopStart).padding(6.dp)) {
                                                    Pill(text = "Largest", color = LiveGreen)
                                                }
                                            }
                                        }
                                        Spacer(Modifier.height(6.dp))
                                        Text(
                                            photo.contributorName,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = TextHi,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            "${formatRelative(photo.capturedAt)} - ${formatBytes(photo.bytes)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = TextLo,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Spacer(Modifier.height(6.dp))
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
                        "\"Keep\" confirms the shot stays in the gallery. Hide takes it out of the live gallery but keeps it recoverable below; Remove marks it removed.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextLo
                    )
                }

                // 5. Members
                SectionTitle("Members")
                GatherLensCard {
                    if (members.isEmpty()) {
                        Text("No members synced yet.", style = MaterialTheme.typography.bodySmall, color = TextLo)
                    } else {
                        members.forEachIndexed { index, member ->
                            if (index > 0) Spacer(Modifier.height(12.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                InitialsAvatar(name = member.displayName)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        member.displayName,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = TextHi,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        "${roleLabel(member.role)} - joined ${formatRelative(member.joinedAt)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextLo,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                if (member.status == "pending") {
                                    Pill(text = "Waiting for approval", color = Amber)
                                } else if (member.status == "removed") {
                                    Pill(text = "Removed", color = Danger)
                                } else if (member.pendingCount > 0) {
                                    Pill(text = "${member.pendingCount} pending", color = Amber)
                                } else {
                                    Pill(text = "Caught up", color = LiveGreen)
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "Pending counts are reported by each guest's device as shots wait in its encrypted local queue.",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextLo
                        )
                    }
                }

                // 6. Device copy management
                SectionTitle("Event management")
                GatherLensCard {
                    Text("On this phone", style = MaterialTheme.typography.titleSmall, color = TextHi)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "${ev.name} - hosted by ${ev.hostName ?: "Host"} - you are ${roleLabel(ev.myRole)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextLo
                    )
                    Spacer(Modifier.height(14.dp))
                    SecondaryButton(
                        text = if (vm.working == "delete-event") "Removing..." else "Remove event from this device",
                        onClick = { showDeleteDialog = true },
                        enabled = vm.working == null,
                        icon = Icons.Outlined.Delete,
                        contentColor = Danger,
                        iconTint = Danger
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Removes this event's local copy, cached photo records and pending upload jobs from this phone. Other devices and the cloud event are not changed.",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextLo
                    )
                }

                // 7. Opt-in AI grouping
                SectionTitle("AI grouping (opt-in)")
                GatherLensCard {
                    if (!ev.aiOptIn) {
                        Text("AI grouping is off for this event.", style = MaterialTheme.typography.titleSmall, color = TextHi)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Turn it on in Event policy above to see photos grouped by capture day and chosen moment. Grouping uses metadata only - no face or outfit recognition.",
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
                            if (noMoment.isNotEmpty() && moments.isNotEmpty()) add("Other moments" to noMoment)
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
                                Text("Planned - not implemented", style = MaterialTheme.typography.labelMedium, color = Amber, modifier = Modifier.weight(1f))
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

                // 8. Hidden / removed photos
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
                                Column(Modifier.width(156.dp)) {
                                    Box(
                                        Modifier.fillMaxWidth().aspectRatio(1f)
                                            .clip(RoundedCornerShape(12.dp)).background(Surface3)
                                    ) {
                                        AsyncImage(
                                            model = vm.thumbs.model(photo.id) ?: photo.localThumbPath,
                                            contentDescription = "Moderated photo by ${photo.contributorName}",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                        Box(Modifier.align(Alignment.TopStart).padding(6.dp)) {
                                            StatusBadge(photo.status)
                                        }
                                    }
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        photo.contributorName,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = TextHi,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        MiniAction("Restore", LiveGreen, vm.working == null) { vm.moderate(photo, "restore") }
                                        MiniAction("Remove", Danger, vm.working == null) { vm.moderate(photo, "remove") }
                                    }
                                }
                            }
                        }
                    }
                }

                // 9. Audit log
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
                            if (index > 0) Spacer(Modifier.height(10.dp))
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
                                            if (!entry.targetId.isNullOrBlank()) append(" - target ${entry.targetId.take(8)}...")
                                            if (time.isNotBlank()) append(" - $time")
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
                    "Retention periods are stored settings; automatic purge is not built yet."
                )
                Spacer(Modifier.height(28.dp))
            }
        }
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            containerColor = Surface1,
            titleContentColor = TextHi,
            textContentColor = TextLo,
            title = { Text("Remove event from this device?") },
            text = {
                Text(
                    "This deletes the local copy of \"${event?.name ?: "this event"}\" and any uploads still queued on this phone. It does not delete the cloud event or other guests' photos.",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteDialog = false
                        vm.deleteLocalEvent(onDeleted = onBack)
                    }
                ) {
                    Text("Remove", color = Danger, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text("Cancel", color = TextLo)
                }
            }
        )
    }
}

@Composable
private fun StatCard(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
    accent: Color = Amber
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        color = Surface2,
        contentColor = TextHi,
        border = BorderStroke(1.dp, Color(0x99D6BC9F))
    ) {
        Column(Modifier.padding(16.dp)) {
            Box(
                Modifier.size(width = 26.dp, height = 4.dp)
                    .clip(RoundedCornerShape(50))
                    .background(accent)
            )
            Spacer(Modifier.height(12.dp))
            Text(
                value,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = TextHi,
                maxLines = 1
            )
            Spacer(Modifier.height(2.dp))
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = TextLo,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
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
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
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
    "approve_photo" -> "Upload approved"
    "reject_photo" -> "Upload rejected"
    "approve_member" -> "Guest approved"
    "reject_member" -> "Guest declined"
    "remove_member" -> "Guest removed"
    "set_approval_rules" -> "Approval rules updated"
    "update_event_policy" -> "Event policy updated"
    "sync_pending" -> "Pending count updated"
    else -> action.replace('_', ' ').replaceFirstChar { it.uppercase() }
}
