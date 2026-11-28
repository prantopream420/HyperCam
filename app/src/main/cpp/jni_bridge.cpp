#include <jni.h>
#include <android/bitmap.h>
#include <android/log.h>

#include <cstdlib>
#include <cstring>
#include <vector>

#include "image_processor.h"

#define LOG_TAG "HyperCam-Native"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO,  LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN,  LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

// ---------------------------------------------------------------------------
// Utility: lock an Android Bitmap into an ImageBuffer, run a callback, unlock.
// Returns false (and throws a Java exception) on failure.
// ---------------------------------------------------------------------------

static bool lockBitmap(JNIEnv* env, jobject bitmap, hypercam::ImageBuffer& buf) {
    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS) {
        LOGE("AndroidBitmap_getInfo failed");
        env->ThrowNew(env->FindClass("java/lang/RuntimeException"),
                      "Failed to get bitmap info");
        return false;
    }

    if (info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) {
        LOGE("Bitmap format %d is not RGBA_8888", info.format);
        env->ThrowNew(env->FindClass("java/lang/IllegalArgumentException"),
                      "Bitmap must be RGBA_8888");
        return false;
    }

    void* pixels = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) !=
        ANDROID_BITMAP_RESULT_SUCCESS) {
        LOGE("AndroidBitmap_lockPixels failed");
        env->ThrowNew(env->FindClass("java/lang/RuntimeException"),
                      "Failed to lock bitmap pixels");
        return false;
    }

    buf.data   = static_cast<uint8_t*>(pixels);
    buf.width  = static_cast<int>(info.width);
    buf.height = static_cast<int>(info.height);
    buf.stride = static_cast<int>(info.stride);
    buf.format = static_cast<int>(info.format);
    return true;
}

static void unlockBitmap(JNIEnv* env, jobject bitmap) {
    AndroidBitmap_unlockPixels(env, bitmap);
}

// ===========================================================================
//  JNI exports — package com.hypercam.processing, class NativeProcessor
// ===========================================================================

