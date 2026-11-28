package com.hypercam.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.hypercam.camera.GridType
import com.hypercam.camera.VideoQuality
import com.hypercam.processing.WatermarkEngine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "hypercam_settings")

enum class ImageOutputFormat(val label: String) {
    JPEG("JPEG"),
    HEIF("HEIF (10-bit)"),
    JPEG_RAW("JPEG + RAW")
}

enum class ColorProfile(val label: String) {
    SRGB("sRGB (Standard)"),
    DISPLAY_P3("Display P3 (Wide)")
}

enum class VideoEncoderOption(val label: String) {
    HEVC("H.265 (HEVC)"),
    H264("H.264 (AVC)")
}

enum class GalleryAppOption(val label: String, val packageName: String?) {
    SYSTEM_DEFAULT("System Default", null),
    GOOGLE_PHOTOS("Google Photos", "com.google.android.apps.photos"),
    ASK_EVERY_TIME("Ask Every Time", null)
}

data class CameraSettings(
    val imageFormat: ImageOutputFormat = ImageOutputFormat.JPEG,
    val jpegQuality: Int = 98,
    val colorProfile: ColorProfile = ColorProfile.DISPLAY_P3,
    val trueHdrEnabled: Boolean = true,
    val frontMirrorEnabled: Boolean = true,
    val watermarkEnabled: Boolean = true,
    val watermarkStyle: WatermarkEngine.Style = WatermarkEngine.Style.LEICA,
    val videoQuality: VideoQuality = VideoQuality.UHD_4K_30,
    val videoEncoder: VideoEncoderOption = VideoEncoderOption.HEVC,
    val videoStabilizationEnabled: Boolean = true,
    val recordAudioEnabled: Boolean = true,
    val logVideoEnabled: Boolean = false,
    val defaultGallery: GalleryAppOption = GalleryAppOption.SYSTEM_DEFAULT,
    val shutterSoundEnabled: Boolean = true,
    val gridType: GridType = GridType.NONE
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val IMAGE_FORMAT = stringPreferencesKey("image_format")
        val JPEG_QUALITY = intPreferencesKey("jpeg_quality")
        val COLOR_PROFILE = stringPreferencesKey("color_profile")
        val TRUE_HDR = booleanPreferencesKey("true_hdr")
        val FRONT_MIRROR = booleanPreferencesKey("front_mirror")
        val WATERMARK = booleanPreferencesKey("watermark")
        val WATERMARK_STYLE = stringPreferencesKey("watermark_style")
        val VIDEO_QUALITY = stringPreferencesKey("video_quality")
        val VIDEO_ENCODER = stringPreferencesKey("video_encoder")
        val VIDEO_STAB = booleanPreferencesKey("video_stab")
        val RECORD_AUDIO = booleanPreferencesKey("record_audio")
        val LOG_VIDEO = booleanPreferencesKey("log_video")
        val DEFAULT_GALLERY = stringPreferencesKey("default_gallery")
        val SHUTTER_SOUND = booleanPreferencesKey("shutter_sound")
        val GRID_TYPE = stringPreferencesKey("grid_type")
    }

    val settingsFlow: Flow<CameraSettings> = context.dataStore.data.map { prefs ->
        CameraSettings(
            imageFormat = prefs[Keys.IMAGE_FORMAT]?.let { runCatching { ImageOutputFormat.valueOf(it) }.getOrNull() }
                ?: ImageOutputFormat.JPEG,
            jpegQuality = prefs[Keys.JPEG_QUALITY] ?: 98,
            colorProfile = prefs[Keys.COLOR_PROFILE]?.let { runCatching { ColorProfile.valueOf(it) }.getOrNull() }
                ?: ColorProfile.DISPLAY_P3,
            trueHdrEnabled = prefs[Keys.TRUE_HDR] ?: true,
            frontMirrorEnabled = prefs[Keys.FRONT_MIRROR] ?: true,
            watermarkEnabled = prefs[Keys.WATERMARK] ?: true,
            watermarkStyle = prefs[Keys.WATERMARK_STYLE]?.let { runCatching { WatermarkEngine.Style.valueOf(it) }.getOrNull() }
                ?: WatermarkEngine.Style.LEICA,
            videoQuality = prefs[Keys.VIDEO_QUALITY]?.let { runCatching { VideoQuality.valueOf(it) }.getOrNull() }
                ?: VideoQuality.UHD_4K_30,
            videoEncoder = prefs[Keys.VIDEO_ENCODER]?.let { runCatching { VideoEncoderOption.valueOf(it) }.getOrNull() }
                ?: VideoEncoderOption.HEVC,
            videoStabilizationEnabled = prefs[Keys.VIDEO_STAB] ?: true,
            recordAudioEnabled = prefs[Keys.RECORD_AUDIO] ?: true,
            logVideoEnabled = prefs[Keys.LOG_VIDEO] ?: false,
            defaultGallery = prefs[Keys.DEFAULT_GALLERY]?.let { runCatching { GalleryAppOption.valueOf(it) }.getOrNull() }
                ?: GalleryAppOption.SYSTEM_DEFAULT,
            shutterSoundEnabled = prefs[Keys.SHUTTER_SOUND] ?: true,
            gridType = prefs[Keys.GRID_TYPE]?.let { runCatching { GridType.valueOf(it) }.getOrNull() }
                ?: GridType.NONE
        )
    }

    suspend fun update(transform: (CameraSettings) -> CameraSettings) {
        context.dataStore.edit { prefs ->
            val current = CameraSettings(
                imageFormat = prefs[Keys.IMAGE_FORMAT]?.let { runCatching { ImageOutputFormat.valueOf(it) }.getOrNull() }
                    ?: ImageOutputFormat.JPEG,
                jpegQuality = prefs[Keys.JPEG_QUALITY] ?: 98,
                colorProfile = prefs[Keys.COLOR_PROFILE]?.let { runCatching { ColorProfile.valueOf(it) }.getOrNull() }
                    ?: ColorProfile.DISPLAY_P3,
                trueHdrEnabled = prefs[Keys.TRUE_HDR] ?: true,
                frontMirrorEnabled = prefs[Keys.FRONT_MIRROR] ?: true,
                watermarkEnabled = prefs[Keys.WATERMARK] ?: true,
                watermarkStyle = prefs[Keys.WATERMARK_STYLE]?.let { runCatching { WatermarkEngine.Style.valueOf(it) }.getOrNull() }
                    ?: WatermarkEngine.Style.LEICA,
                videoQuality = prefs[Keys.VIDEO_QUALITY]?.let { runCatching { VideoQuality.valueOf(it) }.getOrNull() }
                    ?: VideoQuality.UHD_4K_30,
                videoEncoder = prefs[Keys.VIDEO_ENCODER]?.let { runCatching { VideoEncoderOption.valueOf(it) }.getOrNull() }
                    ?: VideoEncoderOption.HEVC,
                videoStabilizationEnabled = prefs[Keys.VIDEO_STAB] ?: true,
                recordAudioEnabled = prefs[Keys.RECORD_AUDIO] ?: true,
                logVideoEnabled = prefs[Keys.LOG_VIDEO] ?: false,
                defaultGallery = prefs[Keys.DEFAULT_GALLERY]?.let { runCatching { GalleryAppOption.valueOf(it) }.getOrNull() }
                    ?: GalleryAppOption.SYSTEM_DEFAULT,
                shutterSoundEnabled = prefs[Keys.SHUTTER_SOUND] ?: true,
                gridType = prefs[Keys.GRID_TYPE]?.let { runCatching { GridType.valueOf(it) }.getOrNull() }
                    ?: GridType.NONE
            )
            val next = transform(current)
            prefs[Keys.IMAGE_FORMAT] = next.imageFormat.name
            prefs[Keys.JPEG_QUALITY] = next.jpegQuality
            prefs[Keys.COLOR_PROFILE] = next.colorProfile.name
            prefs[Keys.TRUE_HDR] = next.trueHdrEnabled
            prefs[Keys.FRONT_MIRROR] = next.frontMirrorEnabled
            prefs[Keys.WATERMARK] = next.watermarkEnabled
            prefs[Keys.WATERMARK_STYLE] = next.watermarkStyle.name
            prefs[Keys.VIDEO_QUALITY] = next.videoQuality.name
            prefs[Keys.VIDEO_ENCODER] = next.videoEncoder.name
            prefs[Keys.VIDEO_STAB] = next.videoStabilizationEnabled
            prefs[Keys.RECORD_AUDIO] = next.recordAudioEnabled
            prefs[Keys.LOG_VIDEO] = next.logVideoEnabled
            prefs[Keys.DEFAULT_GALLERY] = next.defaultGallery.name
            prefs[Keys.SHUTTER_SOUND] = next.shutterSoundEnabled
            prefs[Keys.GRID_TYPE] = next.gridType.name
        }
    }
}
