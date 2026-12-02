package com.airclip.airclip.ui.screens

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Recording
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.camera.view.video.AudioConfig
import androidx.lifecycle.Observer
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import com.airclip.airclip.ui.theme.LocalAirclipColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.UUID

@Composable
internal fun AirclipCameraScreen(
    onClose: () -> Unit,
    onCaptured: (Uri, String) -> Unit,
    onError: (String) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val controller = remember(context) {
        LifecycleCameraController(context).apply {
            setEnabledUseCases(CameraController.IMAGE_CAPTURE)
        }
    }
    val previewView = remember(context, controller) {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
            this.controller = controller
        }
    }
    var previewReady by remember { mutableStateOf(false) }
    var pendingPhotoFile by remember { mutableStateOf<File?>(null) }
    var recording by remember { mutableStateOf<Recording?>(null) }
    var recordingStartedAt by remember { mutableStateOf(0L) }
    var releaseRequested by remember { mutableStateOf(false) }
    var stopScheduled by remember { mutableStateOf(false) }
    var isRecording by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var discardRecording by remember { mutableStateOf(false) }
    var captureCancelled by remember { mutableStateOf(false) }
    var pressed by remember { mutableStateOf(false) }
    val activity = context as? Activity
    val isDark = LocalAirclipColors.current.isDark

    SideEffect {
        activity?.let {
            WindowCompat.getInsetsController(it.window, it.window.decorView).apply {
                isAppearanceLightStatusBars = false
                isAppearanceLightNavigationBars = false
            }
        }
    }
    DisposableEffect(activity, isDark) {
        onDispose {
            activity?.let {
                WindowCompat.getInsetsController(it.window, it.window.decorView).apply {
                    isAppearanceLightStatusBars = !isDark
                    isAppearanceLightNavigationBars = !isDark
                }
            }
        }
    }

    fun captureFile(extension: String): File = File(
        context.cacheDir,
        "shared_images/capture-${UUID.randomUUID()}.$extension",
    ).also { it.parentFile?.mkdirs() }

    fun close() {
        if (recording != null) {
            discardRecording = true
            recording?.stop()
        } else {
            captureCancelled = true
            pendingPhotoFile?.delete()
            pendingPhotoFile = null
            onClose()
        }
    }

    fun takePhoto() {
        if (busy || recording != null) return
        if (!previewReady) return
        busy = true
        val file = captureFile("jpg")
        pendingPhotoFile = file
        scope.launch {
            delay(10_000)
            if (pendingPhotoFile == file) {
                pendingPhotoFile = null
                busy = false
                file.delete()
                onError("Camera did not finish capturing. Please try again")
            }
        }
        try {
            controller.takePicture(
                ImageCapture.OutputFileOptions.Builder(file).build(),
                ContextCompat.getMainExecutor(context),
                object : ImageCapture.OnImageSavedCallback {
                    override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                        if (pendingPhotoFile != file) {
                            file.delete()
                            return
                        }
                        pendingPhotoFile = null
                        busy = false
                        if (captureCancelled) file.delete()
                        else {
                            val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
                            onCaptured(uri, "image/jpeg")
                        }
                    }

                    override fun onError(exception: ImageCaptureException) {
                        if (pendingPhotoFile != file) return
                        pendingPhotoFile = null
                        busy = false
                        file.delete()
                        Log.e("AirclipCamera", "Photo capture failed", exception)
                        onError("Could not capture the photo")
                    }
                },
            )
        } catch (exception: Exception) {
            pendingPhotoFile = null
            busy = false
            file.delete()
            Log.e("AirclipCamera", "Photo capture could not start", exception)
            onError("Camera is not ready yet")
        }
    }

    fun scheduleVideoStop() {
        val current = recording ?: return
        if (stopScheduled || recordingStartedAt == 0L) return
        stopScheduled = true
        scope.launch {
            val elapsed = SystemClock.elapsedRealtime() - recordingStartedAt
            if (elapsed < 750L) delay(750L - elapsed)
            current.stop()
        }
    }

    fun startVideo() {
        if (busy || recording != null) return
        if (!previewReady) return
        busy = true
        releaseRequested = false
        stopScheduled = false
        recordingStartedAt = 0L
        val file = captureFile("mp4")
        val audio = if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            AudioConfig.create(true)
        } else AudioConfig.AUDIO_DISABLED
        try {
            controller.setEnabledUseCases(CameraController.VIDEO_CAPTURE)
            recording = controller.startRecording(
                FileOutputOptions.Builder(file).build(), audio,
                ContextCompat.getMainExecutor(context),
            ) { event ->
                when (event) {
                    is VideoRecordEvent.Start -> {
                        recordingStartedAt = SystemClock.elapsedRealtime()
                        isRecording = true
                        if (releaseRequested) scheduleVideoStop()
                    }
                    is VideoRecordEvent.Finalize -> {
                        recording = null
                        isRecording = false
                        busy = false
                        runCatching { controller.setEnabledUseCases(CameraController.IMAGE_CAPTURE) }
                        if (discardRecording) {
                            file.delete()
                            onClose()
                        } else if (!event.hasError() && file.length() > 0L) {
                            val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
                            onCaptured(uri, "video/mp4")
                        } else {
                            file.delete()
                            Log.e("AirclipCamera", "Video recording failed with code ${event.error}")
                            onError("Could not record the video")
                        }
                    }
                }
            }
        } catch (exception: Exception) {
            recording = null
            busy = false
            file.delete()
            runCatching { controller.setEnabledUseCases(CameraController.IMAGE_CAPTURE) }
            Log.e("AirclipCamera", "Video recording could not start", exception)
            onError("Camera is not ready yet")
        }
    }

    fun stopVideo() {
        releaseRequested = true
        scheduleVideoStop()
    }

    val latestPhoto by rememberUpdatedState(::takePhoto)
    val latestStart by rememberUpdatedState(::startVideo)
    val latestStop by rememberUpdatedState(::stopVideo)
    BackHandler { close() }
    DisposableEffect(previewView, lifecycleOwner) {
        val observer = Observer<PreviewView.StreamState> { state ->
            previewReady = state == PreviewView.StreamState.STREAMING
        }
        previewView.previewStreamState.observe(lifecycleOwner, observer)
        onDispose { previewView.previewStreamState.removeObserver(observer) }
    }
    DisposableEffect(controller, lifecycleOwner) {
        runCatching { controller.bindToLifecycle(lifecycleOwner) }
            .onFailure {
                Log.e("AirclipCamera", "Camera binding failed", it)
                onError("Camera is unavailable")
            }
        onDispose {
            recording?.stop()
            controller.unbind()
        }
    }
    LaunchedEffect(previewReady) {
        if (!previewReady) {
            delay(8_000)
            if (!previewReady && recording == null) onError("Camera preview could not start")
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            IconButton(onClick = ::close, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Outlined.Close, contentDescription = "Close camera", tint = Color.White)
            }
        }

        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.52f))
                .navigationBarsPadding().padding(top = 20.dp, bottom = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                when {
                    releaseRequested -> "Finishing video…"
                    isRecording -> "Recording… release to send"
                    recording != null -> "Starting video…"
                    busy -> "Capturing…"
                    !previewReady -> "Starting camera…"
                    else -> "Tap for photo · Hold for video"
                },
                color = Color.White.copy(alpha = 0.88f), fontSize = 14.sp,
            )
            val shutterScale by animateFloatAsState(if (pressed) 0.94f else 1f,
                tween(130), label = "Camera shutter press")
            Box(
                Modifier.size(76.dp)
                    .graphicsLayer { scaleX = shutterScale; scaleY = shutterScale }
                    .clip(CircleShape)
                    .border(3.dp, Color.White, CircleShape)
                    .padding(6.dp)
                    .clip(CircleShape)
                    .background(if (isRecording) Color(0xFFE34E4E) else Color.White)
                    .pointerInput(controller) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            pressed = true
                            val released = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis.toLong()) {
                                waitForUpOrCancellation()
                            }
                            if (released != null) {
                                pressed = false
                                latestPhoto()
                            } else if (currentEvent.changes.any { it.id == down.id && it.pressed }) {
                                latestStart()
                                waitForUpOrCancellation()
                                pressed = false
                                latestStop()
                            } else {
                                pressed = false
                            }
                        }
                    },
            )
        }
    }
}
