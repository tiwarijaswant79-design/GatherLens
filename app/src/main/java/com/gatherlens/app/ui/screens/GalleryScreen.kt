package com.gatherlens.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Refresh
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil.compose.AsyncImage
import com.gatherlens.app.AppContainer
import com.gatherlens.app.data.decodeMoments
import com.gatherlens.app.data.local.EventEntity
import com.gatherlens.app.data.local.PhotoEntity
import com.gatherlens.app.data.local.PhotoStatus
import com.gatherlens.app.data.remote.MomentDto
import com.gatherlens.app.data.remote.RealtimeSession
import com.gatherlens.app.data.remote.RealtimeState
import com.gatherlens.app.ui.ThumbModelCache
import com.gatherlens.app.ui.components.GatherLensTopBar
import com.gatherlens.app.ui.components.ChoiceChip
import com.gatherlens.app.ui.components.EmptyState
import com.gatherlens.app.ui.components.InitialsAvatar
import com.gatherlens.app.ui.components.Pill
import com.gatherlens.app.ui.components.SecondaryButton
import com.gatherlens.app.ui.components.StatusBadge
import com.gatherlens.app.ui.components.statusColor
import com.gatherlens.app.ui.components.statusLabel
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
import com.gatherlens.app.util.formatRelative
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class GalleryViewModel(private val container: AppContainer, private val eventId: String) : ViewModel() {
    val event: StateFlow<EventEntity?> =
        container.events.observeEvent(eventId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val gallery: StateFlow<List<PhotoEntity>> =
        container.photos.observeGallery(eventId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val moments: StateFlow<List<MomentDto>> = event
        .map { ev -> ev?.let { decodeMoments(container.json, it.momentsJson) } ?: emptyList() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val realtime = MutableStateFlow(RealtimeState.DISCONNECTED)
    val liveState: StateFlow<RealtimeState> = realtime.asStateFlow()

    private val _selectedContributor = MutableStateFlow<String?>(null)
    val selectedContributor: StateFlow<String?> = _selectedContributor.asStateFlow()
    private val _selectedMoment = MutableStateFlow<String?>(null)
    val selectedMoment: StateFlow<String?> = _selectedMoment.asStateFlow()

    // Sorting option: latest, oldest or by-member
    private val _sortOption = MutableStateFlow(SORT_LATEST)
    val sortOption: StateFlow<String> = _sortOption.asStateFlow()

    val contributors: StateFlow<List<String>> = gallery
        .map { list -> list.map { it.contributorName }.distinct().sorted() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val filtered: StateFlow<List<PhotoEntity>> =
        combine(gallery, _selectedContributor, _selectedMoment, _sortOption) { list, contributor, moment, sort ->
            val result = list.filter { photo ->
                (contributor == null || photo.contributorName == contributor) &&
                    (moment == null || (photo.momentId ?: NO_MOMENT) == moment)
            }
            when (sort) {
                SORT_OLDEST -> result.sortedBy { it.capturedAt }
                SORT_BY_MEMBER -> result.sortedWith(
                    compareBy<PhotoEntity> { it.contributorName.lowercase() }
                        .thenByDescending { it.capturedAt }
                )
                else -> result.sortedByDescending { it.capturedAt }
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val thumbs = ThumbModelCache(container.photos)

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages = _messages.asSharedFlow()

    private var session: RealtimeSession? = null

    init {
        viewModelScope.launch {
            gallery.collect { thumbs.sync(it) }
        }
        viewModelScope.launch {
            container.events.syncEvent(eventId)
            container.photos.refresh(eventId)
            val backend = container.backend()
            if (backend != null) {
                val s = container.realtime.open(backend, eventId)
                session = s
                launch { s.status.collect { realtime.value = it } }
                launch {
                    s.photos.collect {
                        container.photos.refresh(eventId)
                    }
                }
            }
        }
        viewModelScope.launch {
            var tick = 0
            while (isActive) {
                delay(4_000)
                tick += 1
                container.photos.refresh(eventId)
                if (tick % 4 == 0) container.events.syncEvent(eventId)
            }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            val failure = container.photos.refresh(eventId).exceptionOrNull()
                ?: container.events.syncEvent(eventId).exceptionOrNull()
            _messages.tryEmit(
                if (failure == null) "Gallery refreshed" else "Refresh failed: ${failure.message ?: "network error"}"
            )
        }
    }

    fun toggleContributor(name: String?) {
        _selectedContributor.value = if (_selectedContributor.value == name) null else name
    }

    fun toggleMoment(id: String?) {
        _selectedMoment.value = if (_selectedMoment.value == id) null else id
    }

    fun setSort(option: String) {
        if (option == SORT_LATEST || option == SORT_OLDEST || option == SORT_BY_MEMBER) {
            _sortOption.value = option
        }
    }

    suspend fun resolveFull(photo: PhotoEntity): Any? = container.photos.resolveDisplayModel(photo)

    fun download(photo: PhotoEntity) {
        viewModelScope.launch {
            val ev = event.value ?: return@launch
            container.photos.downloadToGallery(photo, ev.myRole, ev.downloadPolicy)
                .onSuccess { _messages.tryEmit("Saved to Pictures/GatherLens: $it") }
                .onFailure { _messages.tryEmit(it.message ?: "Download failed") }
        }
    }

    fun removeOwn(photo: PhotoEntity) {
        viewModelScope.launch {
            val ev = event.value ?: return@launch
            container.photos.moderate(ev.myMemberId, photo.id, "remove")
                .onSuccess { _messages.tryEmit("Photo removed from the gallery") }
                .onFailure { _messages.tryEmit(it.message ?: "Could not remove the photo") }
        }
    }

    override fun onCleared() {
        session?.close()
        super.onCleared()
    }

    companion object {
        const val NO_MOMENT = "__none"
        const val SORT_LATEST = "latest"
        const val SORT_OLDEST = "oldest"
        const val SORT_BY_MEMBER = "by-member"
    }
}

@Composable
fun GalleryScreen(vm: GalleryViewModel, onBack: () -> Unit) {
    val event by vm.event.collectAsStateWithLifecycle()
    val gallery by vm.gallery.collectAsStateWithLifecycle()
    val filtered by vm.filtered.collectAsStateWithLifecycle()
    val contributors by vm.contributors.collectAsStateWithLifecycle()
    val moments by vm.moments.collectAsStateWithLifecycle()
    val selectedContributor by vm.selectedContributor.collectAsStateWithLifecycle()
    val selectedMoment by vm.selectedMoment.collectAsStateWithLifecycle()
    val sortOption by vm.sortOption.collectAsStateWithLifecycle()
    val liveState by vm.liveState.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    var selectedPhoto by remember { mutableStateOf<PhotoEntity?>(null) }

    LaunchedEffect(Unit) {
        vm.messages.collect { snackbarHostState.showSnackbar(it) }
    }

    Scaffold(
        containerColor = Ink,
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            GatherLensTopBar(
                title = event?.name ?: "Live gallery",
                subtitle = "Live gallery - ${gallery.size} photo${if (gallery.size == 1) "" else "s"}",
                onBack = onBack,
                actions = {
                    IconButton(onClick = { vm.refresh() }) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Refresh", tint = TextHi)
                    }
                }
            )
            val (liveLabel, liveColor) = when (liveState) {
                RealtimeState.CONNECTED -> "Live - Realtime" to LiveGreen
                RealtimeState.CONNECTING -> "Connecting - polling 4s" to Teal
                RealtimeState.DISCONNECTED -> "Offline - polling 4s" to TextLo
            }
            LazyRow(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                contentPadding = PaddingValues(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                item(key = "live-state") {
                    Pill(text = liveLabel, color = liveColor)
                }
                item(key = "sort-latest") {
                    ChoiceChip(
                        text = "Latest",
                        selected = sortOption == GalleryViewModel.SORT_LATEST,
                        onClick = { vm.setSort(GalleryViewModel.SORT_LATEST) }
                    )
                }
                item(key = "sort-oldest") {
                    ChoiceChip(
                        text = "Oldest",
                        selected = sortOption == GalleryViewModel.SORT_OLDEST,
                        onClick = { vm.setSort(GalleryViewModel.SORT_OLDEST) }
                    )
                }
                item(key = "sort-member") {
                    ChoiceChip(
                        text = "By member",
                        selected = sortOption == GalleryViewModel.SORT_BY_MEMBER,
                        onClick = { vm.setSort(GalleryViewModel.SORT_BY_MEMBER) }
                    )
                }
                if (selectedContributor != null || selectedMoment != null) {
                    item(key = "filtered") {
                        Pill(text = "Filtered", color = Amber)
                    }
                }
            }

            if (contributors.isNotEmpty()) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    item(key = "all-contributors") {
                        ChoiceChip(text = "Everyone", selected = selectedContributor == null, onClick = { vm.toggleContributor(null) })
                    }
                    items(contributors, key = { "c-$it" }) { name ->
                        ChoiceChip(text = name, selected = selectedContributor == name, onClick = { vm.toggleContributor(name) })
                    }
                }
            }
            val hasNoMoment = gallery.any { it.momentId == null }
            if (moments.isNotEmpty() || hasNoMoment) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    item(key = "all-moments") {
                        ChoiceChip(text = "All moments", selected = selectedMoment == null, onClick = { vm.toggleMoment(null) })
                    }
                    items(moments, key = { "m-${it.id}" }) { moment ->
                        ChoiceChip(
                            text = moment.name,
                            selected = selectedMoment == moment.id,
                            onClick = { vm.toggleMoment(moment.id) }
                        )
                    }
                    if (hasNoMoment) {
                        item(key = "no-moment") {
                            ChoiceChip(
                                text = "No moment",
                                selected = selectedMoment == GalleryViewModel.NO_MOMENT,
                                onClick = { vm.toggleMoment(GalleryViewModel.NO_MOMENT) }
                            )
                        }
                    }
                }
            }

            if (filtered.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    if (gallery.isEmpty()) {
                        EmptyState(
                            icon = Icons.Outlined.PhotoLibrary,
                            title = "No photos in the gallery yet",
                            body = "Open the camera and take the first shot. Confirmed uploads appear here within seconds; pending shots only exist on the device that took them."
                        )
                    } else {
                        EmptyState(
                            icon = Icons.Outlined.PhotoLibrary,
                            title = "No photos match these filters",
                            body = "Clear a contributor or moment filter to see the rest of the event."
                        )
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(filtered, key = { it.id }) { photo ->
                        GalleryTile(photo = photo, thumb = vm.thumbs.model(photo.id) ?: photo.localThumbPath) {
                            selectedPhoto = photo
                        }
                    }
                }
            }
        }
    }

    selectedPhoto?.let { photo ->
        PhotoViewer(
            photo = photo,
            event = event,
            moments = moments,
            loadModel = { vm.resolveFull(photo) },
            onDismiss = { selectedPhoto = null },
            onDownload = { vm.download(photo) },
            onRemoveOwn = {
                vm.removeOwn(photo)
                selectedPhoto = null
            }
        )
    }
}

@Composable
private fun GalleryTile(photo: PhotoEntity, thumb: Any?, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = Surface2,
        contentColor = TextHi
    ) {
        Column {
            Box(
                modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)).background(Surface3)
            ) {
                if (thumb != null) {
                    AsyncImage(
                        model = thumb,
                        contentDescription = "Photo by ${photo.contributorName}",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        Icons.Outlined.PhotoLibrary,
                        contentDescription = null,
                        tint = TextLo,
                        modifier = Modifier.align(Alignment.Center).size(36.dp)
                    )
                }
                if (photo.status != PhotoStatus.CONFIRMED) {
                    Box(Modifier.align(Alignment.TopStart).padding(6.dp)) {
                        StatusBadge(photo.status)
                    }
                }
                if (photo.isMine) {
                    Box(Modifier.align(Alignment.TopEnd).padding(6.dp)) {
                        Pill(text = "You", color = Amber)
                    }
                }
            }
            Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                Text(
                    photo.contributorName,
                    style = MaterialTheme.typography.labelLarge,
                    color = TextHi,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    formatRelative(photo.capturedAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = TextLo,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun PhotoViewer(
    photo: PhotoEntity,
    event: EventEntity?,
    moments: List<MomentDto>,
    loadModel: suspend () -> Any?,
    onDismiss: () -> Unit,
    onDownload: () -> Unit,
    onRemoveOwn: () -> Unit
) {
    var model by remember(photo.id) { mutableStateOf<Any?>(null) }
    var loaded by remember(photo.id) { mutableStateOf(false) }

    LaunchedEffect(photo.id) {
        loaded = false
        model = loadModel()
        loaded = true
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = Surface2,
            contentColor = TextHi,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.heightIn(max = 680.dp).verticalScroll(rememberScrollState())) {
                Box(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 220.dp, max = 400.dp).background(Ink),
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        model != null -> AsyncImage(
                            model = model,
                            contentDescription = "Full photo by ${photo.contributorName}",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxWidth().heightIn(max = 400.dp)
                        )
                        loaded -> Text(
                            "Could not load the full photo. Check your connection or wait for the pending upload to finish.",
                            color = TextLo,
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(24.dp)
                        )
                        else -> CircularProgressIndicator(color = Amber)
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)
                    ) {
                        Icon(Icons.Outlined.Close, contentDescription = "Close", tint = TextHi)
                    }
                }
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        InitialsAvatar(name = photo.contributorName)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(photo.contributorName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(
                                "${formatRelative(photo.capturedAt)} - ${formatBytes(photo.bytes)} - ${photo.width}x${photo.height}",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextLo
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StatusBadge(photo.status)
                        val momentName = moments.firstOrNull { it.id == photo.momentId }?.name
                        if (momentName != null) Pill(text = momentName, color = Teal)
                    }
                    if (photo.status == PhotoStatus.NEEDS_ATTENTION && !photo.lastError.isNullOrBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(photo.lastError, style = MaterialTheme.typography.bodySmall, color = Danger)
                    }
                    Spacer(Modifier.height(14.dp))
                    val ev = event
                    val canDownload = ev != null && (
                        ev.downloadPolicy != "none" || ev.myRole == "host" || ev.myRole == "co-host"
                        )
                    if (canDownload) {
                        SecondaryButton(
                            text = when {
                                ev?.myRole == "host" || ev?.myRole == "co-host" -> "Save original"
                                ev?.downloadPolicy == "thumbnails" -> "Save thumbnail"
                                else -> "Save original"
                            },
                            onClick = onDownload,
                            icon = Icons.Outlined.Download
                        )
                    } else {
                        Text(
                            "Downloads are turned off by the host for guests.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextLo
                        )
                    }
                    if (photo.isMine && photo.status != PhotoStatus.REMOVED) {
                        Spacer(Modifier.height(8.dp))
                        SecondaryButton(
                            text = "Remove my photo",
                            onClick = onRemoveOwn,
                            icon = Icons.Outlined.Delete
                        )
                    }
                }
            }
        }
    }
}
