package com.hypercam.utils

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaActionSound
import android.media.SoundPool
import android.util.Log
import com.hypercam.R

/**
 * Low-latency camera sound effects player.
 *
 * Uses `res/raw/camera_click.ogg` via [SoundPool] for the HyperOS-style shutter
 * click, with automatic fallback to [MediaActionSound] if needed, while
 * respecting the device ringer/silent mode.
 */
class SoundPlayer(private val context: Context) {

    companion object {
        private const val TAG = "SoundPlayer"
    }

    private var soundPool: SoundPool? = null
    private var shutterSoundId: Int = 0
    private var isShutterLoaded: Boolean = false
    private val mediaActionSound = MediaActionSound()
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    var isSoundEnabled: Boolean = true

    init {
        try {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()

            soundPool = SoundPool.Builder()
                .setMaxStreams(4)
                .setAudioAttributes(attrs)
                .build().apply {
                    setOnLoadCompleteListener { _, sampleId, status ->
                        if (status == 0 && sampleId == shutterSoundId) {
                            isShutterLoaded = true
                        }
                    }
                    shutterSoundId = load(context, R.raw.camera_click, 1)
                }

            mediaActionSound.load(MediaActionSound.SHUTTER_CLICK)
            mediaActionSound.load(MediaActionSound.START_VIDEO_RECORDING)
            mediaActionSound.load(MediaActionSound.STOP_VIDEO_RECORDING)
            mediaActionSound.load(MediaActionSound.FOCUS_COMPLETE)
        } catch (e: Exception) {
            Log.w(TAG, "SoundPlayer initialization warning", e)
        }
    }

    private fun canPlaySound(): Boolean {
        if (!isSoundEnabled) return false
        return audioManager.ringerMode == AudioManager.RINGER_MODE_NORMAL
    }

    fun playShutterClick() {
        if (!canPlaySound()) return
        if (isShutterLoaded && shutterSoundId != 0) {
            soundPool?.play(shutterSoundId, 1.0f, 1.0f, 1, 0, 1.0f)
        } else {
            mediaActionSound.play(MediaActionSound.SHUTTER_CLICK)
        }
    }

    fun playVideoStart() {
        if (!canPlaySound()) return
        mediaActionSound.play(MediaActionSound.START_VIDEO_RECORDING)
    }

    fun playVideoStop() {
        if (!canPlaySound()) return
        mediaActionSound.play(MediaActionSound.STOP_VIDEO_RECORDING)
    }

    fun playFocusComplete() {
        if (!canPlaySound()) return
        mediaActionSound.play(MediaActionSound.FOCUS_COMPLETE)
    }

    fun release() {
        soundPool?.release()
        soundPool = null
        mediaActionSound.release()
    }
}
