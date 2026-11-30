package com.hypercam.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hypercam.camera.GridType
import com.hypercam.camera.VideoQuality
import com.hypercam.processing.WatermarkEngine
import com.hypercam.settings.*
import com.hypercam.ui.theme.*

@Composable
fun SettingsScreen(
    settings: CameraSettings,
    onUpdateSettings: ((CameraSettings) -> CameraSettings) -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(HyperCamBlack)
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back",
                    tint = TextPrimary
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "Camera Settings",
                color = TextPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                SettingsSection(title = "Photo & Color Science") {
                    SettingsCycleRow(
                        title = "Image Output Format",
                        subtitle = "JPEG, 10-bit HEIF, or RAW + JPEG",
                        value = settings.imageFormat.label,
                        onClick = {
                            val entries = ImageOutputFormat.entries
                            val next = entries[(entries.indexOf(settings.imageFormat) + 1) % entries.size]
                            onUpdateSettings { it.copy(imageFormat = next) }
                        }
                    )
                    SettingsCycleRow(
                        title = "Output Quality",
                        subtitle = "Higher quality preserves finer textures",
                        value = "${settings.jpegQuality}%",
                        onClick = {
                            val next = when (settings.jpegQuality) {
                                98 -> 100
                                100 -> 96
                                else -> 98
                            }
                            onUpdateSettings { it.copy(jpegQuality = next) }
                        }
                    )
                    SettingsCycleRow(
                        title = "Color Profile",
                        subtitle = "Wide gamut Display P3 or standard sRGB",
                        value = settings.colorProfile.label,
                        onClick = {
                            val entries = ColorProfile.entries
                            val next = entries[(entries.indexOf(settings.colorProfile) + 1) % entries.size]
                            onUpdateSettings { it.copy(colorProfile = next) }
                        }
                    )
                    SettingsSwitchRow(
                        title = "True HDR",
                        subtitle = "Hardware scene HDR + highlight preservation",
                        checked = settings.trueHdrEnabled,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(trueHdrEnabled = v) } }
                    )
                    SettingsSwitchRow(
                        title = "Save RAW to Pictures/Raw",
                        subtitle = "Route DNG files to Pictures/Raw/ instead of DCIM/HyperCam",
                        checked = settings.saveRawToPicturesRaw,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(saveRawToPicturesRaw = v) } }
                    )
                    SettingsSwitchRow(
                        title = "Mirror Front Camera",
                        subtitle = "Save selfies as previewed on screen",
                        checked = settings.frontMirrorEnabled,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(frontMirrorEnabled = v) } }
                    )
                    SettingsSwitchRow(
                        title = "Leica Watermark",
                        subtitle = "Add EXIF & Leica frame to saved photos",
                        checked = settings.watermarkEnabled,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(watermarkEnabled = v) } }
                    )
                    if (settings.watermarkEnabled) {
                        SettingsCycleRow(
                            title = "Watermark Style",
                            subtitle = "Frame layout and typography",
                            value = settings.watermarkStyle.name,
                            onClick = {
                                val entries = WatermarkEngine.Style.entries
                                val next = entries[(entries.indexOf(settings.watermarkStyle) + 1) % entries.size]
                                onUpdateSettings { it.copy(watermarkStyle = next) }
                            }
                        )
                        SettingsTextField(
                            title = "Custom Text",
                            subtitle = "Override default device name in watermark",
                            value = settings.watermarkCustomText,
                            onValueChange = { v -> onUpdateSettings { it.copy(watermarkCustomText = v) } }
                        )
                    }
                }
            }

            item {
                SettingsSection(title = "Video") {
                    SettingsCycleRow(
                        title = "Video Resolution & FPS",
                        subtitle = "Maximum supported by active lens",
                        value = settings.videoQuality.label,
                        onClick = {
                            val entries = VideoQuality.entries
                            val next = entries[(entries.indexOf(settings.videoQuality) + 1) % entries.size]
                            onUpdateSettings { it.copy(videoQuality = next) }
                        }
                    )
                    SettingsCycleRow(
                        title = "Video Encoder",
                        subtitle = "HEVC saves space; AV1 (API 33+ hardware) or H.264",
                        value = settings.videoEncoder.label,
                        onClick = {
                            val entries = VideoEncoderOption.entries
                            val next = entries[(entries.indexOf(settings.videoEncoder) + 1) % entries.size]
                            onUpdateSettings { it.copy(videoEncoder = next) }
                        }
                    )
                    SettingsCycleRow(
                        title = "Video Bitrate",
                        subtitle = "Higher bitrate preserves more detail in motion",
                        value = settings.videoBitrate.label,
                        onClick = {
                            val entries = VideoBitrateOption.entries
                            val next = entries[(entries.indexOf(settings.videoBitrate) + 1) % entries.size]
                            onUpdateSettings { it.copy(videoBitrate = next) }
                        }
                    )
                    SettingsSwitchRow(
                        title = "Video Stabilization (EIS + OIS)",
                        subtitle = "Optical + electronic stabilization while recording",
                        checked = settings.videoStabilizationEnabled,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(videoStabilizationEnabled = v) } }
                    )
                    SettingsSwitchRow(
                        title = "Record Audio",
                        subtitle = "Capture stereo camcorder audio",
                        checked = settings.recordAudioEnabled,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(recordAudioEnabled = v) } }
                    )
                    SettingsSwitchRow(
                        title = "LOG Video (Flat Profile)",
                        subtitle = "Wide-dynamic-range logarithmic curve for color grading",
                        checked = settings.logVideoEnabled,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(logVideoEnabled = v) } }
                    )
                }
            }

            item {
                DashboardSection(
                    deviceModel = settings.deviceName.ifBlank { android.os.Build.MODEL },
                    androidVersion = android.os.Build.VERSION.RELEASE,
                    sdkInt = android.os.Build.VERSION.SDK_INT,
                    cameraCount = 4,
                    hasHdr = settings.trueHdrEnabled,
                    hasRaw = settings.imageFormat == ImageOutputFormat.JPEG_RAW,
                    maxZoom = 10f,
                    temperature = settings.deviceTemperature
                )
            }

            item {
                SettingsSection(title = "General") {
                    SettingsCycleRow(
                        title = "Default Gallery",
                        subtitle = "App opened when tapping preview thumbnail",
                        value = settings.defaultGallery.label,
                        onClick = {
                            val entries = GalleryAppOption.entries
                            val next = entries[(entries.indexOf(settings.defaultGallery) + 1) % entries.size]
                            onUpdateSettings { it.copy(defaultGallery = next) }
                        }
                    )
                    SettingsCycleRow(
                        title = "Composition Grid",
                        subtitle = "Viewfinder framing guide",
                        value = settings.gridType.name.replace('_', ' '),
                        onClick = {
                            val entries = GridType.entries
                            val next = entries[(entries.indexOf(settings.gridType) + 1) % entries.size]
                            onUpdateSettings { it.copy(gridType = next) }
                        }
                    )
                    SettingsSwitchRow(
                        title = "Shutter Sound",
                        subtitle = "Play audible click on capture",
                        checked = settings.shutterSoundEnabled,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(shutterSoundEnabled = v) } }
                    )
                }
            }

            item {
                Text(
                    text = "HyperCam v1.3.1  •  Saved to DCIM/HyperCam",
                    color = TextSecondary,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp)
                )
            }
        }
    }
}

