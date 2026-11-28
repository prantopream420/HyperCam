package com.hypercam.camera

import android.content.Context
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Surface
import com.hypercam.settings.VideoEncoderOption
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.max

/**
 * Video recording manager backed by [MediaRecorder] and Camera2 TEMPLATE_RECORD.
 */
class VideoRecorder(private val context: Context) {

    companion object {
        private const val TAG = "VideoRecorder"
    }

    private var mediaRecorder: MediaRecorder? = null
    private var recordSession: CameraCaptureSession? = null
    private var activeRecordBuilder: CaptureRequest.Builder? = null
    private var activeCameraInfo: CameraInfo? = null
    private var activeCharacteristics: android.hardware.camera2.CameraCharacteristics? = null
    private var outputFile: File? = null
    private var isRecordingState = false
    private var isPausedState = false
    private var startTimeMs = 0L
    private var accumulatedDurationMs = 0L
    private val sessionExecutor = Executors.newSingleThreadExecutor()

    fun setupMediaRecorder(
        outputFile: File,
        quality: VideoQuality = VideoQuality.FHD_1080_30,
        encoderOption: VideoEncoderOption = VideoEncoderOption.HEVC,
        cameraInfo: CameraInfo? = null,
        audioEnabled: Boolean = true,
        orientationHint: Int = 90
    ): Pair<MediaRecorder, Int> {
        release()
        this.outputFile = outputFile

        val supportedSizes = cameraInfo?.supportedVideoSizes.orEmpty()
        val chosenSize: Size = if (supportedSizes.isEmpty() || supportedSizes.contains(quality.size)) {
            quality.size
        } else {
            supportedSizes
                .filter { it.width <= quality.width && it.height <= quality.height }
                .maxByOrNull { it.width.toLong() * it.height.toLong() }
                ?: supportedSizes.maxByOrNull { it.width.toLong() * it.height.toLong() }
                ?: Size(1920, 1080)
        }

        fun prepareWith(size: Size, fps: Int, useHevc: Boolean): MediaRecorder {
            val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            val bitRate = when {
                size.width >= 3840 && fps >= 60 -> 80_000_000
                size.width >= 3840 -> 55_000_000
                size.width >= 1920 && fps >= 60 -> 32_000_000
                size.width >= 1920 -> 20_000_000
                else -> 10_000_000
            }
            recorder.apply {
                if (audioEnabled) {
                    setAudioSource(MediaRecorder.AudioSource.CAMCORDER)
                }
                setVideoSource(MediaRecorder.VideoSource.SURFACE)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setOutputFile(outputFile.absolutePath)
                setVideoEncodingBitRate(bitRate)
                setVideoFrameRate(fps)
                setVideoSize(size.width, size.height)
                setVideoEncoder(
                    if (useHevc) MediaRecorder.VideoEncoder.HEVC
                    else MediaRecorder.VideoEncoder.H264
                )
                if (audioEnabled) {
                    setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                    setAudioEncodingBitRate(256_000)
                    setAudioSamplingRate(48_000)
                }
                setOrientationHint(orientationHint)
                prepare()
            }
            return recorder
        }

        val wantHevc = encoderOption == VideoEncoderOption.HEVC
        val (recorder, actualFps) = try {
            prepareWith(chosenSize, quality.fps, wantHevc) to quality.fps
        } catch (e: Exception) {
            Log.w(TAG, "Primary video profile (${chosenSize} @ ${quality.fps}fps) failed, falling back to 30fps H264", e)
            val fallbackSize = if (chosenSize.width > 1920 && quality.fps > 30) chosenSize else Size(1920, 1080)
            prepareWith(fallbackSize, 30, false) to 30
        }

        mediaRecorder = recorder
        return recorder to actualFps
    }

