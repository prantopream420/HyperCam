package com.hypercam.ui.screens

import android.app.Activity
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RenderEffect
import android.graphics.SurfaceTexture
import android.opengl.GLSurfaceView
import android.os.Build
import android.util.Size
import android.view.TextureView
import android.view.View
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.hypercam.ui.utils.applyPreviewTransform
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hypercam.camera.AspectRatio
import com.hypercam.camera.CameraMode
import com.hypercam.camera.FocusPeakingRenderer
import com.hypercam.processing.ImageProcessor
import com.hypercam.ui.components.*
import com.hypercam.ui.theme.*
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * Main HyperOS 4 Camera Screen assembling the full-screen TextureView viewfinder,
 * OpenGL focus-peaking overlay, gesture handlers, Pro controls, Leica filter bar,
 * and bottom shutter/carousel deck.
 */
@Composable
fun CameraScreen(
    viewModel: CameraViewModel = viewModel()
) {
    val currentMode by viewModel.currentMode.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val videoQuality by viewModel.videoQuality.collectAsState()
    val previewSize by viewModel.previewSize.collectAsState()
    val sensorOrientation by viewModel.sensorOrientation.collectAsState()
    val isProcessingPortrait by viewModel.isProcessingPortrait.collectAsState()
    val isRecording by viewModel.isRecording.collectAsState()
    val recordingDurationMs by viewModel.recordingDurationMs.collectAsState()
    val zoomLevel by viewModel.zoomLevel.collectAsState()
    val flashMode by viewModel.flashMode.collectAsState()
    val isHdrEnabled by viewModel.isHdrEnabled.collectAsState()
    val isAiEnabled by viewModel.isAiEnabled.collectAsState()
    val timerDelay by viewModel.timerDelay.collectAsState()
    val aspectRatio by viewModel.aspectRatio.collectAsState()
    val gridType by viewModel.gridType.collectAsState()
    val selectedFilter by viewModel.selectedFilter.collectAsState()
    val isFocusPeakingEnabled by viewModel.isFocusPeakingEnabled.collectAsState()
    val isWatermarkEnabled by viewModel.isWatermarkEnabled.collectAsState()
    val isLogVideoEnabled by viewModel.logVideoEnabled.collectAsState()
    val isLogSupported by viewModel.isLogVideoSupported.collectAsState()
    val is50MpSupported by viewModel.is50MpSupported.collectAsState()
    val isZoomSupported by viewModel.isZoomSupported.collectAsState()
    val videoProfile by viewModel.videoProfile.collectAsState()
    val lastCapturedUri by viewModel.lastCapturedUri.collectAsState()
    val captureState by viewModel.captureState.collectAsState()
    val currentCameraInfo by viewModel.currentCameraInfo.collectAsState()

    val manualIso by viewModel.manualIso.collectAsState()
    val manualShutter by viewModel.manualShutterSpeed.collectAsState()
    val manualEv by viewModel.manualEv.collectAsState()
    val manualWb by viewModel.manualWb.collectAsState()
    val manualFocus by viewModel.manualFocusDistance.collectAsState()
    val flashTrigger by viewModel.flashOverlayTrigger.collectAsState()

    var showFilters by remember { mutableStateOf(false) }
    var showQuickAccess by remember { mutableStateOf(true) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showGalleryViewer by remember { mutableStateOf(false) }
    var lastBackPressTimeMs by remember { mutableLongStateOf(0L) }
    var focusRingPoint by remember { mutableStateOf<Offset?>(null) }
    var showShutterFlash by remember { mutableStateOf(false) }
    var textureViewRef by remember { mutableStateOf<TextureView?>(null) }
    val context = LocalContext.current

    // System back / predictive back navigation:
    // 1. Sub-screens & menus always return to the immediate previous screen / viewfinder.
    // 2. Root viewfinder requires a double-back within 2s with a toast confirmation.
    BackHandler {
        when {
            showSettings -> showSettings = false
            showGalleryViewer -> showGalleryViewer = false
            showFilters -> showFilters = false
            showMoreMenu -> showMoreMenu = false
            else -> {
                val now = System.currentTimeMillis()
                if (now - lastBackPressTimeMs < 2000L) {
                    (context as? Activity)?.finish()
                } else {
                    lastBackPressTimeMs = now
                    Toast.makeText(context, "Press back again to exit", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> viewModel.pauseCamera()
                Lifecycle.Event.ON_RESUME -> viewModel.resumeCamera()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(flashTrigger) {
        if (flashTrigger > 0L) {
            showShutterFlash = true
            delay(90L)
            showShutterFlash = false
        }
    }

    LaunchedEffect(focusRingPoint) {
        if (focusRingPoint != null) {
            delay(1400L)
            focusRingPoint = null
        }
    }

    val flashAlpha by animateFloatAsState(
        targetValue = if (showShutterFlash) 0.55f else 0f,
        animationSpec = tween(80),
        label = "shutterFlash"
    )

    // Re-apply aspect-preserving transform whenever previewSize, aspectRatio, mode, recording state, or sensor orientation changes
    LaunchedEffect(previewSize, aspectRatio, currentMode, isRecording, sensorOrientation, textureViewRef) {
        val tv = textureViewRef ?: return@LaunchedEffect
        if (tv.width > 0 && tv.height > 0) {
            applyPreviewTransform(
                textureView = tv,
                previewSize = previewSize,
                sensorOrientation = sensorOrientation
            )
        }
    }

    // Apply real-time Leica color filter (or flat LOG preview curve in LOG Video mode) to the live TextureView
    LaunchedEffect(selectedFilter, currentMode, isLogVideoEnabled, textureViewRef) {
        val tv = textureViewRef ?: return@LaunchedEffect
        val isLogActive = (currentMode == CameraMode.VIDEO && isLogVideoEnabled)
        val cm = if (isLogActive) {
            android.graphics.ColorMatrix().apply {
                setSaturation(0.58f)
                postConcat(
                    android.graphics.ColorMatrix(
                        floatArrayOf(
                            0.84f, 0f, 0f, 0f, 18f,
                            0f, 0.84f, 0f, 0f, 18f,
                            0f, 0f, 0.84f, 0f, 18f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
            }
        } else {
            ImageProcessor.previewColorMatrix(selectedFilter)
        }
        val filter = ColorMatrixColorFilter(cm)
        val useEffect = isLogActive || selectedFilter != ImageProcessor.LeicaLook.NATURAL
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            tv.setRenderEffect(
                if (!useEffect) null
                else RenderEffect.createColorFilterEffect(filter)
            )
        } else {
            val paint = if (!useEffect) null
            else Paint().apply { colorFilter = filter }
            tv.setLayerType(View.LAYER_TYPE_HARDWARE, paint)
        }
    }

    val viewfinderModifier = when {
        currentMode == CameraMode.VIDEO -> Modifier
            .fillMaxWidth()
            .aspectRatio(9f / 16f)
        aspectRatio == AspectRatio.RATIO_4_3 -> Modifier
            .fillMaxWidth()
            .aspectRatio(3f / 4f)
        aspectRatio == AspectRatio.RATIO_16_9 -> Modifier
            .fillMaxWidth()
            .aspectRatio(9f / 16f)
        aspectRatio == AspectRatio.RATIO_1_1 -> Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
        else -> Modifier.fillMaxSize()
    }

    val currentZoomState by rememberUpdatedState(zoomLevel)
    val latestPreviewSize by rememberUpdatedState(previewSize)
    val latestSensorOrientation by rememberUpdatedState(sensorOrientation)
    val latestIsRecording by rememberUpdatedState(isRecording)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(HyperCamBlack)
    ) {
        // 1. Aspect-Ratio-Correct Camera2 TextureView Preview + Gestures
        Box(
            modifier = viewfinderModifier
                .align(Alignment.Center)
                .clipToBounds()
                .pointerInput(currentCameraInfo) {
                    detectTransformGestures { _, _, zoom, _ ->
                        if (zoom != 1f) {
                            viewModel.setZoom(currentZoomState * zoom)
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { offset ->
                            focusRingPoint = offset
                            val nx = (offset.x / size.width).coerceIn(0f, 1f)
                            val ny = (offset.y / size.height).coerceIn(0f, 1f)
                            viewModel.tapToFocus(nx, ny)
                        },
                        onDoubleTap = {
                            viewModel.switchCamera()
                        }
                    )
                }
        ) {
            AndroidView(
                factory = { ctx ->
                    TextureView(ctx).apply {
                        textureViewRef = this
                        var lastTransformKey: String? = null
                        addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
                            val w = right - left
                            val h = bottom - top
                            if (w > 0 && h > 0 && (w != (oldRight - oldLeft) || h != (oldBottom - oldTop))) {
                                applyPreviewTransform(
                                    textureView = this,
                                    previewSize = latestPreviewSize,
                                    sensorOrientation = latestSensorOrientation
                                )
                                lastTransformKey = "$w:$h:${latestPreviewSize.width}x${latestPreviewSize.height}:$latestSensorOrientation:$latestIsRecording"
                            }
                        }
                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(
                                surface: SurfaceTexture,
                                width: Int,
                                height: Int
                            ) {
                                viewModel.initializeCamera(surface)
                                applyPreviewTransform(
                                    textureView = this@apply,
                                    previewSize = latestPreviewSize,
                                    sensorOrientation = latestSensorOrientation
                                )
                                lastTransformKey = "$width:$height:${latestPreviewSize.width}x${latestPreviewSize.height}:$latestSensorOrientation:$latestIsRecording"
                            }

                            override fun onSurfaceTextureSizeChanged(
                                surface: SurfaceTexture,
                                width: Int,
                                height: Int
                            ) {
                                applyPreviewTransform(
                                    textureView = this@apply,
                                    previewSize = latestPreviewSize,
                                    sensorOrientation = latestSensorOrientation
                                )
                                lastTransformKey = "$width:$height:${latestPreviewSize.width}x${latestPreviewSize.height}:$latestSensorOrientation:$latestIsRecording"
                            }

                            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                                viewModel.onSurfaceDestroyed()
                                return true
                            }

                            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
                                // Always re-apply the aspect-preserving transform on
                                // every frame update. The TextureView size may be
                                // unchanged after returning from the gallery viewer,
                                // so a key-based guard would leave a stale transform
                                // and the preview would appear stretched.
                                applyPreviewTransform(
                                    textureView = this@apply,
                                    previewSize = latestPreviewSize,
                                    sensorOrientation = latestSensorOrientation
                                )
                            }
                        }
                    }
                },
                modifier = Modifier.fillMaxSize()
            )

            // 2. Focus Peaking OpenGL Overlay (Pro mode)
            if (currentMode == CameraMode.PRO && isFocusPeakingEnabled) {
                val renderer = remember { FocusPeakingRenderer().apply { isEnabled = true } }
                AndroidView(
                    factory = { ctx ->
                        GLSurfaceView(ctx).apply {
                            setEGLContextClientVersion(2)
                            setEGLConfigChooser(8, 8, 8, 8, 16, 0)
                            holder.setFormat(android.graphics.PixelFormat.TRANSLUCENT)
                            setZOrderOnTop(true)
                            setRenderer(renderer)
                            renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }

            // 3. Composition Grid Overlay
            GridOverlay(gridType = gridType)

            // 4. Touch-to-Focus Indicator
            focusRingPoint?.let { pt ->
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawCircle(
                        color = LeicaAmber,
                        radius = 34.dp.toPx(),
                        center = pt,
                        style = Stroke(width = 2.dp.toPx())
                    )
                }
            }

            // 5. Shutter Capture Flash Overlay
            if (flashAlpha > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(flashAlpha)
                        .background(Color.White)
                )
            }
        }

        // 6. Top Control Bar
        TopBar(
            flashMode = flashMode,
            isHdrEnabled = isHdrEnabled,
            isAiEnabled = isAiEnabled,
            timerDelay = timerDelay,
            aspectRatio = aspectRatio,
            videoQuality = videoQuality,
            gridType = gridType,
            isWatermarkEnabled = isWatermarkEnabled,
            isFocusPeakingEnabled = isFocusPeakingEnabled,
            isLogVideoEnabled = isLogVideoEnabled,
            isLogSupported = isLogSupported,
            currentMode = currentMode,
            onFlashToggle = { viewModel.toggleFlash() },
            onHdrToggle = { viewModel.toggleHdr() },
            onAiToggle = { viewModel.toggleAi() },
            onTimerCycle = { viewModel.cycleTimer() },
            onAspectRatioCycle = { viewModel.cycleAspectRatio() },
            onVideoQualityCycle = { viewModel.cycleVideoQuality() },
            onGridCycle = { viewModel.cycleGrid() },
            onWatermarkToggle = { viewModel.toggleWatermark() },
            onFocusPeakingToggle = { viewModel.toggleFocusPeaking() },
            onLogVideoToggle = { viewModel.toggleLogVideo() },
            onOpenSettings = {
                showMoreMenu = false
                showSettings = true
            },
            expanded = showMoreMenu,
            onExpandedChange = { showMoreMenu = it },
            modifier = Modifier.align(Alignment.TopCenter)
        )

        // Background DSLR Portrait Processing Pill
        if (isProcessingPortrait) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .windowInsetsPadding(WindowInsets.displayCutout.union(WindowInsets.statusBars))
                    .padding(top = 62.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(OverlayDark)
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            ) {
                Text(
                    text = "Processing DSLR Portrait...",
                    color = LeicaAmber,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        // Recording Timer Pill
        if (isRecording) {
            val totalSec = (recordingDurationMs / 1000L).toInt()
            val mins = totalSec / 60
            val secs = totalSec % 60
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 84.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(ShutterRecordRed.copy(alpha = 0.9f))
                    .padding(horizontal = 14.dp, vertical = 4.dp)
            ) {
                Text(
                    text = String.format(Locale.US, "● %02d:%02d", mins, secs),
                    color = ShutterWhite,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        // Countdown Timer Overlay
        val timerState = captureState as? CameraViewModel.CaptureState.Timer
        if (timerState != null) {
            Text(
                text = timerState.secondsRemaining.toString(),
                color = ShutterWhite,
                fontSize = 84.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.Center)
            )
        }

        // HYPERLOG active indicator badge
        AnimatedVisibility(
            visible = currentMode == CameraMode.VIDEO && isLogVideoEnabled && isLogSupported,
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(200)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .windowInsetsPadding(WindowInsets.displayCutout.union(WindowInsets.statusBars))
                .padding(top = 56.dp)
        ) {
            AnimatedContent(
                targetState = videoProfile.label,
                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(150)) },
                label = "hyperlogBadge"
            ) { profileLabel ->
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(OverlayDark)
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "HYPERLOG · $profileLabel",
                        color = LeicaAmber,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp
                    )
                }
            }
        }

        // Left / Right vertical quick-access sliders wired to CameraViewModel
        QuickAccessSliders(
            visible = showQuickAccess && !showSettings && !showGalleryViewer,
            ev = manualEv,
            zoomLevel = zoomLevel,
            minZoom = currentCameraInfo?.minZoom ?: 1.0f,
            maxZoom = currentCameraInfo?.maxZoom ?: 8.0f,
            zoomSupported = isZoomSupported,
            onEvChanged = { viewModel.setManualEv(it) },
            onZoomChanged = { viewModel.setZoom(it, animate = false) }
        )

        // 7. Bottom Control Deck
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(OverlayDark)
                .windowInsetsPadding(
                    WindowInsets.displayCutout.union(WindowInsets.navigationBars)
                        .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
                )
                .padding(bottom = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Zoom Control + Filter Toggle Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isZoomSupported) {
                    ZoomControl(
                        zoomLevel = zoomLevel,
                        minZoom = currentCameraInfo?.minZoom ?: 1.0f,
                        maxZoom = currentCameraInfo?.maxZoom ?: 8.0f,
                        isRecording = isRecording,
                        onZoomChanged = { z, animate -> viewModel.setZoom(z, animate) }
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                }
                IconButton(
                    onClick = { showFilters = !showFilters },
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(if (showFilters) LeicaRed.copy(alpha = 0.25f) else HyperCamSurfaceVariant)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = "Leica Looks",
                        tint = if (showFilters) LeicaRed else TextPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "QA",
                    color = if (showQuickAccess) LeicaAmber else TextSecondary,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (showQuickAccess) LeicaAmber.copy(alpha = 0.2f) else HyperCamSurfaceVariant)
                        .clickable { showQuickAccess = !showQuickAccess }
                        .padding(horizontal = 8.dp, vertical = 7.dp)
                )
            }

            // Leica Filter Strip
            AnimatedVisibility(visible = showFilters) {
                FilterSelector(
                    selectedFilter = selectedFilter,
                    onFilterSelected = { viewModel.setFilter(it) }
                )
            }

            // Pro Mode Manual Controls
            AnimatedVisibility(visible = currentMode == CameraMode.PRO) {
                ManualControlPanel(
                    cameraInfo = currentCameraInfo,
                    iso = manualIso,
                    shutterSpeedNs = manualShutter,
                    ev = manualEv,
                    whiteBalance = manualWb,
                    focusDistance = manualFocus,
                    onIsoChanged = { viewModel.setManualIso(it) },
                    onShutterChanged = { viewModel.setManualShutterSpeed(it) },
                    onEvChanged = { viewModel.setManualEv(it) },
                    onWbChanged = { viewModel.setManualWhiteBalance(it) },
                    onFocusChanged = { viewModel.setManualFocus(it) },
                    modifier = Modifier.padding(bottom = 6.dp)
                )
            }

            // Mode Carousel
            ModeCarousel(
                currentMode = currentMode,
                supports50Mp = is50MpSupported,
                onModeChanged = { viewModel.setMode(it) }
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Shutter Row: Gallery Preview | Shutter Button | Switch Camera
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 32.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                GalleryPreview(
                    lastMediaUri = lastCapturedUri,
                    galleryOption = settings.defaultGallery
                )

                ShutterButton(
                    mode = currentMode,
                    isRecording = isRecording,
                    onClick = { viewModel.onShutterClicked() },
                    isProcessing = captureState is CameraViewModel.CaptureState.Capturing || captureState is CameraViewModel.CaptureState.Processing
                )

                IconButton(
                    onClick = {
                        // On devices with multiple back cameras (Samsung ultra-wide,
                        // telephoto, etc.), cycle through physical back lenses first;
                        // fall back to front/back switch when only one back camera.
                        val info = currentCameraInfo
                        if (info != null && info.isBackCamera) {
                            viewModel.cycleBackLens()
                        } else {
                            viewModel.switchCamera()
                        }
                    },
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(HyperCamSurfaceVariant)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Cameraswitch,
                        contentDescription = "Switch Camera",
                        tint = TextPrimary,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        }

        // Full-screen overlays kept above viewfinder so TextureView surface stays alive
        if (showSettings) {
            SettingsScreen(
                settings = settings,
                onUpdateSettings = { viewModel.updateSettings(it) },
                onBack = { showSettings = false }
            )
        } else if (showGalleryViewer) {
            MediaViewerScreen(
                mediaUri = lastCapturedUri,
                galleryOption = settings.defaultGallery,
                onBack = { showGalleryViewer = false }
            )
        }
    }
}
