package com.hypercam.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.*
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.Size
import android.view.Surface
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Core Camera2 API engine for HyperCam.
 *
 * Designed for maximum compatibility across modern Android HALs (Android 9–17+,
 * including Tensor G2, Snapdragon, Dimensity, and Exynos Camera2 HALs) while
 * exposing full manual controls (AE_MODE_OFF, SENSOR_SENSITIVITY,
 * SENSOR_EXPOSURE_TIME, CONTROL_AWB_MODE, LENS_FOCUS_DISTANCE, CONTROL_ZOOM_RATIO).
 */
class CameraEngine(private val context: Context) {

    companion object {
        private const val TAG = "CameraEngine"

        // Capture state machine
        private const val STATE_PREVIEW = 0
        private const val STATE_WAITING_LOCK = 1
        private const val STATE_WAITING_PRECAPTURE = 2
        private const val STATE_WAITING_NON_PRECAPTURE = 3
        private const val STATE_PICTURE_TAKEN = 4
    }

    private val cameraManager: CameraManager by lazy {
        context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    }

    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var previewRequestBuilder: CaptureRequest.Builder? = null
    private var imageReader: ImageReader? = null
    private var previewSurfaceTexture: SurfaceTexture? = null
    private var previewSurface: Surface? = null

    private var backgroundThread: HandlerThread? = null
    private var backgroundHandler: Handler? = null
    private val sessionExecutor = Executors.newSingleThreadExecutor()
    private val cameraOpenCloseLock = Semaphore(1)

    private var currentCameraId: String = ""
    private var sensorOrientation: Int = 0
    private var deviceOrientationDegrees: Int = 0
    private var targetPreviewAspectRatio: Float = 4f / 3f
    private var isVideoMode: Boolean = false
    private var videoStabilizationEnabled: Boolean = true
    private var characteristics: CameraCharacteristics? = null
    private val availableCameras = mutableListOf<CameraInfo>()

    private var currentConfig = CaptureConfig.AUTO
    private var captureState = STATE_PREVIEW
    private var pendingCaptureConfig: CaptureConfig? = null
    private var captureTimeoutRunnable: Runnable? = null

    private val _isCameraOpen = MutableStateFlow(false)
    val isCameraOpen: StateFlow<Boolean> = _isCameraOpen.asStateFlow()

    private val _previewSize = MutableStateFlow(Size(1920, 1440))
    val previewSize: StateFlow<Size> = _previewSize.asStateFlow()

    // Callbacks
    var onPreviewFrame: ((Image) -> Unit)? = null
    var onPhotoCaptured: ((ByteArray, Int, CaptureResult?) -> Unit)? = null
    var onError: ((String) -> Unit)? = null
    var onCameraOpened: ((CameraInfo) -> Unit)? = null
    var onCameraClosed: (() -> Unit)? = null
    var onFocusStateChanged: ((Boolean) -> Unit)? = null

    private var lastCaptureResult: TotalCaptureResult? = null

    /**
     * Enumerate all physical/logical cameras and start the background handler thread.
     */
    fun initialize() {
        startBackgroundThread()
        availableCameras.clear()
        try {
            for (id in cameraManager.cameraIdList) {
                val chars = cameraManager.getCameraCharacteristics(id)
                val info = CameraInfo.fromCharacteristics(id, chars)
                availableCameras.add(info)
                Log.i(
                    TAG,
                    "Camera $id: facing=${info.lensFacing}, level=${info.hardwareLevel}, " +
                        "manual=${info.isManualSupported}, iso=${info.isoRange}, " +
                        "exp=${info.exposureRange}, maxZoom=${info.maxZoom}"
                )
            }
            if (currentCameraId.isEmpty() && availableCameras.isNotEmpty()) {
                currentCameraId = availableCameras.firstOrNull { it.isBackCamera }?.cameraId
                    ?: availableCameras.first().cameraId
            }
        } catch (e: CameraAccessException) {
            Log.e(TAG, "Failed to enumerate cameras", e)
            onError?.invoke("Camera enumeration failed: ${e.message}")
        }
    }

