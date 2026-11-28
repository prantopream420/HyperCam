package com.hypercam.utils

import android.location.Location
import android.os.Build
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import java.io.FileDescriptor
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Writes standard EXIF metadata (Make, Model, ISO, Shutter Speed, Focal Length,
 * Aperture, DateTime, Software, GPS) to captured JPEG files.
 */
object ExifHelper {

    private const val TAG = "ExifHelper"

    data class CaptureExif(
        val iso: Int? = null,
        val exposureTimeNs: Long? = null,
        val focalLengthMm: Float? = null,
        val aperture: Float? = null,
        val orientationDegrees: Int = 0
    )

    fun writeExif(fd: FileDescriptor, data: CaptureExif, location: Location? = null) {
        try {
            val exif = ExifInterface(fd)
            val now = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(Date())

            exif.setAttribute(ExifInterface.TAG_MAKE, Build.MANUFACTURER)
            exif.setAttribute(ExifInterface.TAG_MODEL, Build.MODEL)
            exif.setAttribute(ExifInterface.TAG_SOFTWARE, "HyperCam (Leica Color Science)")
            exif.setAttribute(ExifInterface.TAG_DATETIME, now)
            exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, now)

            data.iso?.let {
                exif.setAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, it.toString())
            }
            data.exposureTimeNs?.let { ns ->
                val sec = ns / 1_000_000_000.0
                exif.setAttribute(ExifInterface.TAG_EXPOSURE_TIME, sec.toString())
            }
            data.focalLengthMm?.let { fl ->
                exif.setAttribute(ExifInterface.TAG_FOCAL_LENGTH, "${(fl * 100).toInt()}/100")
            }
            data.aperture?.let { f ->
                exif.setAttribute(ExifInterface.TAG_F_NUMBER, f.toString())
            }
            if (location != null) {
                exif.setGpsInfo(location)
            }
            exif.saveAttributes()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to write EXIF metadata", e)
        }
    }
}
