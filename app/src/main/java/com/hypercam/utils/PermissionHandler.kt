package com.hypercam.utils

import android.Manifest
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.rememberMultiplePermissionsState
import com.hypercam.ui.theme.HyperCamBlack
import com.hypercam.ui.theme.LeicaRed
import com.hypercam.ui.theme.TextPrimary
import com.hypercam.ui.theme.TextSecondary

@OptIn(ExperimentalPermissionsApi::class)
@Composable
fun CameraPermissionGate(
    onPermissionsGranted: @Composable () -> Unit
) {
    val permissions = buildList {
        add(Manifest.permission.CAMERA)
        add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.READ_MEDIA_IMAGES)
            add(Manifest.permission.READ_MEDIA_VIDEO)
        } else {
            add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }

    val state = rememberMultiplePermissionsState(permissions = permissions)

    LaunchedEffect(Unit) {
        if (!state.allPermissionsGranted) {
            state.launchMultiplePermissionRequest()
        }
    }

    val cameraGranted = state.permissions.firstOrNull {
        it.permission == Manifest.permission.CAMERA
    }?.status?.let { it is com.google.accompanist.permissions.PermissionStatus.Granted } == true

    if (cameraGranted) {
        onPermissionsGranted()
    } else {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(HyperCamBlack)
                .padding(32.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    text = "Camera Permission Required",
                    style = MaterialTheme.typography.headlineLarge,
                    color = TextPrimary,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = "HyperCam needs camera and microphone access to capture photos and videos.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                    textAlign = TextAlign.Center
                )
                Button(
                    onClick = { state.launchMultiplePermissionRequest() },
                    colors = ButtonDefaults.buttonColors(containerColor = LeicaRed)
                ) {
                    Text("Grant Access", color = TextPrimary)
                }
            }
        }
    }
}