@Composable
private fun SettingsSection(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(HyperCamSurfaceVariant.copy(alpha = 0.65f))
            .padding(vertical = 10.dp)
    ) {
        Text(
            text = title,
            color = LeicaAmber,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.6.sp,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
        )
        content()
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(text = subtitle, color = TextSecondary, fontSize = 12.sp)
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = HyperCamBlack,
                checkedTrackColor = LeicaAmber
            )
        )
    }
}

@Composable
private fun SettingsCycleRow(
    title: String,
    subtitle: String,
    value: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(text = subtitle, color = TextSecondary, fontSize = 12.sp)
        }
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            color = LeicaAmber,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(OverlayDark)
                .padding(horizontal = 10.dp, vertical = 5.dp)
        )
    }
}

@Composable
private fun SettingsTextField(
    title: String,
    subtitle: String,
    value: String,
    onValueChange: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Text(text = title, color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        Text(text = subtitle, color = TextSecondary, fontSize = 12.sp)
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Enter custom text") },
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = LeicaAmber,
                unfocusedBorderColor = OverlayDark,
                focusedTextColor = TextPrimary,
                unfocusedTextColor = TextPrimary
            )
        )
    }
}

@Composable
private fun DashboardSection(
    deviceModel: String,
    androidVersion: String,
    sdkInt: Int,
    cameraCount: Int,
    hasHdr: Boolean,
    hasRaw: Boolean,
    maxZoom: Float,
    temperature: Float
) {
    SettingsSection(title = "Device Dashboard") {
        SettingsInfoRow(title = "Device", value = deviceModel)
        SettingsInfoRow(title = "Android Version", value = "Android $androidVersion (API $sdkInt)")
        SettingsInfoRow(title = "Cameras Detected", value = "$cameraCount lenses")
        SettingsInfoRow(title = "HDR Support", value = if (hasHdr) "Yes" else "No")
        SettingsInfoRow(title = "RAW Support", value = if (hasRaw) "Yes" else "No")
        SettingsInfoRow(title = "Max Zoom", value = "${maxZoom.toInt()}x")
        SettingsInfoRow(
            title = "Device Temperature",
            value = if (temperature > 0f) String.format("%.1f°C", temperature) else "N/A"
        )
    }
}

@Composable
private fun SettingsInfoRow(title: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            color = TextSecondary,
            fontSize = 14.sp,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value,
            color = TextPrimary,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium
        )
    }
}