    fun getAvailableCameras(): List<CameraInfo> = availableCameras.toList()

    fun getCurrentCameraInfo(): CameraInfo? =
        availableCameras.firstOrNull { it.cameraId == currentCameraId }

    fun getCurrentCameraId(): String = currentCameraId

    fun getCameraDevice(): CameraDevice? = cameraDevice

    fun getSensorOrientation(): Int = sensorOrientation

    fun setDeviceOrientation(degrees: Int) {
        deviceOrientationDegrees = degrees
    }

    fun getJpegOrientation(): Int {
        val info = getCurrentCameraInfo()
        val isFront = info?.isFrontCamera == true
        return if (isFront) {
            (sensorOrientation - deviceOrientationDegrees + 360) % 360
        } else {
            (sensorOrientation + deviceOrientationDegrees) % 360
        }
    }

    fun isCurrentCameraFront(): Boolean = getCurrentCameraInfo()?.isFrontCamera == true

    fun setVideoMode(active: Boolean, stabilizationEnabled: Boolean = true) {
        isVideoMode = active
        videoStabilizationEnabled = stabilizationEnabled
    }

    fun pauseSessionForVideo() {
        try {
            captureSession?.stopRepeating()
            captureSession?.close()
        } catch (e: Exception) {
            Log.w(TAG, "Error closing preview session for video", e)
        } finally {
            captureSession = null
        }
    }

    fun getPreviewSurface(): Surface? = previewSurface

    fun getSupportedOutputSizes(format: Int = ImageFormat.JPEG): List<Size> {
        val map = characteristics?.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val std = map?.getOutputSizes(format)?.toList() ?: emptyList()
        val hiRes = map?.getHighResolutionOutputSizes(format)?.toList() ?: emptyList()
        return (std + hiRes).distinct()
    }

    fun choosePreviewSize(targetRatio: Float, maxWidth: Int = 1920): Size {
        val map = characteristics?.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val sizes = map?.getOutputSizes(SurfaceTexture::class.java)?.toList().orEmpty()
        if (sizes.isEmpty()) return Size(1920, 1440)

        val bounded = sizes.filter { it.width <= maxWidth && it.height <= maxWidth }.ifEmpty { sizes }
        val exactMatch = bounded.filter {
            val r = it.width.toFloat() / it.height.toFloat()
            abs(r - targetRatio) < 0.03f
        }
        val chosen = if (exactMatch.isNotEmpty()) {
            exactMatch.maxByOrNull { it.width.toLong() * it.height.toLong() }!!
        } else {
            bounded.minByOrNull {
                val r = it.width.toFloat() / it.height.toFloat()
                abs(r - targetRatio)
            } ?: bounded.first()
        }
        _previewSize.value = chosen
        previewSurfaceTexture?.setDefaultBufferSize(chosen.width, chosen.height)
        return chosen
    }

