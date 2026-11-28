package com.hypercam.ui.screens

import android.app.Activity
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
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
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
    val portraitBlurOverlay by viewModel.portraitBlurOverlay.collectAsState()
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

    // Re-apply aspect-preserving transform whenever previewSize or aspectRatio changes
    LaunchedEffect(previewSize, aspectRatio, currentMode, textureViewRef) {
        val tv = textureViewRef ?: return@LaunchedEffect
        if (tv.width > 0 && tv.height > 0) {
            applyPreviewTransform(tv, tv.width, tv.height, previewSize)
        }
    }

    // Apply real-time Leica color filter to the live TextureView
    LaunchedEffect(selectedFilter, textureViewRef) {
        val tv = textureViewRef ?: return@LaunchedEffect
        val cm = ImageProcessor.previewColorMatrix(selectedFilter)
        val filter = ColorMatrixColorFilter(cm)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            tv.setRenderEffect(
                if (selectedFilter == ImageProcessor.LeicaLook.NATURAL) null
                else RenderEffect.createColorFilterEffect(filter)
            )
        } else {
            val paint = if (selectedFilter == ImageProcessor.LeicaLook.NATURAL) null
            else Paint().apply { colorFilter = filter }
            tv.setLayerType(View.LAYER_TYPE_HARDWARE, paint)
        }
    }

    // Live human detection & background blur in Portrait mode viewfinder
    LaunchedEffect(currentMode, textureViewRef) {
        if (currentMode != CameraMode.PORTRAIT) return@LaunchedEffect
        while (true) {
            val tv = textureViewRef
            if (tv != null && tv.isAvailable && tv.width > 0 && tv.height > 0) {
                val frame = tv.getBitmap(180, 240)
                if (frame != null) {
                    viewModel.processPortraitPreviewFrame(frame)
                }
            }
            delay(100L)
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
                        addOnLayoutChangeListener { v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
                            val w = right - left
                            val h = bottom - top
                            if (w > 0 && h > 0 && (w != (oldRight - oldLeft) || h != (oldBottom - oldTop))) {
                                applyPreviewTransform(this, w, h, previewSize)
                            }
                        }
                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(
                                surface: SurfaceTexture,
                                width: Int,
                                height: Int
                            ) {
                                viewModel.initializeCamera(surface)
                                applyPreviewTransform(this@apply, width, height, previewSize)
                            }

                            override fun onSurfaceTextureSizeChanged(
                                surface: SurfaceTexture,
                                width: Int,
                                height: Int
                            ) {
                                applyPreviewTransform(this@apply, width, height, previewSize)
                            }

                            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                                viewModel.onSurfaceDestroyed()
                                return true
                            }

                            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
                        }
                    }
                },
                modifier = Modifier.fillMaxSize()
            )

            // 1b. Live Portrait Mode Human-Aware Blur Overlay
            if (currentMode == CameraMode.PORTRAIT) {
                portraitBlurOverlay?.let { overlayBmp ->
                    Image(
                        bitmap = overlayBmp.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }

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

        // Exposure Indicator on right edge
        ExposureIndicator(
            ev = manualEv,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 12.dp)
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
                ZoomControl(
                    zoomLevel = zoomLevel,
                    minZoom = currentCameraInfo?.minZoom ?: 1.0f,
                    maxZoom = currentCameraInfo?.maxZoom ?: 8.0f,
                    isRecording = isRecording,
                    onZoomChanged = { viewModel.setZoom(it) }
                )
                Spacer(modifier = Modifier.width(12.dp))
                IconButton(
                    onClick = { showFilters = !showFilters },
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(if (showFilters) LeicaRed.copy(alpha = 0.25f) else HyperCamSurfaceVariant)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = "Leica Filters",
                        tint = if (showFilters) LeicaRed else TextPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                }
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
                    galleryOption = settings.defaultGallery,
                    onClick = { showGalleryViewer = true }
                )

                ShutterButton(
                    mode = currentMode,
                    isRecording = isRecording,
                    onClick = { viewModel.onShutterClicked() }
                )

                IconButton(
                    onClick = { viewModel.switchCamera() },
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

/**
 * Applies a center-crop aspect-preserving Matrix to [textureView] so the
 * Camera2 preview stream never stretches or squishes inside any container ratio.
 */
private fun applyPreviewTransform(
    textureView: TextureView,
    viewWidth: Int,
    viewHeight: Int,
    previewSize: Size
) {
    if (viewWidth <= 0 || viewHeight <= 0 || previewSize.width <= 0 || previewSize.height <= 0) return

    val matrix = Matrix()
    // In portrait, camera sensor stream (width > height) maps to (height x width) on screen
    val bufferPortraitW = previewSize.height.toFloat()
    val bufferPortraitH = previewSize.width.toFloat()
    val naturalRatio = bufferPortraitW / bufferPortraitH
    val viewRatio = viewWidth.toFloat() / viewHeight.toFloat()

    val scaleX: Float
    val scaleY: Float
    if (viewRatio > naturalRatio) {
        scaleX = 1f
        scaleY = viewRatio / naturalRatio
    } else {
        scaleX = naturalRatio / viewRatio
        scaleY = 1f
    }

    matrix.setScale(scaleX, scaleY, viewWidth / 2f, viewHeight / 2f)
    textureView.setTransform(matrix)
}
