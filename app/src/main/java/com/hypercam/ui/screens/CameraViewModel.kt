package com.hypercam.ui.screens

import android.app.Application
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CaptureResult
import android.net.Uri
import android.util.Log
import android.util.Size
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.hypercam.camera.*
import com.hypercam.processing.ImageProcessor
import com.hypercam.settings.CameraSettings
import com.hypercam.settings.ImageOutputFormat
import com.hypercam.settings.SettingsRepository
import com.hypercam.utils.ExifHelper
import com.hypercam.utils.MediaSaver
import com.hypercam.utils.OrientationListener
import com.hypercam.utils.SoundPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class CameraViewModel(application: Application) : AndroidViewModel(application) {

    companion object {
        private const val TAG = "CameraViewModel"
    }

    sealed class CaptureState {
        object Idle : CaptureState()
        object Focusing : CaptureState()
        object Capturing : CaptureState()
        data class Timer(val secondsRemaining: Int) : CaptureState()
        object Processing : CaptureState()
        data class Error(val message: String) : CaptureState()
    }

    private val cameraEngine = CameraEngine(application)
    private val imageProcessor = ImageProcessor(application)
    private val videoRecorder = VideoRecorder(application)
    private val mediaSaver = MediaSaver(application)
    private val soundPlayer = SoundPlayer(application)
    private val settingsRepository = SettingsRepository(application)
    val orientationListener = OrientationListener(application)

    val settings: StateFlow<CameraSettings> = settingsRepository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, CameraSettings())

    private var previewSurfaceTexture: SurfaceTexture? = null
    private var timerJob: Job? = null
    private var recordingTimerJob: Job? = null
    private var zoomAnimJob: Job? = null
    private var lastZoomUpdateNs: Long = 0L
    private var portraitPreviewBusy = false
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val backgroundProcessingDispatcher = Dispatchers.Default.limitedParallelism(1)

    val previewSize: StateFlow<Size> = cameraEngine.previewSize
    val sensorOrientation: StateFlow<Int> = cameraEngine.sensorOrientationFlow

    private val _portraitBlurOverlay = MutableStateFlow<Bitmap?>(null)
    val portraitBlurOverlay: StateFlow<Bitmap?> = _portraitBlurOverlay.asStateFlow()

    private val _isProcessingPortrait = MutableStateFlow(false)
    val isProcessingPortrait: StateFlow<Boolean> = _isProcessingPortrait.asStateFlow()

    private val _currentMode = MutableStateFlow(CameraMode.PHOTO)
    val currentMode: StateFlow<CameraMode> = _currentMode.asStateFlow()

    private val _videoQuality = MutableStateFlow(VideoQuality.UHD_4K_60)
    val videoQuality: StateFlow<VideoQuality> = _videoQuality.asStateFlow()

    private val _captureConfig = MutableStateFlow(CaptureConfig.AUTO)
    val captureConfig: StateFlow<CaptureConfig> = _captureConfig.asStateFlow()

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _recordingDurationMs = MutableStateFlow(0L)
    val recordingDurationMs: StateFlow<Long> = _recordingDurationMs.asStateFlow()

    private val _zoomLevel = MutableStateFlow(1.0f)
    val zoomLevel: StateFlow<Float> = _zoomLevel.asStateFlow()

    private val _flashMode = MutableStateFlow(FlashMode.AUTO)
    val flashMode: StateFlow<FlashMode> = _flashMode.asStateFlow()

    private val _isHdrEnabled = MutableStateFlow(false)
    val isHdrEnabled: StateFlow<Boolean> = _isHdrEnabled.asStateFlow()

    private val _isAiEnabled = MutableStateFlow(true)
    val isAiEnabled: StateFlow<Boolean> = _isAiEnabled.asStateFlow()

    private val _timerDelay = MutableStateFlow(TimerDelay.OFF)
    val timerDelay: StateFlow<TimerDelay> = _timerDelay.asStateFlow()

    private val _aspectRatio = MutableStateFlow(AspectRatio.RATIO_4_3)
    val aspectRatio: StateFlow<AspectRatio> = _aspectRatio.asStateFlow()

    private val _gridType = MutableStateFlow(GridType.NONE)
    val gridType: StateFlow<GridType> = _gridType.asStateFlow()

    private val _selectedFilter = MutableStateFlow(ImageProcessor.LeicaLook.NATURAL)
    val selectedFilter: StateFlow<ImageProcessor.LeicaLook> = _selectedFilter.asStateFlow()

    private val _isFocusPeakingEnabled = MutableStateFlow(false)
    val isFocusPeakingEnabled: StateFlow<Boolean> = _isFocusPeakingEnabled.asStateFlow()

    private val _isWatermarkEnabled = MutableStateFlow(true)
    val isWatermarkEnabled: StateFlow<Boolean> = _isWatermarkEnabled.asStateFlow()

    private val _logVideoEnabled = MutableStateFlow(false)
    val logVideoEnabled: StateFlow<Boolean> = _logVideoEnabled.asStateFlow()

    private val _videoProfile = MutableStateFlow(VideoProfile.STOCK)
    val videoProfile: StateFlow<VideoProfile> = _videoProfile.asStateFlow()

    private val _is50MpSupported = MutableStateFlow(true)
    val is50MpSupported: StateFlow<Boolean> = _is50MpSupported.asStateFlow()

    private val _isAv1Supported = MutableStateFlow(FeatureFlags.isAv1VideoSupported())
    val isAv1Supported: StateFlow<Boolean> = _isAv1Supported.asStateFlow()

    private val _isLogVideoSupported = MutableStateFlow(true)
    val isLogVideoSupported: StateFlow<Boolean> = _isLogVideoSupported.asStateFlow()

    private val _isRawSupported = MutableStateFlow(true)
    val isRawSupported: StateFlow<Boolean> = _isRawSupported.asStateFlow()

    private val _isZoomSupported = MutableStateFlow(true)
    val isZoomSupported: StateFlow<Boolean> = _isZoomSupported.asStateFlow()

    private val _lastCapturedUri = MutableStateFlow<Uri?>(null)
    val lastCapturedUri: StateFlow<Uri?> = _lastCapturedUri.asStateFlow()

    private val _captureState = MutableStateFlow<CaptureState>(CaptureState.Idle)
    val captureState: StateFlow<CaptureState> = _captureState.asStateFlow()

    private val _currentCameraInfo = MutableStateFlow<CameraInfo?>(null)
    val currentCameraInfo: StateFlow<CameraInfo?> = _currentCameraInfo.asStateFlow()

    private val _manualIso = MutableStateFlow<Int?>(null)
    val manualIso: StateFlow<Int?> = _manualIso.asStateFlow()

    private val _manualShutterSpeed = MutableStateFlow<Long?>(null)
    val manualShutterSpeed: StateFlow<Long?> = _manualShutterSpeed.asStateFlow()

    private val _manualEv = MutableStateFlow(0)
    val manualEv: StateFlow<Int> = _manualEv.asStateFlow()

    private val _manualWb = MutableStateFlow(WhiteBalancePreset.AUTO)
    val manualWb: StateFlow<WhiteBalancePreset> = _manualWb.asStateFlow()

    private val _manualFocusDistance = MutableStateFlow<Float?>(null)
    val manualFocusDistance: StateFlow<Float?> = _manualFocusDistance.asStateFlow()

    private val _flashOverlayTrigger = MutableStateFlow(0L)
    val flashOverlayTrigger: StateFlow<Long> = _flashOverlayTrigger.asStateFlow()

    init {
        orientationListener.enable()
        viewModelScope.launch {
            orientationListener.rotationDegrees.collect { deg ->
                cameraEngine.setDeviceOrientation(deg)
            }
        }
        cameraEngine.initialize()
        setupEngineCallbacks()
        viewModelScope.launch {
            _lastCapturedUri.value = mediaSaver.getLastCapturedMediaUri()
        }
        viewModelScope.launch {
            settings.collect { s ->
                _isHdrEnabled.value = s.trueHdrEnabled
                _isWatermarkEnabled.value = s.watermarkEnabled
                _videoQuality.value = s.videoQuality
                _gridType.value = s.gridType
                _logVideoEnabled.value = s.logVideoEnabled
                cameraEngine.setHdrEnabled(s.trueHdrEnabled)
                syncCapturePipelineOptions()
            }
        }
    }

    fun updateSettings(transform: (CameraSettings) -> CameraSettings) {
        viewModelScope.launch {
            settingsRepository.update(transform)
        }
    }

    fun processPortraitPreviewFrame(frame: Bitmap) {
        if (portraitPreviewBusy || _currentMode.value != CameraMode.PORTRAIT) {
            frame.recycle()
            return
        }
        portraitPreviewBusy = true
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val overlay = imageProcessor.portraitProcessor.createLivePreviewBlurOverlay(
                    previewFrame = frame,
                    aiEnabled = _isAiEnabled.value
                )
                _portraitBlurOverlay.value = overlay
            } finally {
                frame.recycle()
                portraitPreviewBusy = false
            }
        }
    }

    private fun setupEngineCallbacks() {
        cameraEngine.onCameraOpened = { info ->
            _currentCameraInfo.value = info
            val chars = cameraEngine.getCameraCharacteristics()
            _is50MpSupported.value = FeatureFlags.is50MpUnbinnedSupported(chars)
            _isLogVideoSupported.value = FeatureFlags.isLogVideoSupported(chars)
            _isRawSupported.value = FeatureFlags.isRawCaptureSupported(chars)
            _isZoomSupported.value = FeatureFlags.isZoomControlSupported(chars)
            if (_currentMode.value == CameraMode.HIGHRES_50MP && !_is50MpSupported.value) {
                setMode(CameraMode.PHOTO)
            }
        }
        cameraEngine.onError = { msg ->
            _captureState.value = CaptureState.Error(msg)
        }
        cameraEngine.onPhotoCaptured = { bytes, sensorOrientation, result ->
            handleCapturedPayload(
                CameraEngine.CapturedFramePayload(
                    jpegBytes = bytes,
                    sensorOrientation = sensorOrientation,
                    captureResult = result
                )
            )
        }
        cameraEngine.onPhotoPayloadCaptured = { payload ->
            handleCapturedPayload(payload)
        }
        cameraEngine.onFocusStateChanged = { focused ->
            if (focused && _captureState.value == CaptureState.Focusing) {
                soundPlayer.playFocusComplete()
                _captureState.value = CaptureState.Idle
            }
        }
    }

    private fun currentPreviewRatio(): Float {
        if (_currentMode.value == CameraMode.VIDEO) return 16f / 9f
        return when (_aspectRatio.value) {
            AspectRatio.RATIO_4_3 -> 4f / 3f
            AspectRatio.RATIO_16_9 -> 16f / 9f
            AspectRatio.RATIO_1_1 -> 4f / 3f
            AspectRatio.RATIO_FULL -> 16f / 9f
        }
    }

    fun initializeCamera(surfaceTexture: SurfaceTexture) {
        previewSurfaceTexture = surfaceTexture
        val targetSize = selectBestOutputSize()
        cameraEngine.openCamera(
            surfaceTexture = surfaceTexture,
            targetSize = targetSize,
            previewAspectRatio = currentPreviewRatio()
        )
    }

    fun pauseCamera() {
        if (_isRecording.value) {
            stopVideoRecording()
        }
        cameraEngine.closeCamera()
        orientationListener.disable()
    }

    fun onSurfaceDestroyed() {
        pauseCamera()
        cameraEngine.releasePreviewSurface()
    }

    fun resumeCamera() {
        orientationListener.enable()
        val st = previewSurfaceTexture ?: return
        if (!cameraEngine.isCameraOpen.value) {
            cameraEngine.openCamera(
                surfaceTexture = st,
                targetSize = selectBestOutputSize(),
                previewAspectRatio = currentPreviewRatio()
            )
        }
    }

    fun switchCamera() {
        if (_isRecording.value) return
        _zoomLevel.value = 1.0f
        _captureConfig.value = _captureConfig.value.copy(zoomRatio = 1.0f)
        cameraEngine.switchCamera(
            targetSize = selectBestOutputSize(),
            previewAspectRatio = currentPreviewRatio()
        )
    }

    fun cycleBackLens() {
        if (_isRecording.value) return
        _zoomLevel.value = 1.0f
        _captureConfig.value = _captureConfig.value.copy(zoomRatio = 1.0f)
        cameraEngine.cycleBackLens(
            targetSize = selectBestOutputSize(),
            previewAspectRatio = currentPreviewRatio()
        )
    }

    private fun syncCapturePipelineOptions() {
        val mode = _currentMode.value
        val raw = settings.value.imageFormat == ImageOutputFormat.JPEG_RAW
        val burstCount = when (mode) {
            CameraMode.HIGHRES_50MP, CameraMode.VIDEO -> 1
            CameraMode.NIGHT -> 5
            CameraMode.PRO -> if (_manualIso.value == null && _manualShutterSpeed.value == null) 4 else 1
            else -> 4
        }
        cameraEngine.setCapturePipelineOptions(
            depthEnabled = (mode == CameraMode.PORTRAIT),
            rawEnabled = raw,
            burstCount = burstCount,
            nightMode = (mode == CameraMode.NIGHT)
        )
    }

    private fun selectBestOutputSize(): Size? {
        val sizes = cameraEngine.getSupportedOutputSizes(ImageFormat.JPEG)
        if (sizes.isEmpty()) return null

        // Enforce maximum native sensor resolution without downscaling
        if (_currentMode.value == CameraMode.HIGHRES_50MP || _aspectRatio.value == AspectRatio.RATIO_FULL) {
            return sizes.maxByOrNull { it.width.toLong() * it.height.toLong() }
        }
        val targetRatio = when (_aspectRatio.value) {
            AspectRatio.RATIO_16_9 -> 16f / 9f
            else -> 4f / 3f
        }
        val ratioMatched = sizes.filter {
            val r = it.width.toFloat() / it.height.toFloat()
            kotlin.math.abs(r - targetRatio) < 0.05f
        }
        return ratioMatched.maxByOrNull { it.width.toLong() * it.height.toLong() }
            ?: sizes.maxByOrNull { it.width.toLong() * it.height.toLong() }
    }

    fun setMode(mode: CameraMode) {
        if (_isRecording.value) return
        if (mode == CameraMode.HIGHRES_50MP && !_is50MpSupported.value) return
        val prevMode = _currentMode.value
        _currentMode.value = mode
        if (mode != CameraMode.PORTRAIT) {
            _portraitBlurOverlay.value = null
        }
        cameraEngine.setVideoMode(
            active = mode == CameraMode.VIDEO,
            stabilizationEnabled = settings.value.videoStabilizationEnabled
        )
        if (mode != CameraMode.PRO) {
            // Reset manual overrides when leaving Pro mode
            _manualIso.value = null
            _manualShutterSpeed.value = null
            _manualFocusDistance.value = null
            _captureConfig.value = CaptureConfig(
                flashMode = _flashMode.value,
                zoomRatio = _zoomLevel.value,
                ev = _manualEv.value,
                hdrEnabled = _isHdrEnabled.value
            )
            cameraEngine.updatePreviewRequest(_captureConfig.value)
        }
        syncCapturePipelineOptions()
        val needsReconfigure = (prevMode == CameraMode.HIGHRES_50MP) != (mode == CameraMode.HIGHRES_50MP) ||
            (prevMode == CameraMode.VIDEO) != (mode == CameraMode.VIDEO) ||
            (prevMode == CameraMode.PORTRAIT) != (mode == CameraMode.PORTRAIT)
        if (needsReconfigure) {
            cameraEngine.reconfigureSession(
                previewAspectRatio = currentPreviewRatio(),
                targetStillSize = selectBestOutputSize()
            )
        }
    }

    fun onShutterClicked() {
        if (_currentMode.value == CameraMode.VIDEO) {
            if (_isRecording.value) stopVideoRecording() else startVideoRecording()
            return
        }

        val delaySec = _timerDelay.value.seconds
        if (delaySec > 0 && _captureState.value !is CaptureState.Timer) {
            timerJob?.cancel()
            timerJob = viewModelScope.launch {
                for (s in delaySec downTo 1) {
                    _captureState.value = CaptureState.Timer(s)
                    delay(1000L)
                }
                triggerStillCapture()
            }
        } else {
            triggerStillCapture()
        }
    }

    private fun triggerStillCapture() {
        val state = _captureState.value
        if (state == CaptureState.Capturing || state == CaptureState.Processing) return
        _captureState.value = CaptureState.Capturing
        _flashOverlayTrigger.value = System.currentTimeMillis()
        if (settings.value.shutterSoundEnabled) {
            soundPlayer.playShutterClick()
        }
        cameraEngine.capturePhoto(_captureConfig.value)
    }

    private fun handleCapturedPayload(payload: CameraEngine.CapturedFramePayload) {
        val capturedMode = _currentMode.value
        val isPortrait = capturedMode == CameraMode.PORTRAIT
        val isFront = cameraEngine.isCurrentCameraFront()
        val currentSettings = settings.value
        val result = payload.captureResult

        if (isPortrait) {
            _captureState.value = CaptureState.Idle
            _isProcessingPortrait.value = true
        } else {
            // Release shutter/UI immediately while NDK multi-frame fusion runs asynchronously
            _captureState.value = CaptureState.Idle
        }

        viewModelScope.launch(backgroundProcessingDispatcher) {
            try {
                val iso = result?.get(CaptureResult.SENSOR_SENSITIVITY) ?: _manualIso.value
                val expNs = result?.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: _manualShutterSpeed.value
                val focal = _currentCameraInfo.value?.focalLengths?.firstOrNull()
                val aperture = _currentCameraInfo.value?.apertures?.firstOrNull()

                val exifSummary = buildMap {
                    focal?.let { put("focal", "${(it * 5).toInt()}mm") }
                    aperture?.let { put("aperture", "f/$it") }
                    iso?.let { put("iso", "ISO$it") }
                    expNs?.let { ns ->
                        val sec = ns / 1_000_000_000.0
                        put("shutter", if (sec >= 1.0) "${sec}s" else "1/${(1.0 / sec).toInt()}s")
                    }
                }

                val processed = imageProcessor.processPhotoPayload(
                    primaryBitmap = payload.primaryBitmap,
                    extraBitmaps = payload.extraBitmaps,
                    imageData = payload.jpegBytes,
                    depthMap = payload.depthMap,
                    captureResult = result,
                    jpegOrientation = payload.jpegOrientation,
                    mode = capturedMode,
                    config = _captureConfig.value,
                    leicaLook = _selectedFilter.value,
                    hdrEnabled = _isHdrEnabled.value,
                    aiEnabled = _isAiEnabled.value,
                    aspectRatio = _aspectRatio.value,
                    isFrontCamera = isFront,
                    mirrorFront = currentSettings.frontMirrorEnabled,
                    colorProfile = currentSettings.colorProfile,
                    watermarkEnabled = _isWatermarkEnabled.value,
                    watermarkStyle = currentSettings.watermarkStyle,
                    watermarkCustomText = currentSettings.watermarkCustomText,
                    exifSummary = exifSummary
                )

                val fileName = "IMG_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}"
                val uri = mediaSaver.savePhoto(
                    bitmap = processed,
                    fileName = fileName,
                    quality = currentSettings.jpegQuality.coerceIn(98, 100),
                    outputFormat = currentSettings.imageFormat,
                    exifMetadata = ExifHelper.CaptureExif(
                        iso = iso,
                        exposureTimeNs = expNs,
                        focalLengthMm = focal,
                        aperture = aperture,
                        orientationDegrees = 0
                    )
                )
                if (uri != null) {
                    _lastCapturedUri.value = uri
                }
                processed.recycle()

                // Save optional DNG RAW if captured
                val rawImg = payload.rawImage
                val rawChars = payload.rawCharacteristics
                if (rawImg != null && rawChars != null && result != null) {
                    mediaSaver.saveRawDng(
                        rawImage = rawImg,
                        characteristics = rawChars,
                        captureResult = result,
                        fileName = fileName,
                        orientationDegrees = payload.jpegOrientation,
                        saveToPicturesRaw = settings.value.saveRawToPicturesRaw &&
                            FeatureFlags.isRawPicturesFolderSupported()
                    )
                } else {
                    rawImg?.close()
                }
            } catch (e: Exception) {
                Log.e(TAG, "Photo processing failed", e)
                payload.rawImage?.close()
                _captureState.value = CaptureState.Error("Processing failed: ${e.message}")
            } finally {
                if (isPortrait) {
                    _isProcessingPortrait.value = false
                } else {
                    _captureState.value = CaptureState.Idle
                }
            }
        }
    }

    fun startVideoRecording() {
        if (_isRecording.value) return
        val device = cameraEngine.getCameraDevice() ?: return
        val surface = cameraEngine.getPreviewSurface() ?: return
        val tempFile = File(getApplication<Application>().cacheDir, "VID_${System.currentTimeMillis()}.mp4")
        val currentSettings = settings.value
        val quality = _videoQuality.value

        // Guarantee preview SurfaceTexture buffer size matches the video aspect ratio
        // before tearing down the preview session so TextureView never stretches on record start.
        cameraEngine.ensurePreviewBufferSize(quality.width.toFloat() / quality.height.toFloat())

        // Cleanly tear down preview session before starting TEMPLATE_RECORD session
        cameraEngine.pauseSessionForVideo()

        // On Android 17+ (API 37+), keep all sibling/physical lenses open in the background
        // so multi-lens zoom transitions during video recording remain seamless.
        if (android.os.Build.VERSION.SDK_INT >= 37) {
            cameraEngine.openBackgroundLensesForVideo()
        }

        if (currentSettings.shutterSoundEnabled) {
            soundPlayer.playVideoStart()
        }
        val resolvedProfile = when {
            _logVideoEnabled.value && _isLogVideoSupported.value -> VideoProfile.LOG
            currentSettings.videoEncoder == com.hypercam.settings.VideoEncoderOption.AV1 &&
                _isAv1Supported.value -> VideoProfile.AV1
            else -> when (currentSettings.videoBitrate) {
                com.hypercam.settings.VideoBitrateOption.STOCK -> VideoProfile.STOCK
                com.hypercam.settings.VideoBitrateOption.HIGH -> VideoProfile.HIGH
                com.hypercam.settings.VideoBitrateOption.ULTRA -> VideoProfile.ULTRA
            }
        }
        videoRecorder.startRecording(
            cameraDevice = device,
            previewSurface = surface,
            outputFile = tempFile,
            quality = quality,
            encoderOption = currentSettings.videoEncoder,
            videoProfile = resolvedProfile,
            bitrateMultiplier = currentSettings.videoBitrate.multiplier,
            stabilizationEnabled = currentSettings.videoStabilizationEnabled,
            cameraInfo = _currentCameraInfo.value,
            captureConfig = _captureConfig.value,
            audioEnabled = currentSettings.recordAudioEnabled,
            orientationHint = cameraEngine.getJpegOrientation(),
            logVideoEnabled = _logVideoEnabled.value && _isLogVideoSupported.value,
            physicalCameraIds = if (FeatureFlags.isConcurrentLensWarmingSupported(
                    physicalCameraCount = cameraEngine.getPhysicalCameraIds().size
                )
            ) {
                cameraEngine.getPhysicalCameraIds()
            } else {
                emptySet()
            },
            onStarted = {
                _isRecording.value = true
                recordingTimerJob?.cancel()
                recordingTimerJob = viewModelScope.launch {
                    while (_isRecording.value) {
                        _recordingDurationMs.value = videoRecorder.getRecordingDuration()
                        delay(250L)
                    }
                }
            },
            onError = { msg ->
                _isRecording.value = false
                cameraEngine.closeBackgroundLenses()
                _captureState.value = CaptureState.Error(msg)
                cameraEngine.createCameraPreviewSession()
            }
        )
    }

    fun stopVideoRecording() {
        recordingTimerJob?.cancel()
        val recordedFile = videoRecorder.stopRecording()
        cameraEngine.closeBackgroundLenses()
        _isRecording.value = false
        _recordingDurationMs.value = 0L
        soundPlayer.playVideoStop()

        // Restart preview session after video session closes
        cameraEngine.createCameraPreviewSession()

        if (recordedFile != null && recordedFile.exists()) {
            viewModelScope.launch {
                val fileName = "VID_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}"
                val uri = mediaSaver.saveVideo(recordedFile, fileName)
                if (uri != null) {
                    _lastCapturedUri.value = uri
                }
            }
        }
    }

    private fun applyZoomRatio(clamped: Float) {
        _zoomLevel.value = clamped
        _captureConfig.value = _captureConfig.value.copy(zoomRatio = clamped)
        if (_isRecording.value) {
            videoRecorder.setZoom(clamped)
        } else {
            cameraEngine.setZoom(clamped)
        }
    }

    fun setZoom(zoom: Float, animate: Boolean = false) {
        val info = _currentCameraInfo.value
        val minZ = info?.minZoom ?: 1f
        val maxZ = info?.maxZoom ?: 1f
        val target = zoom.coerceIn(minZ, maxOf(minZ, maxZ))

        if (animate) {
            val startZoom = _zoomLevel.value
            if (kotlin.math.abs(target - startZoom) < 0.005f) {
                applyZoomRatio(target)
                return
            }
            zoomAnimJob?.cancel()
            val durationMs = ZoomMath.transitionDurationMs(startZoom, target)
            zoomAnimJob = viewModelScope.launch {
                val startNs = System.nanoTime()
                while (true) {
                    val elapsedMs = (System.nanoTime() - startNs) / 1_000_000f
                    val progress = (elapsedMs / durationMs).coerceIn(0f, 1f)
                    val interpolated = ZoomMath.interpolateLogZoom(startZoom, target, progress)
                        .coerceIn(minZ, maxOf(minZ, maxZ))
                    applyZoomRatio(interpolated)
                    if (progress >= 1f) break
                    delay(16L)
                }
            }
        } else {
            zoomAnimJob?.cancel()
            val nowNs = System.nanoTime()
            val dtSec = if (lastZoomUpdateNs == 0L) 0.016f else ((nowNs - lastZoomUpdateNs) / 1_000_000_000f)
            lastZoomUpdateNs = nowNs

            val curr = _zoomLevel.value
            val damped = if (kotlin.math.abs(target - curr) > 0.04f && dtSec < 0.08f) {
                ZoomMath.dampLogZoom(curr, target, dtSec).coerceIn(minZ, maxOf(minZ, maxZ))
            } else {
                target
            }
            applyZoomRatio(damped)
        }
    }

    fun toggleFlash() {
        val next = when (_flashMode.value) {
            FlashMode.OFF -> FlashMode.AUTO
            FlashMode.AUTO -> FlashMode.ON
            FlashMode.ON -> FlashMode.TORCH
            FlashMode.TORCH -> FlashMode.OFF
        }
        _flashMode.value = next
        _captureConfig.value = _captureConfig.value.copy(flashMode = next)
        cameraEngine.setFlash(next)
    }

    fun tapToFocus(normalizedX: Float, normalizedY: Float) {
        _captureState.value = CaptureState.Focusing
        cameraEngine.triggerAutofocus(normalizedX, normalizedY)
    }

    fun setManualIso(iso: Int?) {
        _manualIso.value = iso
        _captureConfig.value = _captureConfig.value.copy(iso = iso)
        cameraEngine.setManualExposure(iso, _manualShutterSpeed.value)
    }

    fun setManualShutterSpeed(ns: Long?) {
        _manualShutterSpeed.value = ns
        _captureConfig.value = _captureConfig.value.copy(shutterSpeed = ns)
        cameraEngine.setManualExposure(_manualIso.value, ns)
    }

    fun setManualEv(ev: Int) {
        _manualEv.value = ev
        _captureConfig.value = _captureConfig.value.copy(ev = ev)
        cameraEngine.setEV(ev)
    }

    fun setManualWhiteBalance(wb: WhiteBalancePreset) {
        _manualWb.value = wb
        _captureConfig.value = _captureConfig.value.copy(whiteBalance = wb)
        cameraEngine.setWhiteBalance(wb)
    }

    fun setManualFocus(distance: Float?) {
        _manualFocusDistance.value = distance
        _captureConfig.value = _captureConfig.value.copy(focusDistance = distance)
        cameraEngine.setManualFocus(distance)
    }

    fun toggleHdr() {
        val next = !_isHdrEnabled.value
        _isHdrEnabled.value = next
        _captureConfig.value = _captureConfig.value.copy(hdrEnabled = next)
        cameraEngine.setHdrEnabled(next)
    }

    fun toggleAi() {
        _isAiEnabled.value = !_isAiEnabled.value
    }

    fun cycleTimer() {
        val entries = TimerDelay.entries
        _timerDelay.value = entries[(entries.indexOf(_timerDelay.value) + 1) % entries.size]
    }

    fun cycleAspectRatio() {
        val entries = AspectRatio.entries
        _aspectRatio.value = entries[(entries.indexOf(_aspectRatio.value) + 1) % entries.size]
        cameraEngine.reconfigureSession(
            previewAspectRatio = currentPreviewRatio(),
            targetStillSize = selectBestOutputSize()
        )
    }

    fun cycleVideoQuality() {
        if (_isRecording.value) return
        val entries = VideoQuality.entries
        _videoQuality.value = entries[(entries.indexOf(_videoQuality.value) + 1) % entries.size]
    }

    fun cycleGrid() {
        val entries = GridType.entries
        _gridType.value = entries[(entries.indexOf(_gridType.value) + 1) % entries.size]
    }

    fun setFilter(look: ImageProcessor.LeicaLook) {
        _selectedFilter.value = look
    }

    fun toggleFocusPeaking() {
        _isFocusPeakingEnabled.value = !_isFocusPeakingEnabled.value
    }

    fun toggleWatermark() {
        _isWatermarkEnabled.value = !_isWatermarkEnabled.value
    }

    fun toggleLogVideo() {
        if (!_isLogVideoSupported.value) return
        val next = !_logVideoEnabled.value
        _logVideoEnabled.value = next
        _videoProfile.value = if (next) VideoProfile.LOG else VideoProfile.STOCK
        updateSettings { it.copy(logVideoEnabled = next) }
    }

    fun cycleVideoProfile() {
        val candidates = VideoProfile.entries.filter { profile ->
            when (profile) {
                VideoProfile.AV1 -> _isAv1Supported.value
                VideoProfile.LOG -> _isLogVideoSupported.value
                else -> true
            }
        }
        val next = candidates[(candidates.indexOf(_videoProfile.value) + 1) % candidates.size]
        _videoProfile.value = next
        if (next == VideoProfile.LOG && !_logVideoEnabled.value) {
            _logVideoEnabled.value = true
            updateSettings { it.copy(logVideoEnabled = true) }
        } else if (next != VideoProfile.LOG && _logVideoEnabled.value) {
            _logVideoEnabled.value = false
            updateSettings { it.copy(logVideoEnabled = false) }
        }
    }

    override fun onCleared() {
        super.onCleared()
        timerJob?.cancel()
        recordingTimerJob?.cancel()
        zoomAnimJob?.cancel()
        orientationListener.disable()
        videoRecorder.release()
        cameraEngine.closeCamera()
        soundPlayer.release()
    }
}