    fun startRecording(
        cameraDevice: CameraDevice,
        previewSurface: Surface,
        outputFile: File,
        quality: VideoQuality = VideoQuality.FHD_1080_30,
        encoderOption: VideoEncoderOption = VideoEncoderOption.HEVC,
        stabilizationEnabled: Boolean = true,
        cameraInfo: CameraInfo? = null,
        captureConfig: CaptureConfig = CaptureConfig.AUTO,
        audioEnabled: Boolean = true,
        orientationHint: Int = 90,
        onStarted: (() -> Unit)? = null,
        onError: ((String) -> Unit)? = null
    ) {
        try {
            val (recorder, fps) = setupMediaRecorder(
                outputFile = outputFile,
                quality = quality,
                encoderOption = encoderOption,
                cameraInfo = cameraInfo,
                audioEnabled = audioEnabled,
                orientationHint = orientationHint
            )
            val recorderSurface = recorder.surface

            val recordBuilder = cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                addTarget(previewSurface)
                addTarget(recorderSurface)
                set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
                set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(if (fps >= 60) 60 else 30, fps))

                if (captureConfig.flashMode == FlashMode.TORCH) {
                    set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_TORCH)
                }
                set(CaptureRequest.CONTROL_AWB_MODE, captureConfig.whiteBalance.camera2AwbMode)
                set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, captureConfig.ev)

                if (stabilizationEnabled && cameraInfo?.hasVideoStabilization == true) {
                    set(
                        CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                        CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON
                    )
                }
                if (stabilizationEnabled && cameraInfo?.hasOpticalStabilization == true) {
                    set(
                        CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                        CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON
                    )
                }

                val minZ = cameraInfo?.minZoom ?: 1f
                val maxZ = cameraInfo?.maxZoom ?: 1f
                val zoom = captureConfig.zoomRatio.coerceIn(minZ, max(minZ, maxZ))
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    set(CaptureRequest.CONTROL_ZOOM_RATIO, zoom)
                }
            }
            activeRecordBuilder = recordBuilder
            activeCameraInfo = cameraInfo

            val callback = object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    recordSession = session
                    try {
                        session.setRepeatingRequest(
                            recordBuilder.build(),
                            null,
                            Handler(Looper.getMainLooper())
                        )
                        recorder.start()
                        isRecordingState = true
                        isPausedState = false
                        startTimeMs = System.currentTimeMillis()
                        accumulatedDurationMs = 0L
                        onStarted?.invoke()
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to start MediaRecorder", e)
                        onError?.invoke("Recording failed: ${e.message}")
                        release()
                    }
                }

                override fun onConfigureFailed(session: CameraCaptureSession) {
                    Log.e(TAG, "Video session configuration failed")
                    onError?.invoke("Failed to configure video session")
                    release()
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val outputs = listOf(
                    OutputConfiguration(previewSurface),
                    OutputConfiguration(recorderSurface)
                )
                cameraDevice.createCaptureSession(
                    SessionConfiguration(
                        SessionConfiguration.SESSION_REGULAR,
                        outputs,
                        sessionExecutor,
                        callback
                    )
                )
            } else {
                @Suppress("DEPRECATION")
                cameraDevice.createCaptureSession(
                    listOf(previewSurface, recorderSurface),
                    callback,
                    Handler(Looper.getMainLooper())
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "startRecording error", e)
            onError?.invoke("Start recording error: ${e.message}")
            release()
        }
    }

    fun stopRecording(): File? {
        if (!isRecordingState) return null
        val file = outputFile
        try {
            recordSession?.stopRepeating()
            recordSession?.close()
            recordSession = null
            mediaRecorder?.stop()
        } catch (e: Exception) {
            Log.e(TAG, "Error stopping MediaRecorder", e)
        } finally {
            isRecordingState = false
            isPausedState = false
            release()
        }
        return file
    }

    fun pauseRecording() {
        if (isRecordingState && !isPausedState && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                mediaRecorder?.pause()
                accumulatedDurationMs += System.currentTimeMillis() - startTimeMs
                isPausedState = true
            } catch (e: Exception) {
                Log.e(TAG, "pauseRecording failed", e)
            }
        }
    }

    fun resumeRecording() {
        if (isRecordingState && isPausedState && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                mediaRecorder?.resume()
                startTimeMs = System.currentTimeMillis()
                isPausedState = false
            } catch (e: Exception) {
                Log.e(TAG, "resumeRecording failed", e)
            }
        }
    }

    fun setZoom(zoomRatio: Float) {
        if (!isRecordingState) return
        val session = recordSession ?: return
        val builder = activeRecordBuilder ?: return
        val minZ = activeCameraInfo?.minZoom ?: 1f
        val maxZ = activeCameraInfo?.maxZoom ?: 1f
        val clamped = zoomRatio.coerceIn(minZ, max(minZ, maxZ))
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                builder.set(CaptureRequest.CONTROL_ZOOM_RATIO, clamped)
            }
            session.setRepeatingRequest(builder.build(), null, Handler(Looper.getMainLooper()))
        } catch (e: Exception) {
            Log.w(TAG, "setZoom during recording failed", e)
        }
    }

    fun isRecording(): Boolean = isRecordingState

    fun isPaused(): Boolean = isPausedState

    fun getRecordingDuration(): Long {
        if (!isRecordingState) return 0L
        return if (isPausedState) {
            accumulatedDurationMs
        } else {
            accumulatedDurationMs + (System.currentTimeMillis() - startTimeMs)
        }
    }

    fun release() {
        try {
            recordSession?.close()
            recordSession = null
            mediaRecorder?.reset()
            mediaRecorder?.release()
        } catch (e: Exception) {
            Log.w(TAG, "Error releasing MediaRecorder", e)
        } finally {
            activeRecordBuilder = null
            activeCameraInfo = null
            mediaRecorder = null
        }
    }
}
