package com.gatherlens.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.gatherlens.app.AppContainer
import com.gatherlens.app.data.remote.CloudflareBackend
import com.gatherlens.app.data.remote.EventDto
import com.gatherlens.app.data.remote.MemberDto
import com.gatherlens.app.data.remote.PhotoDto
import com.gatherlens.app.ui.components.*
import com.gatherlens.app.ui.theme.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

/**
 * Live host/co-host approval queue backed by Cloudflare Worker RPCs:
 *  - members join as `pending` and appear here by display name until approved
 *  - guest uploads stay `pending` and are hidden from the gallery until approved
 *  - the event creator can permanently delete the cloud event (cascade delete)
 */
@Composable
fun ApprovalsSection(
    container: AppContainer,
    eventId: String,
    canDeleteCloud: Boolean,
    onDeleted: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var event by remember { mutableStateOf<EventDto?>(null) }
    var members by remember { mutableStateOf<List<MemberDto>>(emptyList()) }
    var photos by remember { mutableStateOf<List<PhotoDto>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    suspend fun load(preserveError: String? = null) {
        val backend = container.backend() ?: return
        runCatching {
            event = backend.fetchEvent(eventId)
            members = backend.fetchMembers(eventId)
            photos = backend.fetchPhotos(eventId).filter { it.status == "pending" }
        }.onSuccess { error = preserveError }
            .onFailure { error = it.message ?: preserveError }
    }

    fun act(key: String, block: suspend (CloudflareBackend) -> Unit) = scope.launch {
        if (working != null || deleting) return@launch
        working = key
        error = null
        val backend = container.backend()
        if (backend == null) {
            error = "Sign in to review approvals."
            working = null
            return@launch
        }
        var actionError: String? = null
        runCatching { block(backend) }.onFailure {
            actionError = it.message ?: "Action failed"
            error = actionError
        }
        working = null
        // Reload the queue but keep an action failure visible to the host.
        load(actionError)
    }

    LaunchedEffect(eventId) {
        while (true) {
            load()
            delay(5_000)
        }
    }

    val pendingMembers = members.filter { it.status == "pending" }
    val removedMembers = members.filter { it.status == "removed" && it.role !in listOf("host", "co-host") }
    val disabled = working != null || deleting

    SectionTitle("Approvals")
    ErrorBanner(error)

    GatherLensCard {
        val ev = event
        if (ev == null) {
            Text("Loading approval rules...", style = MaterialTheme.typography.bodySmall, color = TextLo)
        } else {
            ToggleRow(
                label = "Approve guests before they join",
                checked = ev.requireMemberApproval,
                enabled = !disabled
            ) { on ->
                act("rules:members") { it.setApprovalRules(eventId, on, ev.requireUploadApproval) }
            }
            Spacer(Modifier.height(4.dp))
            ToggleRow(
                label = "Approve uploads before the gallery",
                checked = ev.requireUploadApproval,
                enabled = !disabled
            ) { on ->
                act("rules:uploads") { it.setApprovalRules(eventId, ev.requireMemberApproval, on) }
            }
            if (!ev.requireMemberApproval) {
                Text(
                    "Approval is off: new guests become active immediately.",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextLo
                )
            }
            if (!ev.requireUploadApproval) {
                Text(
                    "Approval is off: guest uploads publish straight to the live gallery.",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextLo
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill(text = "${pendingMembers.size} member${if (pendingMembers.size == 1) "" else "s"} waiting", color = Amber)
            Pill(text = "${photos.size} upload${if (photos.size == 1) "" else "s"} waiting", color = Amber)
            if (working != null) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = Amber)
            }
        }

        if (pendingMembers.isEmpty() && photos.isEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text(
                "Nothing is waiting for approval right now. New pending guests and guest uploads show up here automatically.",
                style = MaterialTheme.typography.bodySmall,
                color = TextLo
            )
        }

        if (pendingMembers.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            Text("Guests waiting to join", style = MaterialTheme.typography.titleSmall, color = TextHi, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            pendingMembers.forEach { member ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    InitialsAvatar(name = member.displayName, size = 34.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            member.displayName,
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextHi,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text("Wants to join as ${roleLabel(member.role)}", style = MaterialTheme.typography.labelSmall, color = TextLo)
                    }
                    TextButton(
                        enabled = !disabled,
                        onClick = { act("member:${member.id}:approve") { it.setMemberStatus(member.id, "approve") } }
                    ) { Text("Approve", color = LiveGreen, fontWeight = FontWeight.SemiBold) }
                    TextButton(
                        enabled = !disabled,
                        onClick = { act("member:${member.id}:reject") { it.setMemberStatus(member.id, "reject") } }
                    ) { Text("Decline", color = Danger, fontWeight = FontWeight.SemiBold) }
                }
            }
        }

        if (removedMembers.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            Text("Removed or declined guests", style = MaterialTheme.typography.titleSmall, color = TextHi, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            Text(
                "They cannot rejoin on their own. Re-approve only if you want to let them in again.",
                style = MaterialTheme.typography.labelSmall,
                color = TextLo
            )
            Spacer(Modifier.height(4.dp))
            removedMembers.forEach { member ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    InitialsAvatar(name = member.displayName, size = 30.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        member.displayName,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextHi,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    TextButton(
                        enabled = !disabled,
                        onClick = { act("member:${member.id}:reapprove") { it.setMemberStatus(member.id, "approve") } }
                    ) { Text("Re-approve", color = LiveGreen, fontWeight = FontWeight.SemiBold) }
                }
            }
        }

        if (photos.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            Text("Guest uploads waiting for approval", style = MaterialTheme.typography.titleSmall, color = TextHi, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            photos.forEach { photo ->
                val thumb by produceState<File?>(null, photo.id) {
                    value = container.photos.cloudFile(photo.thumbPath)
                }
                val contributor = members.firstOrNull { it.id == photo.memberId }?.displayName ?: "Guest"
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val thumbModifier = Modifier.size(64.dp).clip(RoundedCornerShape(10.dp)).background(Surface3)
                    if (thumb != null) {
                        AsyncImage(
                            model = thumb,
                            contentDescription = "Photo by $contributor waiting for approval",
                            contentScale = ContentScale.Crop,
                            modifier = thumbModifier
                        )
                    } else {
                        Box(thumbModifier, contentAlignment = Alignment.Center) {
                            Icon(Icons.Outlined.PhotoLibrary, contentDescription = null, tint = TextLo, modifier = Modifier.size(24.dp))
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            contributor,
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextHi,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text("Not visible in the gallery yet", style = MaterialTheme.typography.labelSmall, color = TextLo)
                    }
                    TextButton(
                        enabled = !disabled,
                        onClick = { act("photo:${photo.id}:approve") { it.moderatePhoto(photo.id, "confirm") } }
                    ) { Text("Approve", color = LiveGreen, fontWeight = FontWeight.SemiBold) }
                    TextButton(
                        enabled = !disabled,
                        onClick = { act("photo:${photo.id}:reject") { it.moderatePhoto(photo.id, "remove") } }
                    ) { Text("Reject", color = Danger, fontWeight = FontWeight.SemiBold) }
                }
            }
        }
    }

    Spacer(Modifier.height(8.dp))
    if (canDeleteCloud) {
        TextButton(
            enabled = !disabled,
            onClick = { confirmDelete = true }
        ) {
            Icon(Icons.Outlined.Delete, contentDescription = null, tint = Danger, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(if (deleting) "Deleting from cloud..." else "Delete cloud event for everyone", color = Danger)
        }
        Text(
            "Permanently removes this event, its members, every photo record and every stored photo file from cloud storage.",
            style = MaterialTheme.typography.labelSmall,
            color = TextLo
        )
    } else {
        Text(
            "Only the event creator can permanently delete this event from the cloud.",
            style = MaterialTheme.typography.labelSmall,
            color = TextLo
        )
    }

    if (confirmDelete) AlertDialog(
        onDismissRequest = { if (!deleting) confirmDelete = false },
        containerColor = Surface1,
        titleContentColor = TextHi,
        textContentColor = TextLo,
        title = { Text("Delete event for everyone?") },
        text = {
            Text(
                "The event, guest list, every photo record and every stored photo file are permanently deleted from the cloud for all members. This cannot be undone."
            )
        },
        confirmButton = {
            TextButton(
                enabled = !deleting,
                onClick = {
                    deleting = true
                    error = null
                    scope.launch {
                        val backend = container.backend()
                        if (backend == null) {
                            error = "Sign in to delete this event."
                            deleting = false
                            return@launch
                        }
                        runCatching { backend.deleteEvent(eventId) }
                            .onSuccess {
                                runCatching { container.events.deleteLocalEvent(eventId) }
                                deleting = false
                                confirmDelete = false
                                onDeleted()
                            }
                            .onFailure {
                                error = it.message ?: "Cloud delete failed"
                                deleting = false
                                confirmDelete = false
                            }
                    }
                }
            ) { Text(if (deleting) "Deleting..." else "Delete permanently", color = Danger, fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = {
            TextButton(enabled = !deleting, onClick = { confirmDelete = false }) { Text("Cancel", color = TextHi) }
        }
    )
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = TextHi)
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}
