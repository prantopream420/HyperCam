package com.hypercam.utils

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.DngCreator
import android.location.Location
import android.media.Image
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import android.util.Size
import androidx.heifwriter.HeifWriter
import com.hypercam.settings.ImageOutputFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream

/**
 * Saves photos (JPEG 98-100%, HEIC 98-100%, DNG RAW) and videos to Android MediaStore
 * using Scoped Storage (API 29+) and legacy DCIM paths on API 28.
 */
class MediaSaver(private val context: Context) {

    companion object {
        private const val TAG = "MediaSaver"
        private const val ALBUM_NAME = "HyperCam"
    }

    suspend fun savePhoto(
        bitmap: Bitmap,
        fileName: String,
        quality: Int = 98,
        outputFormat: ImageOutputFormat = ImageOutputFormat.JPEG,
        location: Location? = null,
        exifMetadata: ExifHelper.CaptureExif? = null
    ): Uri? = withContext(Dispatchers.IO) {
        val clampedQuality = quality.coerceIn(96, 100)
        if (outputFormat == ImageOutputFormat.HEIF) {
            val heicUri = saveAsHeic(bitmap, fileName, clampedQuality, location)
            if (heicUri != null) return@withContext heicUri
            Log.w(TAG, "HEIC encoding unavailable on device, falling back to JPEG")
        }

        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "$fileName.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_DCIM}/$ALBUM_NAME")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            if (location != null) {
                put(MediaStore.Images.Media.LATITUDE, location.latitude)
                put(MediaStore.Images.Media.LONGITUDE, location.longitude)
            }
        }

        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@withContext null
        try {
            resolver.openOutputStream(uri)?.use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, clampedQuality, out)
            }
            if (exifMetadata != null) {
                resolver.openFileDescriptor(uri, "rw")?.use { pfd ->
                    ExifHelper.writeExif(pfd.fileDescriptor, exifMetadata, location)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            uri
        } catch (e: Exception) {
            Log.e(TAG, "Failed to save photo", e)
            resolver.delete(uri, null, null)
            null
        }
    }

    private fun saveAsHeic(
        bitmap: Bitmap,
        fileName: String,
        quality: Int,
        location: Location?
    ): Uri? {
        val tempFile = File(context.cacheDir, "$fileName.heic")
        return try {
            val writer = HeifWriter.Builder(
                tempFile.absolutePath,
                bitmap.width,
                bitmap.height,
                HeifWriter.INPUT_MODE_BITMAP
            )
                .setQuality(quality.coerceIn(96, 100))
                .setMaxImages(1)
                .build()
            writer.start()
            writer.addBitmap(bitmap)
            writer.stop(5000L)
            writer.close()

            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "$fileName.heic")
                put(MediaStore.Images.Media.MIME_TYPE, "image/heic")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_DCIM}/$ALBUM_NAME")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                if (location != null) {
                    put(MediaStore.Images.Media.LATITUDE, location.latitude)
                    put(MediaStore.Images.Media.LONGITUDE, location.longitude)
                }
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(tempFile).use { input -> input.copyTo(out) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            uri
        } catch (e: Throwable) {
            Log.w(TAG, "HEIC save failed", e)
            null
        } finally {
            tempFile.delete()
        }
    }

    suspend fun saveRawDng(
        rawImage: Image,
        characteristics: CameraCharacteristics,
        captureResult: CaptureResult,
        fileName: String,
        orientationDegrees: Int = 0,
        saveToPicturesRaw: Boolean = true
    ): Uri? = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val relativeRawPath = if (saveToPicturesRaw) {
            "${Environment.DIRECTORY_PICTURES}/Raw"
        } else {
            "${Environment.DIRECTORY_DCIM}/$ALBUM_NAME"
        }
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "$fileName.dng")
            put(MediaStore.Images.Media.MIME_TYPE, "image/x-adobe-dng")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, relativeRawPath)
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        if (uri == null) {
            rawImage.close()
            return@withContext null
        }
        try {
            resolver.openOutputStream(uri)?.use { out ->
                DngCreator(characteristics, captureResult).use { dng ->
                    val exifOrient = when (orientationDegrees) {
                        90 -> android.media.ExifInterface.ORIENTATION_ROTATE_90
                        180 -> android.media.ExifInterface.ORIENTATION_ROTATE_180
                        270 -> android.media.ExifInterface.ORIENTATION_ROTATE_270
                        else -> android.media.ExifInterface.ORIENTATION_NORMAL
                    }
                    dng.setOrientation(exifOrient)
                    dng.writeImage(out, rawImage)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            uri
        } catch (e: Exception) {
            Log.e(TAG, "Failed to save DNG RAW", e)
            resolver.delete(uri, null, null)
            null
        } finally {
            rawImage.close()
        }
    }

    suspend fun saveVideo(
        file: File,
        fileName: String,
        location: Location? = null
    ): Uri? = withContext(Dispatchers.IO) {
        if (!file.exists()) return@withContext null
        val resolver = context.contentResolver
        val isWebm = file.extension.equals("webm", ignoreCase = true)
        val ext = if (isWebm) "webm" else "mp4"
        val mime = if (isWebm) "video/webm" else "video/mp4"
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "$fileName.$ext")
            put(MediaStore.Video.Media.MIME_TYPE, mime)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_DCIM}/$ALBUM_NAME")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            if (location != null) {
                put(MediaStore.Video.Media.LATITUDE, location.latitude)
                put(MediaStore.Video.Media.LONGITUDE, location.longitude)
            }
        }

        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return@withContext null
        try {
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(file).use { input ->
                    input.copyTo(out)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            file.delete()
            uri
        } catch (e: Exception) {
            Log.e(TAG, "Failed to save video", e)
            resolver.delete(uri, null, null)
            null
        }
    }

    suspend fun getLastCapturedMediaUri(): Uri? = withContext(Dispatchers.IO) {
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.MEDIA_TYPE
        )
        val selection = "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (?, ?)"
        val selectionArgs = arrayOf(
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString()
        )
        val sortOrder = "${MediaStore.Files.FileColumns.DATE_ADDED} DESC"
        try {
            context.contentResolver.query(
                MediaStore.Files.getContentUri("external"),
                projection,
                selection,
                selectionArgs,
                sortOrder
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID))
                    val type = cursor.getInt(cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE))
                    val baseUri = if (type == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO) {
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    } else {
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    }
                    return@withContext ContentUris.withAppendedId(baseUri, id)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to query last media URI", e)
        }
        null
    }

    suspend fun getThumbnail(uri: Uri, size: Int = 160): Bitmap? = withContext(Dispatchers.IO) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                context.contentResolver.loadThumbnail(uri, Size(size, size), null)
            } else {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to load thumbnail", e)
            null
        }
    }
}