    /**
     * Open the specified camera (or default back camera) and bind preview to [surfaceTexture].
     */
    @SuppressLint("MissingPermission")
    fun openCamera(
        cameraId: String = currentCameraId,
        surfaceTexture: SurfaceTexture,
        targetSize: Size? = null,
        previewAspectRatio: Float = 4f / 3f
    ) {
        if (cameraId.isEmpty() && availableCameras.isNotEmpty()) {
            currentCameraId = availableCameras.first().cameraId
        } else if (cameraId.isNotEmpty()) {
            currentCameraId = cameraId
        }
        if (currentCameraId.isEmpty()) {
            onError?.invoke("No camera available on device")
            return
        }

        startBackgroundThread()
        targetPreviewAspectRatio = previewAspectRatio
        if (previewSurfaceTexture !== surfaceTexture) {
            previewSurface?.release()
            previewSurfaceTexture = surfaceTexture
            previewSurface = Surface(surfaceTexture)
        }

        try {
            if (!cameraOpenCloseLock.tryAcquire(2500, TimeUnit.MILLISECONDS)) {
                Log.w(TAG, "Timed out waiting to lock camera opening")
                return
            }

            characteristics = cameraManager.getCameraCharacteristics(currentCameraId)
            sensorOrientation = characteristics?.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90

            choosePreviewSize(previewAspectRatio)
            setupImageReader(targetSize)

            cameraManager.openCamera(currentCameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    cameraOpenCloseLock.release()
                    cameraDevice = camera
                    _isCameraOpen.value = true
                    getCurrentCameraInfo()?.let { onCameraOpened?.invoke(it) }
                    createCameraPreviewSession()
                }

                override fun onDisconnected(camera: CameraDevice) {
                    cameraOpenCloseLock.release()
                    camera.close()
                    cameraDevice = null
                    _isCameraOpen.value = false
                    onCameraClosed?.invoke()
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    cameraOpenCloseLock.release()
                    camera.close()
                    cameraDevice = null
                    _isCameraOpen.value = false
                    val msg = when (error) {
                        ERROR_CAMERA_IN_USE -> "Camera in use"
                        ERROR_MAX_CAMERAS_IN_USE -> "Max cameras in use"
                        ERROR_CAMERA_DISABLED -> "Camera disabled by policy"
                        ERROR_CAMERA_DEVICE -> "Fatal camera device error"
                        ERROR_CAMERA_SERVICE -> "Fatal camera service error"
                        else -> "Unknown camera error ($error)"
                    }
                    Log.e(TAG, "CameraDevice error: $msg")
                    onError?.invoke(msg)
                }
            }, backgroundHandler)
        } catch (e: CameraAccessException) {
            cameraOpenCloseLock.release()
            Log.e(TAG, "Cannot open camera $currentCameraId", e)
            onError?.invoke("Cannot open camera: ${e.message}")
        } catch (e: InterruptedException) {
            Log.e(TAG, "Interrupted while opening camera", e)
        } catch (e: SecurityException) {
            cameraOpenCloseLock.release()
            Log.e(TAG, "Camera permission missing", e)
            onError?.invoke("Camera permission required")
        }
    }

    private fun setupImageReader(requestedSize: Size?) {
        imageReader?.close()
        val sizes = getSupportedOutputSizes(ImageFormat.JPEG)
        val chosen = requestedSize?.takeIf { sizes.contains(it) }
            ?: sizes.maxByOrNull { it.width.toLong() * it.height.toLong() }
            ?: Size(4032, 3024)

        imageReader = ImageReader.newInstance(chosen.width, chosen.height, ImageFormat.JPEG, 3).apply {
            setOnImageAvailableListener({ reader ->
                val image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
                try {
                    val buffer = image.planes[0].buffer
                    val bytes = ByteArray(buffer.remaining())
                    buffer.get(bytes)
                    onPhotoCaptured?.invoke(bytes, sensorOrientation, lastCaptureResult)
                } catch (e: Exception) {
                    Log.e(TAG, "Error reading captured image", e)
                } finally {
                    image.close()
                }
            }, backgroundHandler)
        }
    }

    /**
     * Close active session and camera device safely.
     */
    fun closeCamera() {
        try {
            cameraOpenCloseLock.acquire()
            captureSession?.close()
            captureSession = null
            cameraDevice?.close()
            cameraDevice = null
            imageReader?.close()
            imageReader = null
            _isCameraOpen.value = false
            onCameraClosed?.invoke()
        } catch (e: InterruptedException) {
            Log.e(TAG, "Interrupted while closing camera", e)
        } finally {
            cameraOpenCloseLock.release()
            stopBackgroundThread()
        }
    }

    /**
     * Switch between front and rear primary cameras.
     */
    fun switchCamera(targetSize: Size? = null, previewAspectRatio: Float = targetPreviewAspectRatio) {
        val st = previewSurfaceTexture ?: return
        val current = getCurrentCameraInfo()
        val targetFacing = if (current?.isBackCamera == true) {
            CameraCharacteristics.LENS_FACING_FRONT
        } else {
            CameraCharacteristics.LENS_FACING_BACK
        }
        val nextCam = availableCameras.firstOrNull { it.lensFacing == targetFacing } ?: return
        closeCamera()
        openCamera(nextCam.cameraId, st, targetSize, previewAspectRatio)
    }

    fun reconfigureSession(previewAspectRatio: Float, targetStillSize: Size? = null) {
        targetPreviewAspectRatio = previewAspectRatio
        if (cameraDevice == null) return
        try {
            captureSession?.close()
            captureSession = null
        } catch (e: Exception) {
            Log.w(TAG, "Error closing session for reconfigure", e)
        }
        choosePreviewSize(previewAspectRatio)
        setupImageReader(targetStillSize)
        createCameraPreviewSession()
    }

    /**
     * Create the Camera2 capture session for preview + still capture.
     */
    fun createCameraPreviewSession() {
        val device = cameraDevice ?: return
        val surface = previewSurface ?: return
        val readerSurface = imageReader?.surface ?: return

        try {
            previewRequestBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(surface)
            }

            val stateCallback = object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    if (cameraDevice == null) return
                    captureSession = session
                    startPreview()
                }

                override fun onConfigureFailed(session: CameraCaptureSession) {
                    Log.e(TAG, "CaptureSession configuration failed")
                    onError?.invoke("Failed to configure camera preview")
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val outputs = listOf(
                    OutputConfiguration(surface),
                    OutputConfiguration(readerSurface)
                )
                val sessionConfig = SessionConfiguration(
                    SessionConfiguration.SESSION_REGULAR,
                    outputs,
                    sessionExecutor,
                    stateCallback
                )
                device.createCaptureSession(sessionConfig)
            } else {
                @Suppress("DEPRECATION")
                device.createCaptureSession(listOf(surface, readerSurface), stateCallback, backgroundHandler)
            }
        } catch (e: CameraAccessException) {
            Log.e(TAG, "Failed to create preview session", e)
            onError?.invoke("Preview session error: ${e.message}")
        }
    }

    /**
     * Start or restart the repeating preview request with [currentConfig].
     */
    fun startPreview() {
        val session = captureSession ?: return
        val builder = previewRequestBuilder ?: return
        try {
            applyConfigToBuilder(builder, currentConfig)
            captureState = STATE_PREVIEW
            session.setRepeatingRequest(builder.build(), captureCallback, backgroundHandler)
        } catch (e: CameraAccessException) {
            Log.e(TAG, "Failed to start preview", e)
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Session closed before startPreview", e)
        }
    }

    /**
     * Update live preview parameters (ISO, Shutter, EV, WB, Focus, Zoom, Flash).
     */
    fun updatePreviewRequest(config: CaptureConfig) {
        currentConfig = config
        startPreview()
    }

    fun setZoom(zoomRatio: Float) {
        val info = getCurrentCameraInfo()
        val minZ = info?.minZoom ?: 1f
        val maxZ = info?.maxZoom ?: 1f
        val clamped = zoomRatio.coerceIn(minZ, max(minZ, maxZ))
        currentConfig = currentConfig.copy(zoomRatio = clamped)
        startPreview()
    }

    fun setHdrEnabled(enabled: Boolean) {
        currentConfig = currentConfig.copy(hdrEnabled = enabled)
        startPreview()
    }

    fun setFlash(mode: FlashMode) {
        currentConfig = currentConfig.copy(flashMode = mode)
        startPreview()
    }

    fun setManualExposure(iso: Int?, shutterSpeedNs: Long?) {
        currentConfig = currentConfig.copy(
            iso = iso,
            shutterSpeed = shutterSpeedNs,
            aeMode = if (iso != null || shutterSpeedNs != null) {
                CameraMetadata.CONTROL_AE_MODE_OFF
            } else null
        )
        startPreview()
    }

    fun setManualFocus(distance: Float?) {
        currentConfig = currentConfig.copy(
            focusDistance = distance,
            afMode = if (distance != null) CameraMetadata.CONTROL_AF_MODE_OFF else null
        )
        startPreview()
    }

    fun setWhiteBalance(preset: WhiteBalancePreset) {
        currentConfig = currentConfig.copy(whiteBalance = preset)
        startPreview()
    }

    fun setEV(value: Int) {
        val range = characteristics?.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
        val clamped = if (range != null) value.coerceIn(range.lower, range.upper) else value
        currentConfig = currentConfig.copy(ev = clamped)
        startPreview()
    }

    fun lockAE() {
        val builder = previewRequestBuilder ?: return
        val session = captureSession ?: return
        try {
            builder.set(CaptureRequest.CONTROL_AE_LOCK, true)
            session.setRepeatingRequest(builder.build(), captureCallback, backgroundHandler)
        } catch (e: Exception) {
            Log.e(TAG, "lockAE failed", e)
        }
    }

    fun unlockAE() {
        val builder = previewRequestBuilder ?: return
        val session = captureSession ?: return
        try {
            builder.set(CaptureRequest.CONTROL_AE_LOCK, false)
            session.setRepeatingRequest(builder.build(), captureCallback, backgroundHandler)
        } catch (e: Exception) {
            Log.e(TAG, "unlockAE failed", e)
        }
    }

    /**
     * Trigger tap-to-focus / tap-to-meter at normalized view coordinates [x], [y] in [0f, 1f].
     */
    fun triggerAutofocus(x: Float, y: Float) {
        val builder = previewRequestBuilder ?: return
        val session = captureSession ?: return
        val sensorRect = characteristics?.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return

        try {
            var nx = x.coerceIn(0f, 1f)
            var ny = y.coerceIn(0f, 1f)
            if (getCurrentCameraInfo()?.isFrontCamera == true) {
                nx = 1f - nx
            }

            // Transform normalized display coordinates into sensor active-array coordinates
            val (sx, sy) = when (sensorOrientation) {
                90 -> ny to (1f - nx)
                180 -> (1f - nx) to (1f - ny)
                270 -> (1f - ny) to nx
                else -> nx to ny
            }

            val centerX = (sx * sensorRect.width()).roundToInt()
            val centerY = (sy * sensorRect.height()).roundToInt()
            val halfSize = min(sensorRect.width(), sensorRect.height()) / 10

            val focusRect = Rect(
                max(0, centerX - halfSize),
                max(0, centerY - halfSize),
                min(sensorRect.width(), centerX + halfSize),
                min(sensorRect.height(), centerY + halfSize)
            )

            val meteringRect = MeteringRectangle(focusRect, MeteringRectangle.METERING_WEIGHT_MAX - 1)
            val maxAfRegions = characteristics?.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0
            val maxAeRegions = characteristics?.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0

            if (maxAfRegions > 0) {
                builder.set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(meteringRect))
            }
            if (maxAeRegions > 0) {
                builder.set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(meteringRect))
            }

            builder.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_AUTO)
            builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_START)
            session.capture(builder.build(), captureCallback, backgroundHandler)

            builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_IDLE)
            session.setRepeatingRequest(builder.build(), captureCallback, backgroundHandler)
        } catch (e: Exception) {
            Log.e(TAG, "triggerAutofocus failed", e)
        }
    }

    /**
     * Capture a still photo using [config]. Runs AF lock + AE precapture when in Auto mode,
     * or captures directly when manual exposure is active.
     */
    fun capturePhoto(config: CaptureConfig = currentConfig) {
        if (captureState != STATE_PREVIEW) {
            Log.w(TAG, "Capture already in progress (state=$captureState)")
            return
        }
        pendingCaptureConfig = config
        val session = captureSession ?: return
        val builder = previewRequestBuilder ?: return

        if (config.isManualExposure) {
            captureState = STATE_PICTURE_TAKEN
            captureStillPicture(config)
            return
        }

        try {
            builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_START)
            captureState = STATE_WAITING_LOCK
            captureTimeoutRunnable?.let { backgroundHandler?.removeCallbacks(it) }
            val timeout = Runnable {
                if (captureState == STATE_WAITING_LOCK ||
                    captureState == STATE_WAITING_PRECAPTURE ||
                    captureState == STATE_WAITING_NON_PRECAPTURE
                ) {
                    Log.w(TAG, "AF/AE lock timeout, capturing immediately")
                    captureState = STATE_PICTURE_TAKEN
                    captureStillPicture(pendingCaptureConfig ?: currentConfig)
                }
            }
            captureTimeoutRunnable = timeout
            backgroundHandler?.postDelayed(timeout, 1200L)
            session.capture(builder.build(), captureCallback, backgroundHandler)
        } catch (e: CameraAccessException) {
            Log.e(TAG, "capturePhoto failed, falling back to direct capture", e)
            captureStillPicture(config)
        }
    }

    private fun runPrecaptureSequence() {
        val session = captureSession ?: return
        val builder = previewRequestBuilder ?: return
        try {
            builder.set(
                CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER,
                CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER_START
            )
            captureState = STATE_WAITING_PRECAPTURE
            session.capture(builder.build(), captureCallback, backgroundHandler)
        } catch (e: CameraAccessException) {
            Log.e(TAG, "runPrecaptureSequence failed", e)
            captureStillPicture(pendingCaptureConfig ?: currentConfig)
        }
    }

    private fun captureStillPicture(config: CaptureConfig) {
        captureTimeoutRunnable?.let { backgroundHandler?.removeCallbacks(it) }
        captureTimeoutRunnable = null
        val device = cameraDevice ?: return
        val session = captureSession ?: return
        val readerSurface = imageReader?.surface ?: return

        try {
            val captureBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                addTarget(readerSurface)
                applyConfigToBuilder(this, config, isStillCapture = true)
                set(CaptureRequest.JPEG_QUALITY, 98.toByte())
                set(CaptureRequest.JPEG_ORIENTATION, getJpegOrientation())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    set(CaptureRequest.CONTROL_ENABLE_ZSL, true)
                }
            }

            session.stopRepeating()
            session.capture(captureBuilder.build(), object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(
                    session: CameraCaptureSession,
                    request: CaptureRequest,
                    result: TotalCaptureResult
                ) {
                    lastCaptureResult = result
                    unlockFocus()
                }

                override fun onCaptureFailed(
                    session: CameraCaptureSession,
                    request: CaptureRequest,
                    failure: CaptureFailure
                ) {
                    Log.e(TAG, "Still capture failed: ${failure.reason}")
                    onError?.invoke("Capture failed (reason ${failure.reason})")
                    unlockFocus()
                }
            }, backgroundHandler)
        } catch (e: CameraAccessException) {
            Log.e(TAG, "captureStillPicture failed", e)
            onError?.invoke("Capture failed: ${e.message}")
        }
    }

    private fun unlockFocus() {
        val session = captureSession ?: return
        val builder = previewRequestBuilder ?: return
        try {
            builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_CANCEL)
            session.capture(builder.build(), captureCallback, backgroundHandler)
            captureState = STATE_PREVIEW
            builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_IDLE)
            applyConfigToBuilder(builder, currentConfig)
            session.setRepeatingRequest(builder.build(), captureCallback, backgroundHandler)
        } catch (e: Exception) {
            Log.w(TAG, "unlockFocus error", e)
        }
    }

    /**
     * Apply [CaptureConfig] parameters cleanly to any [CaptureRequest.Builder].
     * Supports both legacy HALs and Android 11+ CONTROL_ZOOM_RATIO.
     */
    fun applyConfigToBuilder(
        builder: CaptureRequest.Builder,
        config: CaptureConfig,
        isStillCapture: Boolean = false
    ) {
        val info = getCurrentCameraInfo()

        // Control mode + HDR Scene Mode when supported
        if (config.hdrEnabled && info?.supportsHdrScene == true && !config.isManualExposure) {
            builder.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_USE_SCENE_MODE)
            builder.set(CaptureRequest.CONTROL_SCENE_MODE, CameraMetadata.CONTROL_SCENE_MODE_HDR)
        } else {
            builder.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
        }

        // AE & Manual Exposure
        if (config.isManualExposure) {
            builder.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
            val iso = (config.iso ?: 200).let {
                if (info != null) it.coerceIn(info.isoRange.lower, info.isoRange.upper) else it
            }
            val exp = (config.shutterSpeed ?: 10_000_000L).let {
                if (info != null) it.coerceIn(info.exposureRange.lower, info.exposureRange.upper) else it
            }
            builder.set(CaptureRequest.SENSOR_SENSITIVITY, iso)
            builder.set(CaptureRequest.SENSOR_EXPOSURE_TIME, exp)
        } else {
            builder.set(CaptureRequest.CONTROL_AE_MODE, config.resolvedAeMode)
            builder.set(CaptureRequest.FLASH_MODE, config.flashMode.camera2FlashMode)
            val evRange = info?.aeCompensationRange
            val clampedEv = if (evRange != null) config.ev.coerceIn(evRange.lower, evRange.upper) else config.ev
            builder.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, clampedEv)
        }

        // AF & Manual Focus
        if (config.isManualFocus) {
            builder.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
            val minFocusDist = info?.minFocusDistance ?: 10f
            val clampedDist = (config.focusDistance ?: 0f).coerceIn(0f, max(0.1f, minFocusDist))
            builder.set(CaptureRequest.LENS_FOCUS_DISTANCE, clampedDist)
        } else {
            builder.set(CaptureRequest.CONTROL_AF_MODE, config.resolvedAfMode)
        }

        // White Balance
        builder.set(CaptureRequest.CONTROL_AWB_MODE, config.whiteBalance.camera2AwbMode)

        // Optical & Video Stabilization
        if (info?.hasOpticalStabilization == true) {
            builder.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON)
        }
        if (isVideoMode && videoStabilizationEnabled && info?.hasVideoStabilization == true) {
            builder.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON)
        }

        // Pipeline quality (High quality for still capture, Fast for smooth 60fps preview)
        if (isStillCapture) {
            builder.set(CaptureRequest.EDGE_MODE, CameraMetadata.EDGE_MODE_HIGH_QUALITY)
            builder.set(CaptureRequest.NOISE_REDUCTION_MODE, CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY)
            builder.set(CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE, CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_HIGH_QUALITY)
            builder.set(CaptureRequest.TONEMAP_MODE, CameraMetadata.TONEMAP_MODE_HIGH_QUALITY)
            builder.set(CaptureRequest.SHADING_MODE, CameraMetadata.SHADING_MODE_HIGH_QUALITY)
        } else {
            builder.set(CaptureRequest.EDGE_MODE, CameraMetadata.EDGE_MODE_FAST)
            builder.set(CaptureRequest.NOISE_REDUCTION_MODE, CameraMetadata.NOISE_REDUCTION_MODE_FAST)
        }

        // Zoom (supports 0.5x ultrawide up to 30x on Pixel 7 Pro via CONTROL_ZOOM_RATIO)
        val minZoom = info?.minZoom ?: 1f
        val maxZoom = info?.maxZoom ?: 1f
        val zoom = config.zoomRatio.coerceIn(minZoom, max(minZoom, maxZoom))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.set(CaptureRequest.CONTROL_ZOOM_RATIO, zoom)
        } else {
            val activeArray = characteristics?.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
            if (activeArray != null && zoom > 1.0f) {
                val cropW = (activeArray.width() / zoom).roundToInt()
                val cropH = (activeArray.height() / zoom).roundToInt()
                val cropX = (activeArray.width() - cropW) / 2
                val cropY = (activeArray.height() - cropH) / 2
                builder.set(
                    CaptureRequest.SCALER_CROP_REGION,
                    Rect(cropX, cropY, cropX + cropW, cropY + cropH)
                )
            } else if (activeArray != null) {
                builder.set(CaptureRequest.SCALER_CROP_REGION, activeArray)
            }
        }
    }

    private val captureCallback = object : CameraCaptureSession.CaptureCallback() {
        private fun process(result: CaptureResult) {
            when (captureState) {
                STATE_PREVIEW -> {
                    val afState = result.get(CaptureResult.CONTROL_AF_STATE)
                    if (afState == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED ||
                        afState == CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED
                    ) {
                        onFocusStateChanged?.invoke(true)
                    } else if (afState == CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED) {
                        onFocusStateChanged?.invoke(false)
                    }
                }
                STATE_WAITING_LOCK -> {
                    val afState = result.get(CaptureResult.CONTROL_AF_STATE)
                    if (afState == null ||
                        afState == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED ||
                        afState == CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED ||
                        afState == CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED ||
                        afState == CaptureResult.CONTROL_AF_STATE_INACTIVE
                    ) {
                        val aeState = result.get(CaptureResult.CONTROL_AE_STATE)
                        if (aeState == null || aeState == CaptureResult.CONTROL_AE_STATE_CONVERGED) {
                            captureState = STATE_PICTURE_TAKEN
                            captureStillPicture(pendingCaptureConfig ?: currentConfig)
                        } else {
                            runPrecaptureSequence()
                        }
                    }
                }
                STATE_WAITING_PRECAPTURE -> {
                    val aeState = result.get(CaptureResult.CONTROL_AE_STATE)
                    if (aeState == null ||
                        aeState == CaptureResult.CONTROL_AE_STATE_PRECAPTURE ||
                        aeState == CaptureRequest.CONTROL_AE_STATE_FLASH_REQUIRED
                    ) {
                        captureState = STATE_WAITING_NON_PRECAPTURE
                    }
                }
                STATE_WAITING_NON_PRECAPTURE -> {
                    val aeState = result.get(CaptureResult.CONTROL_AE_STATE)
                    if (aeState == null || aeState != CaptureResult.CONTROL_AE_STATE_PRECAPTURE) {
                        captureState = STATE_PICTURE_TAKEN
                        captureStillPicture(pendingCaptureConfig ?: currentConfig)
                    }
                }
            }
        }

        override fun onCaptureProgressed(
            session: CameraCaptureSession,
            request: CaptureRequest,
            partialResult: CaptureResult
        ) {
            process(partialResult)
        }

        override fun onCaptureCompleted(
            session: CameraCaptureSession,
            request: CaptureRequest,
            result: TotalCaptureResult
        ) {
            process(result)
        }
    }

    private fun startBackgroundThread() {
        if (backgroundThread == null) {
            backgroundThread = HandlerThread("HyperCamCameraThread").apply { start() }
            backgroundHandler = Handler(backgroundThread!!.looper)
        }
    }

    private fun stopBackgroundThread() {
        backgroundThread?.quitSafely()
        try {
            backgroundThread?.join(1000)
        } catch (e: InterruptedException) {
            Log.w(TAG, "Background thread join interrupted", e)
        } finally {
            backgroundThread = null
            backgroundHandler = null
        }
    }
}
