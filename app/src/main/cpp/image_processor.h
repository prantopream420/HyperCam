#ifndef HYPERCAM_IMAGE_PROCESSOR_H
#define HYPERCAM_IMAGE_PROCESSOR_H

#include <cstdint>

namespace hypercam {

// Raw pixel buffer – works with RGBA_8888 bitmaps from Android.
struct ImageBuffer {
    uint8_t* data;
    int      width;
    int      height;
    int      stride;   // row stride in bytes
    int      format;   // ANDROID_BITMAP_FORMAT_RGBA_8888 == 1
};

// 3-D colour look-up table (size x size x size x 3 floats, typically 33x33x33).
struct LutTable {
    float* data;       // R,G,B triplets stored linearly [size * size * size * 3]
    int    size;       // dimension of the cube (e.g. 33)
};

// Every tuneable knob exposed to the Java layer.
struct ProcessingParams {
    float brightness;       // [-1, 1]
    float contrast;         // [ 0, 3]  1 = neutral
    float saturation;       // [ 0, 3]  1 = neutral
    float sharpness;        // [ 0, 5]
    float noiseReduction;   // [ 0, 1]
    float temperature;      // [-1, 1]  warm / cool shift
    float tint;             // [-1, 1]  green / magenta shift
    float vignetteStrength; // [ 0, 1]
};

// ---- Processing functions (operate in-place unless noted) ----

void applyLut3D(ImageBuffer& img, const LutTable& lut);

void applyToneMapping(ImageBuffer& img, const ProcessingParams& params);

void applyNoiseReduction(ImageBuffer& img, float strength);

void denoiseYCbCr(ImageBuffer& img, float lumaStrength, float chromaStrength);

void applySharpen(ImageBuffer& img, float strength);

void applyVignette(ImageBuffer& img, float strength);

void applyLeicaLook(ImageBuffer& img, int lookType);

void blendFrames(ImageBuffer* frames, int count, ImageBuffer& output);

void computeEdgeMap(const ImageBuffer& img, ImageBuffer& edges, float threshold);

void yuv420ToRgba(
    const uint8_t* yData, const uint8_t* uData, const uint8_t* vData,
    int yStride, int uStride, int vStride,
    int uPixelStride, int vPixelStride,
    int width, int height,
    ImageBuffer& outRgba
);

void temporalSpatialDenoise(
    ImageBuffer* frames,
    int count,
    ImageBuffer& output,
    float lumaStrength,
    float chromaStrength
);

void applyHyperOsToneAndColor(
    ImageBuffer& img,
    float hdrStrength,
    float contrast,
    float saturation,
    float clarity
);

void applyProgressiveBokeh(
    ImageBuffer& img,
    const float* depthMap, int depthW, int depthH,
    const float* subjMask, int maskW, int maskH,
    float focalDepth,
    float blurStrength,
    float ambientLightFactor
);

// ---- v1.4.0 "Strong Image Engine" additions ------------------------------

// Global alignment + multi-frame fusion with ghost rejection.
// Estimates a per-frame translation (dx,dy) relative to the reference frame
// using a coarse luminance search, then fuses [count] frames with
// exposure-aware (Mertens) + motion-adaptive weights. Handles both
// same-exposure burst stacks and true EV brackets.
void alignAndFuseFrames(
    ImageBuffer* frames,
    int count,
    ImageBuffer& output,
    float lumaStrength,
    float chromaStrength
);

// Zero-tint chroma denoise: strong chroma-plane filtering with luma guidance
// and a deep-shadow chroma gate so no colour blotches or tint remain.
void chromaDenoiseNoTint(ImageBuffer& img, float strength);

// Highlight-recovery aware tone curve. Recovers clipped highlights from the
// green channel, applies a filmic shoulder, and lifts midtones without lifting
// the noise floor in deep shadows (authenticity preserving).
void applyHighlightRecoveryTone(
    ImageBuffer& img,
    float hdrStrength,
    float contrast,
    float saturation,
    float clarity
);

// South-Asian skin-tone aware saturation & contrast. Protects skin-hue pixels
// from over-saturation so faces keep natural, even tone while the rest of the
// scene stays vivid and clean.
void applySkinToneAwareColor(
    ImageBuffer& img,
    float saturation,
    float contrast
);

} // namespace hypercam

#endif // HYPERCAM_IMAGE_PROCESSOR_H
