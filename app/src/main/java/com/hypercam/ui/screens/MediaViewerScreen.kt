package com.hypercam.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.rememberAsyncImagePainter
import com.hypercam.settings.GalleryAppOption
import com.hypercam.ui.theme.HyperCamBlack
import com.hypercam.ui.theme.OverlayDark
import com.hypercam.ui.theme.TextPrimary
import com.hypercam.ui.theme.TextSecondary

/**
 * In-app photo preview & gallery viewer.
 * Pressing or swiping back returns strictly to the main camera viewfinder.
 */
@Composable
fun MediaViewerScreen(
    mediaUri: Uri?,
    galleryOption: GalleryAppOption,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }

    BackHandler(onBack = onBack)

    val openExternalGallery: () -> Unit = {
        val baseIntent = if (mediaUri != null) {
            val mime = context.contentResolver.getType(mediaUri)
                ?: if (mediaUri.toString().contains("video")) "video/*" else "image/*"
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(mediaUri, mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            Intent(Intent.ACTION_VIEW).apply {
                type = "image/*"
            }
        }
        when (galleryOption) {
            GalleryAppOption.GOOGLE_PHOTOS -> {
                baseIntent.setPackage(galleryOption.packageName)
                val launched = runCatching { context.startActivity(baseIntent) }.isSuccess
                if (!launched) {
                    baseIntent.setPackage(null)
                    runCatching { context.startActivity(baseIntent) }
                }
            }
            GalleryAppOption.ASK_EVERY_TIME -> {
                runCatching {
                    context.startActivity(Intent.createChooser(baseIntent, "Open with"))
                }
            }
            GalleryAppOption.SYSTEM_DEFAULT -> {
                runCatching { context.startActivity(baseIntent) }
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(HyperCamBlack)
    ) {
        if (mediaUri != null) {
            Image(
                painter = rememberAsyncImagePainter(mediaUri),
                contentDescription = "Photo preview",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(mediaUri) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val newScale = (scale * zoom).coerceIn(1f, 5f)
                            scale = newScale
                            offset = if (newScale > 1f) {
                                Offset(
                                    x = offset.x + pan.x,
                                    y = offset.y + pan.y
                                )
                            } else {
                                Offset.Zero
                            }
                        }
                    }
                    .graphicsLayer(
                        scaleX = scale,
                        scaleY = scale,
                        translationX = offset.x,
                        translationY = offset.y
                    )
            )
        } else {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = Icons.Rounded.PhotoLibrary,
                    contentDescription = null,
                    tint = TextSecondary,
                    modifier = Modifier.size(56.dp)
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "No recent photos",
                    color = TextSecondary,
                    fontSize = 15.sp
                )
            }
        }

        // Top action bar
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .background(OverlayDark)
                .windowInsetsPadding(
                    WindowInsets.displayCutout.union(WindowInsets.statusBars)
                        .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                )
                .padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back to camera",
                        tint = TextPrimary
                    )
                }
                Text(
                    text = "Preview",
                    color = TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (mediaUri != null) {
                    IconButton(onClick = {
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = context.contentResolver.getType(mediaUri) ?: "image/jpeg"
                            putExtra(Intent.EXTRA_STREAM, mediaUri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        runCatching {
                            context.startActivity(Intent.createChooser(shareIntent, "Share photo"))
                        }
                    }) {
                        Icon(
                            imageVector = Icons.Rounded.Share,
                            contentDescription = "Share",
                            tint = Color.White
                        )
                    }
                }
                IconButton(onClick = openExternalGallery) {
                    Icon(
                        imageVector = Icons.Rounded.OpenInNew,
                        contentDescription = "Open in Gallery",
                        tint = Color.White
                    )
                }
            }
        }
    }
}