extern "C" {

// ---- nativeApplyLut -------------------------------------------------------
JNIEXPORT void JNICALL
Java_com_hypercam_processing_NativeProcessor_nativeApplyLut(
        JNIEnv* env, jobject /*thiz*/,
        jobject bitmap, jfloatArray lutData, jint lutSize) {

    LOGI("nativeApplyLut: lutSize=%d", lutSize);

    hypercam::ImageBuffer buf{};
    if (!lockBitmap(env, bitmap, buf)) return;

    // Copy LUT data from Java float[] into native memory.
    jsize lutLen = env->GetArrayLength(lutData);
    jint  expectedLen = lutSize * lutSize * lutSize * 3;
    if (lutLen < expectedLen) {
        LOGE("LUT array too small: got %d, need %d", lutLen, expectedLen);
        unlockBitmap(env, bitmap);
        env->ThrowNew(env->FindClass("java/lang/IllegalArgumentException"),
                      "LUT array size mismatch");
        return;
    }

    std::vector<float> nativeLut(static_cast<size_t>(lutLen));
    env->GetFloatArrayRegion(lutData, 0, lutLen, nativeLut.data());

    hypercam::LutTable lut{};
    lut.data = nativeLut.data();
    lut.size = static_cast<int>(lutSize);

    hypercam::applyLut3D(buf, lut);

    unlockBitmap(env, bitmap);
    LOGI("nativeApplyLut complete");
}

// ---- nativeProcessImage ---------------------------------------------------
JNIEXPORT void JNICALL
Java_com_hypercam_processing_NativeProcessor_nativeProcessImage(
        JNIEnv* env, jobject /*thiz*/,
        jobject bitmap,
        jfloat brightness, jfloat contrast, jfloat saturation,
        jfloat sharpness, jfloat noiseReduction) {

    LOGI("nativeProcessImage: b=%.2f c=%.2f s=%.2f sh=%.2f nr=%.2f",
         brightness, contrast, saturation, sharpness, noiseReduction);

    hypercam::ImageBuffer buf{};
    if (!lockBitmap(env, bitmap, buf)) return;

    // 1. Tone-mapping (brightness, contrast, saturation)
    hypercam::ProcessingParams params{};
    params.brightness     = brightness;
    params.contrast       = contrast;
    params.saturation     = saturation;
    params.sharpness      = sharpness;
    params.noiseReduction = noiseReduction;
    params.temperature    = 0.0f;
    params.tint           = 0.0f;
    params.vignetteStrength = 0.0f;

    hypercam::applyToneMapping(buf, params);

    // 2. Noise reduction (if requested)
    if (noiseReduction > 0.0f) {
        hypercam::applyNoiseReduction(buf, noiseReduction);
    }

    // 3. Sharpening (if requested)
    if (sharpness > 0.0f) {
        hypercam::applySharpen(buf, sharpness);
    }

    unlockBitmap(env, bitmap);
    LOGI("nativeProcessImage complete");
}

// ---- nativeApplyLeicaLook -------------------------------------------------
JNIEXPORT void JNICALL
Java_com_hypercam_processing_NativeProcessor_nativeApplyLeicaLook(
        JNIEnv* env, jobject /*thiz*/,
        jobject bitmap, jint lookType) {

    LOGI("nativeApplyLeicaLook: type=%d", lookType);

    hypercam::ImageBuffer buf{};
    if (!lockBitmap(env, bitmap, buf)) return;

    hypercam::applyLeicaLook(buf, static_cast<int>(lookType));

    unlockBitmap(env, bitmap);
    LOGI("nativeApplyLeicaLook complete");
}

// ---- nativeComputeEdgeMap -------------------------------------------------
JNIEXPORT void JNICALL
Java_com_hypercam_processing_NativeProcessor_nativeComputeEdgeMap(
        JNIEnv* env, jobject /*thiz*/,
        jobject srcBitmap, jobject dstBitmap, jfloat threshold) {

    LOGI("nativeComputeEdgeMap: threshold=%.2f", threshold);

    hypercam::ImageBuffer src{}, dst{};
    if (!lockBitmap(env, srcBitmap, src)) return;
    if (!lockBitmap(env, dstBitmap, dst)) {
        unlockBitmap(env, srcBitmap);
        return;
    }

    if (src.width != dst.width || src.height != dst.height) {
        LOGE("Source and destination bitmaps must have the same dimensions");
        unlockBitmap(env, dstBitmap);
        unlockBitmap(env, srcBitmap);
        env->ThrowNew(env->FindClass("java/lang/IllegalArgumentException"),
                      "Source and destination bitmap dimensions mismatch");
        return;
    }

    hypercam::computeEdgeMap(src, dst, static_cast<float>(threshold));

    unlockBitmap(env, dstBitmap);
    unlockBitmap(env, srcBitmap);
    LOGI("nativeComputeEdgeMap complete");
}

// ---- nativeBlendFrames ----------------------------------------------------
JNIEXPORT void JNICALL
Java_com_hypercam_processing_NativeProcessor_nativeBlendFrames(
        JNIEnv* env, jobject /*thiz*/,
        jobjectArray bitmaps, jobject output) {

    jint count = env->GetArrayLength(bitmaps);
    LOGI("nativeBlendFrames: count=%d", count);

    if (count <= 0) {
        LOGW("nativeBlendFrames called with 0 frames");
        return;
    }

    // Lock the output bitmap.
    hypercam::ImageBuffer outBuf{};
    if (!lockBitmap(env, output, outBuf)) return;

    // Lock all input frame bitmaps.
    std::vector<jobject>                frameBitmaps(static_cast<size_t>(count));
    std::vector<hypercam::ImageBuffer>  frameBufs(static_cast<size_t>(count));
    bool allLocked = true;

    for (int i = 0; i < count; ++i) {
        frameBitmaps[i] = env->GetObjectArrayElement(bitmaps, i);
        if (!frameBitmaps[i]) {
            LOGE("Null bitmap at index %d", i);
            allLocked = false;
            break;
        }
        if (!lockBitmap(env, frameBitmaps[i], frameBufs[i])) {
            allLocked = false;
            // Unlock everything locked so far.
            for (int j = 0; j < i; ++j)
                unlockBitmap(env, frameBitmaps[j]);
            break;
        }
    }

    if (allLocked) {
        hypercam::blendFrames(frameBufs.data(), count, outBuf);
    }

    // Unlock input frames.
    if (allLocked) {
        for (int i = 0; i < count; ++i)
            unlockBitmap(env, frameBitmaps[i]);
    }

    unlockBitmap(env, output);
    LOGI("nativeBlendFrames complete");
}

} // extern "C"
