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

// ---- nativeDenoise -------------------------------------------------------
JNIEXPORT void JNICALL
Java_com_hypercam_processing_NativeProcessor_nativeDenoise(
        JNIEnv* env, jobject /*thiz*/,
        jobject bitmap, jfloat strength) {
    LOGI("nativeDenoise: strength=%.2f", strength);
    hypercam::ImageBuffer buf{};
    if (!lockBitmap(env, bitmap, buf)) return;
    hypercam::applyNoiseReduction(buf, strength);
    unlockBitmap(env, bitmap);
    LOGI("nativeDenoise complete");
}

// ---- nativeDenoiseYCbCr --------------------------------------------------
JNIEXPORT void JNICALL
Java_com_hypercam_processing_NativeProcessor_nativeDenoiseYCbCr(
        JNIEnv* env, jobject /*thiz*/,
        jobject bitmap, jfloat lumaStrength, jfloat chromaStrength) {
    LOGI("nativeDenoiseYCbCr: luma=%.2f, chroma=%.2f", lumaStrength, chromaStrength);
    hypercam::ImageBuffer buf{};
    if (!lockBitmap(env, bitmap, buf)) return;
    hypercam::denoiseYCbCr(buf, lumaStrength, chromaStrength);
    unlockBitmap(env, bitmap);
    LOGI("nativeDenoiseYCbCr complete");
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

// ---- nativeYuv420ToRgba ---------------------------------------------------
JNIEXPORT void JNICALL
Java_com_hypercam_processing_NativeProcessor_nativeYuv420ToRgba(
        JNIEnv* env, jobject /*thiz*/,
        jobject yBuffer, jobject uBuffer, jobject vBuffer,
        jint yOffset, jint uOffset, jint vOffset,
        jint yStride, jint uStride, jint vStride,
        jint uPixelStride, jint vPixelStride,
        jint width, jint height, jobject outBitmap) {

    const auto* yBase = static_cast<const uint8_t*>(env->GetDirectBufferAddress(yBuffer));
    const auto* uBase = static_cast<const uint8_t*>(env->GetDirectBufferAddress(uBuffer));
    const auto* vBase = static_cast<const uint8_t*>(env->GetDirectBufferAddress(vBuffer));
    if (!yBase || !uBase || !vBase) {
        LOGE("nativeYuv420ToRgba: non-direct ByteBuffer passed");
        return;
    }

    hypercam::ImageBuffer outBuf{};
    if (!lockBitmap(env, outBitmap, outBuf)) return;

    hypercam::yuv420ToRgba(
        yBase + yOffset, uBase + uOffset, vBase + vOffset,
        static_cast<int>(yStride), static_cast<int>(uStride), static_cast<int>(vStride),
        static_cast<int>(uPixelStride), static_cast<int>(vPixelStride),
        static_cast<int>(width), static_cast<int>(height),
        outBuf
    );

    unlockBitmap(env, outBitmap);
}

// ---- nativeTemporalSpatialDenoise -----------------------------------------
JNIEXPORT void JNICALL
Java_com_hypercam_processing_NativeProcessor_nativeTemporalSpatialDenoise(
        JNIEnv* env, jobject /*thiz*/,
        jobjectArray bitmaps, jobject output,
        jfloat lumaStrength, jfloat chromaStrength) {

    jint count = env->GetArrayLength(bitmaps);
    if (count <= 0) return;

    hypercam::ImageBuffer outBuf{};
    if (!lockBitmap(env, output, outBuf)) return;

    std::vector<jobject> frameBitmaps(static_cast<size_t>(count));
    std::vector<hypercam::ImageBuffer> frameBufs(static_cast<size_t>(count));
    bool allLocked = true;

    for (int i = 0; i < count; ++i) {
        frameBitmaps[i] = env->GetObjectArrayElement(bitmaps, i);
        if (!frameBitmaps[i] || !lockBitmap(env, frameBitmaps[i], frameBufs[i])) {
            allLocked = false;
            for (int j = 0; j < i; ++j) unlockBitmap(env, frameBitmaps[j]);
            break;
        }
    }

    if (allLocked) {
        hypercam::temporalSpatialDenoise(
            frameBufs.data(), count, outBuf,
            static_cast<float>(lumaStrength), static_cast<float>(chromaStrength)
        );
        for (int i = 0; i < count; ++i) unlockBitmap(env, frameBitmaps[i]);
    }

    unlockBitmap(env, output);
}

// ---- nativeApplyHyperOsToneAndColor ---------------------------------------
JNIEXPORT void JNICALL
Java_com_hypercam_processing_NativeProcessor_nativeApplyHyperOsToneAndColor(
        JNIEnv* env, jobject /*thiz*/,
        jobject bitmap,
        jfloat hdrStrength, jfloat contrast, jfloat saturation, jfloat clarity) {

    hypercam::ImageBuffer buf{};
    if (!lockBitmap(env, bitmap, buf)) return;

    hypercam::applyHyperOsToneAndColor(
        buf,
        static_cast<float>(hdrStrength),
        static_cast<float>(contrast),
        static_cast<float>(saturation),
        static_cast<float>(clarity)
    );

    unlockBitmap(env, bitmap);
}

// ---- nativeApplyProgressiveBokeh ------------------------------------------
JNIEXPORT void JNICALL
Java_com_hypercam_processing_NativeProcessor_nativeApplyProgressiveBokeh(
        JNIEnv* env, jobject /*thiz*/,
        jobject bitmap,
        jfloatArray depthMap, jint depthW, jint depthH,
        jfloatArray subjMask, jint maskW, jint maskH,
        jfloat focalDepth, jfloat blurStrength, jfloat ambientLightFactor) {

    hypercam::ImageBuffer buf{};
    if (!lockBitmap(env, bitmap, buf)) return;

    jfloat* dPtr = env->GetFloatArrayElements(depthMap, nullptr);
    jfloat* mPtr = env->GetFloatArrayElements(subjMask, nullptr);

    if (dPtr && mPtr) {
        hypercam::applyProgressiveBokeh(
            buf,
            dPtr, static_cast<int>(depthW), static_cast<int>(depthH),
            mPtr, static_cast<int>(maskW), static_cast<int>(maskH),
            static_cast<float>(focalDepth),
            static_cast<float>(blurStrength),
            static_cast<float>(ambientLightFactor)
        );
    }

    if (mPtr) env->ReleaseFloatArrayElements(subjMask, mPtr, JNI_ABORT);
    if (dPtr) env->ReleaseFloatArrayElements(depthMap, dPtr, JNI_ABORT);
    unlockBitmap(env, bitmap);
}

// ---- nativeAlignAndFuseFrames ---------------------------------------------
JNIEXPORT void JNICALL
Java_com_hypercam_processing_NativeProcessor_nativeAlignAndFuseFrames(
        JNIEnv* env, jobject /*thiz*/,
        jobjectArray bitmaps, jobject output,
        jfloat lumaStrength, jfloat chromaStrength) {

    jint count = env->GetArrayLength(bitmaps);
    if (count <= 0) return;

    hypercam::ImageBuffer outBuf{};
    if (!lockBitmap(env, output, outBuf)) return;

    std::vector<jobject> frameBitmaps(static_cast<size_t>(count));
    std::vector<hypercam::ImageBuffer> frameBufs(static_cast<size_t>(count));
    bool allLocked = true;

    for (int i = 0; i < count; ++i) {
        frameBitmaps[i] = env->GetObjectArrayElement(bitmaps, i);
        if (!frameBitmaps[i] || !lockBitmap(env, frameBitmaps[i], frameBufs[i])) {
            allLocked = false;
            for (int j = 0; j < i; ++j) unlockBitmap(env, frameBitmaps[j]);
            break;
        }
        if (frameBufs[i].width != outBuf.width || frameBufs[i].height != outBuf.height) {
            // Dimension mismatch: skip this frame rather than fuse garbage.
            unlockBitmap(env, frameBitmaps[i]);
            frameBitmaps[i] = nullptr;
        }
    }

    if (allLocked) {
        hypercam::alignAndFuseFrames(
            frameBufs.data(), count, outBuf,
            static_cast<float>(lumaStrength), static_cast<float>(chromaStrength)
        );
        for (int i = 0; i < count; ++i)
            if (frameBitmaps[i]) unlockBitmap(env, frameBitmaps[i]);
    }

    unlockBitmap(env, output);
}

// ---- nativeChromaDenoiseNoTint --------------------------------------------
JNIEXPORT void JNICALL
Java_com_hypercam_processing_NativeProcessor_nativeChromaDenoiseNoTint(
        JNIEnv* env, jobject /*thiz*/,
        jobject bitmap, jfloat strength) {

    hypercam::ImageBuffer buf{};
    if (!lockBitmap(env, bitmap, buf)) return;
    hypercam::chromaDenoiseNoTint(buf, static_cast<float>(strength));
    unlockBitmap(env, bitmap);
}

// ---- nativeApplyHighlightRecoveryTone -------------------------------------
JNIEXPORT void JNICALL
Java_com_hypercam_processing_NativeProcessor_nativeApplyHighlightRecoveryTone(
        JNIEnv* env, jobject /*thiz*/,
        jobject bitmap,
        jfloat hdrStrength, jfloat contrast, jfloat saturation, jfloat clarity) {

    hypercam::ImageBuffer buf{};
    if (!lockBitmap(env, bitmap, buf)) return;
    hypercam::applyHighlightRecoveryTone(
        buf, static_cast<float>(hdrStrength), static_cast<float>(contrast),
        static_cast<float>(saturation), static_cast<float>(clarity)
    );
    unlockBitmap(env, bitmap);
}

// ---- nativeApplySkinToneAwareColor ----------------------------------------
JNIEXPORT void JNICALL
Java_com_hypercam_processing_NativeProcessor_nativeApplySkinToneAwareColor(
        JNIEnv* env, jobject /*thiz*/,
        jobject bitmap, jfloat saturation, jfloat contrast) {

    hypercam::ImageBuffer buf{};
    if (!lockBitmap(env, bitmap, buf)) return;
    hypercam::applySkinToneAwareColor(buf, static_cast<float>(saturation), static_cast<float>(contrast));
    unlockBitmap(env, bitmap);
}

} // extern "C"
