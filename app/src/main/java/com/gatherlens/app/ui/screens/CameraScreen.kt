package com.gatherlens.app.ui.screens

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cameraswitch
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FlashOff
import androidx.compose.material.icons.outlined.FlashOn
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.gatherlens.app.AppContainer
import com.gatherlens.app.data.decodeMoments
import com.gatherlens.app.data.local.EventEntity
import com.gatherlens.app.data.local.MemberEntity
import com.gatherlens.app.data.local.PhotoStatus
import com.gatherlens.app.data.local.UploadJobEntity
import com.gatherlens.app.data.remote.MomentDto
import com.gatherlens.app.ui.components.ChoiceChip
import com.gatherlens.app.ui.components.Pill
import com.gatherlens.app.ui.theme.Amber
import com.gatherlens.app.ui.theme.Danger
import com.gatherlens.app.ui.theme.Ink
import com.gatherlens.app.ui.theme.Surface2
import com.gatherlens.app.ui.theme.TextHi
import com.gatherlens.app.ui.theme.TextLo
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

class CameraViewModel(private val container: AppContainer, private val eventId: String) : ViewModel() {
    val event: StateFlow<EventEntity?> =
        container.events.observeEvent(eventId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val jobs: StateFlow<List<UploadJobEntity>> =
        container.jobDao.observeByEvent(eventId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val members: StateFlow<List<MemberEntity>> =
        container.events.observeMembers(eventId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val moments: StateFlow<List<MomentDto>> = event
        .map { ev -> ev?.let { decodeMoments(container.json, it.momentsJson) } ?: emptyList() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val connectivity =
        container.appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val _isOnline = MutableStateFlow(currentlyOnline())
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            _isOnline.value = true
        }

        override fun onLost(network: Network) {
            _isOnline.value = currentlyOnline()
        }

        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            _isOnline.value = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }
    }

    var selectedMomentId by mutableStateOf<String?>(null)
    var capturing by mutableStateOf(false)

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages = _messages.asSharedFlow()

    init {
        runCatching {
            connectivity.registerNetworkCallback(
                NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(),
                networkCallback
            )
        }
        viewModelScope.launch { container.events.syncEvent(eventId) }
    }

    private fun currentlyOnline(): Boolean {
        val network = connectivity.activeNetwork ?: return false
        val caps = connectivity.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun selectMoment(id: String?) {
        selectedMomentId = id
    }

    fun beginCapture(): Boolean {
        if (capturing) return false
        capturing = true
        return true
    }

    fun onCaptured(file: File) {
        val ev = event.value
        if (ev == null) {
            runCatching { file.delete() }
            capturing = false
            _messages.tryEmit("Event is still loading. Try again.")
            return
        }
        viewModelScope.launch {
            val member = container.memberDao.getById(ev.myMemberId)
            if (member?.status != "active") {
                runCatching { file.delete() }
                capturing = false
                _messages.tryEmit(
                    if (member?.status == "pending") "Waiting for the host to approve you before you can upload."
                    else "You are not an active member of this event."
                )
                return@launch
            }
            val offline = !_isOnline.value
            container.uploads.enqueueCaptured(eventId, ev.myMemberId, file, selectedMomentId)
                .onSuccess {
                    _messages.tryEmit(
                        if (offline) "Offline - queued in your encrypted local vault"
                        else "Saved - uploading to the live gallery"
                    )
                }
                .onFailure { _messages.tryEmit(it.message ?: "Could not queue this shot") }
            capturing = false
        }
    }

    fun onCaptureFailed(message: String) {
        capturing = false
        _messages.tryEmit(message)
    }

    override fun onCleared() {
        runCatching { connectivity.unregisterNetworkCallback(networkCallback) }
        super.onCleared()
    }
}

@Composable
fun CameraScreen(vm: CameraViewModel, eventId: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val event by vm.event.collectAsStateWithLifecycle()
    val jobs by vm.jobs.collectAsStateWithLifecycle()
    val members by vm.members.collectAsStateWithLifecycle()
    val moments by vm.moments.collectAsStateWithLifecycle()
    val isOnline by vm.isOnline.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    var denied by remember { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        denied = !ok
    }
    LaunchedEffect(Unit) {
        if (!granted) permissionLauncher.launch(Manifest.permission.CAMERA)
    }
    LaunchedEffect(Unit) {
        vm.messages.collect { snackbarHostState.showSnackbar(it) }
    }

    var lensFacing by remember { mutableStateOf(CameraSelector.LENS_FACING_BACK) }
    var flashOn by remember { mutableStateOf(false) }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    val captureDir = remember { File(context.cacheDir, "captures").apply { mkdirs() } }

    LaunchedEffect(flashOn, imageCapture, camera) {
        val cap = imageCapture ?: return@LaunchedEffect
        val cam = camera ?: return@LaunchedEffect
        runCatching {
            cap.setFlashMode(if (flashOn) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF)
            cam.cameraControl.enableTorch(flashOn)
        }
    }

    val ev = event
    val eventActive = ev?.status == "active"
    val myMembership = ev?.let { e -> members.firstOrNull { it.id == e.myMemberId } }
    val memberStatus = myMembership?.status
    val memberActive = memberStatus == "active"

    Scaffold(
        containerColor = Ink,
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            if (granted) {
                CameraPreview(
                    modifier = Modifier.fillMaxSize(),
                    lensFacing = lensFacing,
                    onReady = { cap, cam ->
                        imageCapture = cap
                        camera = cam
                        cameraError = null
                    },
                    onError = { cameraError = it }
                )
            } else {
                Column(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        if (denied) "Camera permission is required to take event photos." else "Requesting camera permission...",
                        color = TextHi,
                        textAlign = TextAlign.Center
                    )
                    if (denied) {
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) {
                            Text("Allow camera")
                        }
                    }
                }
            }

            Column(Modifier.fillMaxSize().statusBarsPadding()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Ink.copy(alpha = 0.72f))
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Outlined.Close, contentDescription = "Close camera", tint = TextHi)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            ev?.name ?: "Camera",
                            style = MaterialTheme.typography.titleMedium,
                            color = TextHi,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                        Text(
                            when {
                                ev != null && memberStatus == "pending" -> "Waiting for host approval"
                                ev != null && !memberActive -> "Not an active member"
                                !isOnline -> "Offline queue"
                                else -> "Tap the shutter to shoot"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (ev != null && !memberActive) Amber else TextLo,
                            maxLines = 1
                        )
                    }
                    IconButton(onClick = { flashOn = !flashOn }) {
                        Icon(
                            if (flashOn) Icons.Outlined.FlashOn else Icons.Outlined.FlashOff,
                            contentDescription = if (flashOn) "Flash on" else "Flash off",
                            tint = if (flashOn) Amber else TextHi
                        )
                    }
                    IconButton(onClick = {
                        lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK) {
                            CameraSelector.LENS_FACING_FRONT
                        } else {
                            CameraSelector.LENS_FACING_BACK
                        }
                    }) {
                        Icon(Icons.Outlined.Cameraswitch, contentDescription = "Flip camera", tint = TextHi)
                    }
                }

                Spacer(Modifier.weight(1f))

                if (!isOnline || cameraError != null || !eventActive || !memberActive || jobs.isNotEmpty()) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (cameraError != null) {
                            Surface(shape = RoundedCornerShape(12.dp), color = Danger.copy(alpha = 0.9f), contentColor = TextHi) {
                                Text(
                                    cameraError ?: "Camera unavailable",
                                    modifier = Modifier.fillMaxWidth().padding(10.dp),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                        if (ev != null && !memberActive) {
                            Surface(shape = RoundedCornerShape(12.dp), color = Surface2, contentColor = TextHi) {
                                Text(
                                    if (memberStatus == "pending")
                                        "Waiting for the host to approve your join request. You can shoot once approved."
                                    else
                                        "You are not an active member of this event. New shots are blocked.",
                                    modifier = Modifier.fillMaxWidth().padding(10.dp),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                        if (!eventActive && ev != null) {
                            Surface(shape = RoundedCornerShape(12.dp), color = Surface2, contentColor = TextHi) {
                                Text(
                                    "This event is closed. New shots are blocked.",
                                    modifier = Modifier.fillMaxWidth().padding(10.dp),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                        if (!isOnline) {
                            Surface(shape = RoundedCornerShape(12.dp), color = Amber.copy(alpha = 0.92f), contentColor = TextHi) {
                                Text(
                                    "Offline - shots are queued in the encrypted local vault and upload automatically when you reconnect.",
                                    modifier = Modifier.fillMaxWidth().padding(10.dp),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Ink.copy(alpha = 0.82f))
                        .navigationBarsPadding()
                        .padding(top = 10.dp, bottom = 14.dp)
                ) {
                    if (moments.isNotEmpty()) {
                        LazyRow(
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            item(key = "none") {
                                ChoiceChip(text = "No moment", selected = vm.selectedMomentId == null, onClick = { vm.selectMoment(null) })
                            }
                            items(moments, key = { it.id }) { moment ->
                                ChoiceChip(
                                    text = moment.name,
                                    selected = vm.selectedMomentId == moment.id,
                                    onClick = { vm.selectMoment(moment.id) }
                                )
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 22.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                            if (jobs.isNotEmpty()) {
                                val attention = jobs.count { it.state == PhotoStatus.NEEDS_ATTENTION }
                                Pill(
                                    text = if (attention > 0) "${jobs.size} pending - $attention!" else "${jobs.size} pending",
                                    color = if (attention > 0) Danger else Amber
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .size(78.dp)
                                .border(width = 4.dp, color = TextHi.copy(alpha = 0.85f), shape = CircleShape)
                                .padding(7.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        !eventActive || !granted || !memberActive -> TextLo.copy(alpha = 0.5f)
                                        vm.capturing -> TextLo
                                        else -> Amber
                                    }
                                )
                                .clickable(enabled = granted && eventActive && memberActive && !vm.capturing) {
                                    val cap = imageCapture
                                    if (cap == null) {
                                        vm.onCaptureFailed("Camera is not ready yet.")
                                        return@clickable
                                    }
                                    if (!vm.beginCapture()) return@clickable
                                    val file = File(captureDir, "cap_${UUID.randomUUID()}.jpg")
                                    val options = ImageCapture.OutputFileOptions.Builder(file).build()
                                    cap.takePicture(
                                        options,
                                        ContextCompat.getMainExecutor(context),
                                        object : ImageCapture.OnImageSavedCallback {
                                            override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                                                vm.onCaptured(file)
                                            }

                                            override fun onError(exception: ImageCaptureException) {
                                                runCatching { file.delete() }
                                                vm.onCaptureFailed(exception.message ?: "Capture failed")
                                            }
                                        }
                                    )
                                }
                        )
                        Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
                            Column(horizontalAlignment = Alignment.End) {
                                Text("Event camera", style = MaterialTheme.typography.labelSmall, color = TextLo)
                                Text(
                                    "Vault -> cloud",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextLo
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (granted && ev == null) {
        // Event is still loading from Room; keep showing the live preview.
    }
}

@Composable
private fun CameraPreview(
    modifier: Modifier,
    lensFacing: Int,
    onReady: (ImageCapture, Camera) -> Unit,
    onError: (String) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    val currentOnReady by rememberUpdatedState(onReady)
    val currentOnError by rememberUpdatedState(onError)

    DisposableEffect(Unit) {
        onDispose {
            runCatching { ProcessCameraProvider.getInstance(context).get().unbindAll() }
        }
    }

    AndroidView(factory = { previewView }, modifier = modifier)

    LaunchedEffect(lensFacing) {
        runCatching {
            val provider = context.awaitCameraProvider()
            val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
            val capture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .setJpegQuality(92)
                .build()
            val selector = CameraSelector.Builder().requireLensFacing(lensFacing).build()
            provider.unbindAll()
            val camera = provider.bindToLifecycle(lifecycleOwner, selector, preview, capture)
            currentOnReady(capture, camera)
        }.onFailure { currentOnError(it.message ?: "Camera unavailable") }
    }
}

private suspend fun Context.awaitCameraProvider(): ProcessCameraProvider =
    kotlinx.coroutines.suspendCancellableCoroutine { cont ->
        val future = ProcessCameraProvider.getInstance(this@awaitCameraProvider)
        future.addListener({
            try {
                cont.resumeWith(Result.success(future.get()))
            } catch (e: Exception) {
                cont.resumeWith(Result.failure(e))
            }
        }, ContextCompat.getMainExecutor(this@awaitCameraProvider))
    }
