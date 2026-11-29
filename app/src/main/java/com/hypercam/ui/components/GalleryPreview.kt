package com.hypercam.ui.components

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.compose.rememberAsyncImagePainter
import com.hypercam.settings.GalleryAppOption
import com.hypercam.ui.theme.HyperCamSurfaceVariant
import com.hypercam.ui.theme.TextSecondary

/**
 * Bottom-left circular/rounded thumbnail preview of the most recent photo/video.
 */
@Composable
fun GalleryPreview(
    lastMediaUri: Uri?,
    galleryOption: GalleryAppOption = GalleryAppOption.SYSTEM_DEFAULT,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    Box(
        modifier = modifier
            .size(48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(HyperCamSurfaceVariant)
            .border(1.5.dp, Color.White.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
            .clickable {
                if (onClick != null) {
                    onClick()
                    return@clickable
                }
                val baseIntent = if (lastMediaUri != null) {
                    val mime = context.contentResolver.getType(lastMediaUri)
                        ?: if (lastMediaUri.toString().contains("video")) "video/*" else "image/*"
                    Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(lastMediaUri, mime)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                } else {
                    Intent(Intent.ACTION_VIEW).apply {
                        type = "image/*"
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                }
                when (galleryOption) {
                    GalleryAppOption.GOOGLE_PHOTOS -> {
                        baseIntent.setPackage(galleryOption.packageName)
                        val launched = runCatching { context.startActivity(baseIntent) }.isSuccess
                        if (!launched) {
                            baseIntent.setPackage(null)
                            runCatching { context.startActivity(baseIntent) }.onFailure {
                                runCatching {
                                    context.startActivity(
                                        Intent.createChooser(baseIntent, "Open with")
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                }
                            }
                        }
                    }
                    GalleryAppOption.ASK_EVERY_TIME -> {
                        runCatching {
                            context.startActivity(
                                Intent.createChooser(baseIntent, "Open with")
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    }
                    GalleryAppOption.SYSTEM_DEFAULT -> {
                        runCatching { context.startActivity(baseIntent) }.onFailure {
                            runCatching {
                                context.startActivity(
                                    Intent.createChooser(baseIntent, "Open with")
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        if (lastMediaUri != null) {
            Image(
                painter = rememberAsyncImagePainter(lastMediaUri),
                contentDescription = "Last captured photo",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                imageVector = Icons.Rounded.PhotoLibrary,
                contentDescription = "Gallery",
                tint = TextSecondary,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}
