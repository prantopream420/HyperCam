#include "image_processor.h"

#include <algorithm>
#include <cmath>
#include <cstdlib>
#include <cstring>
#include <vector>

namespace hypercam {

// ───────────────────────── helpers ─────────────────────────

static inline float clampf(float v, float lo, float hi) {
    return v < lo ? lo : (v > hi ? hi : v);
}

static inline uint8_t to_u8(float v) {
    return static_cast<uint8_t>(clampf(v, 0.0f, 255.0f) + 0.5f);
}

static inline float from_u8(uint8_t v) {
    return static_cast<float>(v);
}

// ──────────────────── 1. applyLut3D ────────────────────────

void applyLut3D(ImageBuffer& img, const LutTable& lut) {
    if (!img.data || !lut.data || lut.size < 2) return;

    const int   N    = lut.size;
    const float maxI = static_cast<float>(N - 1);

    for (int y = 0; y < img.height; ++y) {
        uint8_t* row = img.data + y * img.stride;
        for (int x = 0; x < img.width; ++x) {
            uint8_t* px = row + x * 4; // RGBA

            // Normalise to [0, N-1]
            float rF = from_u8(px[0]) / 255.0f * maxI;
            float gF = from_u8(px[1]) / 255.0f * maxI;
            float bF = from_u8(px[2]) / 255.0f * maxI;

            int r0 = std::min(static_cast<int>(rF), N - 2);
            int g0 = std::min(static_cast<int>(gF), N - 2);
            int b0 = std::min(static_cast<int>(bF), N - 2);
            int r1 = r0 + 1;
            int g1 = g0 + 1;
            int b1 = b0 + 1;

            float dr = rF - r0;
            float dg = gF - g0;
            float db = bF - b0;

            // Trilinear interpolation over the 8 cube corners.
            auto idx = [&](int ri, int gi, int bi) -> const float* {
                return lut.data + ((ri * N + gi) * N + bi) * 3;
            };

            const float* c000 = idx(r0, g0, b0);
            const float* c001 = idx(r0, g0, b1);
            const float* c010 = idx(r0, g1, b0);
            const float* c011 = idx(r0, g1, b1);
            const float* c100 = idx(r1, g0, b0);
            const float* c101 = idx(r1, g0, b1);
            const float* c110 = idx(r1, g1, b0);
            const float* c111 = idx(r1, g1, b1);

            for (int ch = 0; ch < 3; ++ch) {
                float c00 = c000[ch] * (1.0f - db) + c001[ch] * db;
                float c01 = c010[ch] * (1.0f - db) + c011[ch] * db;
                float c10 = c100[ch] * (1.0f - db) + c101[ch] * db;
                float c11 = c110[ch] * (1.0f - db) + c111[ch] * db;

                float c0 = c00 * (1.0f - dg) + c01 * dg;
                float c1 = c10 * (1.0f - dg) + c11 * dg;

                float val = c0 * (1.0f - dr) + c1 * dr;
                px[ch] = to_u8(val * 255.0f);
            }
            // alpha untouched
        }
    }
}

// ──────────────────── 2. applyToneMapping ──────────────────

void applyToneMapping(ImageBuffer& img, const ProcessingParams& params) {
    if (!img.data) return;

    // Pre-compute contrast LUT (gamma-aware) and brightness offset.
    const float brightness = params.brightness * 255.0f;    // [-255, 255]
    const float contrast   = params.contrast;               // 1 = neutral
    const float saturation = params.saturation;             // 1 = neutral
    const float tempShift  = params.temperature * 30.0f;    // channel offset
    const float tintShift  = params.tint       * 20.0f;

    // Build a per-channel LUT for brightness + contrast (fast path).
    uint8_t contrastLut[256];
    for (int i = 0; i < 256; ++i) {
        float v = from_u8(static_cast<uint8_t>(i));
        v += brightness;
        v = ((v - 128.0f) * contrast) + 128.0f;
        contrastLut[i] = to_u8(v);
    }

    for (int y = 0; y < img.height; ++y) {
        uint8_t* row = img.data + y * img.stride;
        for (int x = 0; x < img.width; ++x) {
            uint8_t* px = row + x * 4;

            // --- brightness + contrast via LUT ---
            float r = from_u8(contrastLut[px[0]]);
            float g = from_u8(contrastLut[px[1]]);
            float b = from_u8(contrastLut[px[2]]);

            // --- white-balance: temperature (R-B axis) + tint (G axis) ---
            r += tempShift;
            b -= tempShift;
            g += tintShift;

            // --- saturation (fast luminance-based) ---
            float lum = 0.2126f * r + 0.7152f * g + 0.0722f * b;
            r = lum + saturation * (r - lum);
            g = lum + saturation * (g - lum);
            b = lum + saturation * (b - lum);

            px[0] = to_u8(r);
            px[1] = to_u8(g);
            px[2] = to_u8(b);
        }
    }
}

// ──────────────────── 3. applyNoiseReduction ───────────────
// Bilateral filter: spatial Gaussian + range (intensity) Gaussian.

void applyNoiseReduction(ImageBuffer& img, float strength) {
    if (!img.data || strength <= 0.0f) return;

    const int radius = 3; // 7x7 kernel
    const float sigmaS = 2.0f;                           // spatial sigma
    const float sigmaR = 10.0f + strength * 60.0f;       // range sigma
    const float invSigmaS2 = -0.5f / (sigmaS * sigmaS);
    const float invSigmaR2 = -0.5f / (sigmaR * sigmaR);

    // Pre-compute spatial weights.
    float spatialW[2 * radius + 1][2 * radius + 1];
    for (int dy = -radius; dy <= radius; ++dy)
        for (int dx = -radius; dx <= radius; ++dx)
            spatialW[dy + radius][dx + radius] =
                std::exp((dx * dx + dy * dy) * invSigmaS2);

    // Work on a copy so reads are not polluted by in-place writes.
    const size_t bufSize = static_cast<size_t>(img.height) * img.stride;
    std::vector<uint8_t> copy(img.data, img.data + bufSize);

    for (int y = 0; y < img.height; ++y) {
        uint8_t* outRow = img.data + y * img.stride;
        for (int x = 0; x < img.width; ++x) {
            const uint8_t* cPx = copy.data() + y * img.stride + x * 4;
            float sumR = 0, sumG = 0, sumB = 0, wSum = 0;

            for (int dy = -radius; dy <= radius; ++dy) {
                int ny = y + dy;
                if (ny < 0 || ny >= img.height) continue;
                for (int dx = -radius; dx <= radius; ++dx) {
                    int nx = x + dx;
                    if (nx < 0 || nx >= img.width) continue;

                    const uint8_t* nPx = copy.data() + ny * img.stride + nx * 4;

                    float diffR = from_u8(nPx[0]) - from_u8(cPx[0]);
                    float diffG = from_u8(nPx[1]) - from_u8(cPx[1]);
                    float diffB = from_u8(nPx[2]) - from_u8(cPx[2]);
                    float rangeDist = diffR * diffR + diffG * diffG + diffB * diffB;

                    float w = spatialW[dy + radius][dx + radius]
                            * std::exp(rangeDist * invSigmaR2);

                    sumR += from_u8(nPx[0]) * w;
                    sumG += from_u8(nPx[1]) * w;
                    sumB += from_u8(nPx[2]) * w;
                    wSum += w;
                }
            }

            uint8_t* oPx = outRow + x * 4;
            if (wSum > 0.0f) {
                oPx[0] = to_u8(sumR / wSum);
                oPx[1] = to_u8(sumG / wSum);
                oPx[2] = to_u8(sumB / wSum);
            }
            // alpha untouched
        }
    }
}

// ──────────────────── 4. applySharpen ──────────────────────
// Unsharp mask: sharp = original + alpha * (original – blurred)

void applySharpen(ImageBuffer& img, float strength) {
    if (!img.data || strength <= 0.0f) return;

    const int radius = 1; // 3x3 Gaussian blur kernel
    // 3x3 Gaussian weights (sigma ~0.85).
    static const float kernel[3][3] = {
        {1.0f / 16, 2.0f / 16, 1.0f / 16},
        {2.0f / 16, 4.0f / 16, 2.0f / 16},
        {1.0f / 16, 2.0f / 16, 1.0f / 16}
    };

    const size_t bufSize = static_cast<size_t>(img.height) * img.stride;
    std::vector<uint8_t> copy(img.data, img.data + bufSize);

    for (int y = 0; y < img.height; ++y) {
        uint8_t* outRow = img.data + y * img.stride;
        for (int x = 0; x < img.width; ++x) {
            float blurR = 0, blurG = 0, blurB = 0;

            for (int dy = -radius; dy <= radius; ++dy) {
                int ny = std::min(std::max(y + dy, 0), img.height - 1);
                for (int dx = -radius; dx <= radius; ++dx) {
                    int nx = std::min(std::max(x + dx, 0), img.width - 1);
                    const uint8_t* nPx = copy.data() + ny * img.stride + nx * 4;
                    float w = kernel[dy + radius][dx + radius];
                    blurR += from_u8(nPx[0]) * w;
                    blurG += from_u8(nPx[1]) * w;
                    blurB += from_u8(nPx[2]) * w;
                }
            }

            const uint8_t* oPx = copy.data() + y * img.stride + x * 4;
            float origR = from_u8(oPx[0]);
            float origG = from_u8(oPx[1]);
            float origB = from_u8(oPx[2]);

            uint8_t* dPx = outRow + x * 4;
            dPx[0] = to_u8(origR + strength * (origR - blurR));
            dPx[1] = to_u8(origG + strength * (origG - blurG));
            dPx[2] = to_u8(origB + strength * (origB - blurB));
        }
    }
}

// ──────────────────── 5. applyVignette ─────────────────────
// cos^4 radial falloff from centre.

void applyVignette(ImageBuffer& img, float strength) {
    if (!img.data || strength <= 0.0f) return;

    const float cx = img.width  * 0.5f;
    const float cy = img.height * 0.5f;
    // maxR = distance from centre to a corner.
    const float maxR = std::sqrt(cx * cx + cy * cy);
    const float invMaxR = 1.0f / maxR;

    for (int y = 0; y < img.height; ++y) {
        uint8_t* row = img.data + y * img.stride;
        float dy = y - cy;
        for (int x = 0; x < img.width; ++x) {
            float dx = x - cx;
            float r  = std::sqrt(dx * dx + dy * dy) * invMaxR; // [0, 1]

            // cos^4 fall-off, mixed with original by strength.
            float cosVal  = std::cos(r * 1.5707963f); // pi/2
            float falloff = cosVal * cosVal * cosVal * cosVal;
            float factor  = 1.0f - strength * (1.0f - falloff);

            uint8_t* px = row + x * 4;
            px[0] = to_u8(from_u8(px[0]) * factor);
            px[1] = to_u8(from_u8(px[1]) * factor);
            px[2] = to_u8(from_u8(px[2]) * factor);
        }
    }
}

// ──────────────────── 6. applyLeicaLook ────────────────────
// Predefined tone curves + saturation + tint matching ImageProcessor.LeicaLook IDs:
// 0 = NATURAL, 1 = VIVID, 2 = LEICA_CLASSIC, 3 = LEICA_MONOCHROM,
// 4 = LEICA_CHROME, 5 = LEICA_WARM

// Balanced film curve: optional gentle shadow lift, gamma contrast, and
// smooth highlight shoulder roll-off above 0.78 without brightening midtones.
static inline float filmCurve(float v, float shadowLift, float gamma,
                              float highlightRoll) {
    v = clampf(v, 0.0f, 1.0f);
    if (shadowLift > 0.0f) {
        v = shadowLift * (1.0f - v) * (1.0f - v) + v;
    }
    if (gamma != 1.0f) {
        v = std::pow(v, gamma);
    }
    if (highlightRoll > 0.0f && v > 0.78f) {
        float excess = v - 0.78f;
        float compressed = excess / (1.0f + highlightRoll * excess * 4.0f);
        v = 0.78f + compressed;
    }
    return clampf(v, 0.0f, 1.0f);
}

void applyLeicaLook(ImageBuffer& img, int lookType) {
    if (!img.data) return;

    struct LeicaPreset {
        float shadowLift;
        float gamma;
        float hlRoll;
        float satMul;
        float rOff, gOff, bOff;
        bool  mono;
    };

    static const LeicaPreset presets[6] = {
        // 0 - NATURAL: true-to-life exposure, no artificial brightening
        {0.00f, 1.00f, 0.08f, 1.00f,  0.0f,  0.0f,  0.0f, false},
        // 1 - VIVID: punchy contrast & vibrant colors
        {0.00f, 1.06f, 0.15f, 1.30f,  3.0f,  0.0f, -2.0f, false},
        // 2 - LEICA_CLASSIC: rich filmic contrast, slightly warm midtones
        {0.015f, 1.08f, 0.22f, 0.92f,  3.0f,  1.0f, -3.0f, false},
        // 3 - LEICA_MONOCHROM: silver-halide high-contrast B&W
        {0.01f, 1.12f, 0.20f, 0.00f,  0.0f,  0.0f,  0.0f, true },
        // 4 - LEICA_CHROME: cool-teal shadows, muted saturation
        {0.02f, 1.04f, 0.25f, 0.80f, -4.0f,  2.0f,  5.0f, false},
        // 5 - LEICA_WARM: golden hour warmth
        {0.01f, 1.00f, 0.12f, 1.08f,  8.0f,  2.0f, -8.0f, false},
    };

    int idx = std::min(std::max(lookType, 0), 5);
    const LeicaPreset& p = presets[idx];

    // Fast skip for NATURAL if only subtle highlight roll-off isn't needed
    uint8_t curveLut[3][256];
    for (int i = 0; i < 256; ++i) {
        float v = i / 255.0f;
        float curved = filmCurve(v, p.shadowLift, p.gamma, p.hlRoll);
        curveLut[0][i] = to_u8(curved * 255.0f + p.rOff);
        curveLut[1][i] = to_u8(curved * 255.0f + p.gOff);
        curveLut[2][i] = to_u8(curved * 255.0f + p.bOff);
    }

    for (int y = 0; y < img.height; ++y) {
        uint8_t* row = img.data + y * img.stride;
        for (int x = 0; x < img.width; ++x) {
            uint8_t* px = row + x * 4;

            float r = from_u8(curveLut[0][px[0]]);
            float g = from_u8(curveLut[1][px[1]]);
            float b = from_u8(curveLut[2][px[2]]);

            // Saturation adjustment (or full desat for Monochrom).
            float lum = 0.2126f * r + 0.7152f * g + 0.0722f * b;
            if (p.mono) {
                px[0] = to_u8(lum);
                px[1] = to_u8(lum);
                px[2] = to_u8(lum);
            } else {
                px[0] = to_u8(lum + p.satMul * (r - lum));
                px[1] = to_u8(lum + p.satMul * (g - lum));
                px[2] = to_u8(lum + p.satMul * (b - lum));
            }
        }
    }
}

// ──────────────────── 7. blendFrames ───────────────────────
// Weighted-average multi-frame blend (exposure-weight favours
// mid-tones for HDR / night-mode stacking).

void blendFrames(ImageBuffer* frames, int count, ImageBuffer& output) {
    if (!frames || count <= 0 || !output.data) return;

    // For each pixel accumulate weighted sums.
    for (int y = 0; y < output.height; ++y) {
        uint8_t* outRow = output.data + y * output.stride;
        for (int x = 0; x < output.width; ++x) {
            float sumR = 0, sumG = 0, sumB = 0, wTotal = 0;

            for (int f = 0; f < count; ++f) {
                if (!frames[f].data) continue;
                if (y >= frames[f].height || x >= frames[f].width) continue;

                const uint8_t* px =
                    frames[f].data + y * frames[f].stride + x * 4;

                float r = from_u8(px[0]);
                float g = from_u8(px[1]);
                float b = from_u8(px[2]);

                // Exposure weight: Gaussian centred at 128 (mid-tones).
                float lum = 0.2126f * r + 0.7152f * g + 0.0722f * b;
                float diff = (lum - 128.0f) / 80.0f;
                float w = std::exp(-0.5f * diff * diff);

                sumR += r * w;
                sumG += g * w;
                sumB += b * w;
                wTotal += w;
            }

            uint8_t* oPx = outRow + x * 4;
            if (wTotal > 0.0f) {
                oPx[0] = to_u8(sumR / wTotal);
                oPx[1] = to_u8(sumG / wTotal);
                oPx[2] = to_u8(sumB / wTotal);
            } else {
                oPx[0] = oPx[1] = oPx[2] = 0;
            }
            oPx[3] = 255; // fully opaque
        }
    }
}

// ──────────────────── 8. computeEdgeMap ────────────────────
// Sobel 3x3 edge detection for focus-peaking overlay.

void computeEdgeMap(const ImageBuffer& img, ImageBuffer& edges,
                    float threshold) {
    if (!img.data || !edges.data) return;

    // Sobel kernels
    static const int Gx[3][3] = {{-1, 0, 1}, {-2, 0, 2}, {-1, 0, 1}};
    static const int Gy[3][3] = {{-1, -2, -1}, { 0,  0,  0}, { 1,  2,  1}};

    const float thresh2 = threshold * threshold; // compare squared magnitude

    for (int y = 0; y < img.height; ++y) {
        uint8_t* outRow = edges.data + y * edges.stride;
        for (int x = 0; x < img.width; ++x) {
            float gxSum = 0, gySum = 0;

            for (int ky = -1; ky <= 1; ++ky) {
                int ny = std::min(std::max(y + ky, 0), img.height - 1);
                for (int kx = -1; kx <= 1; ++kx) {
                    int nx = std::min(std::max(x + kx, 0), img.width - 1);
                    const uint8_t* px =
                        img.data + ny * img.stride + nx * 4;

                    // Use luminance for edge detection.
                    float lum = 0.2126f * from_u8(px[0])
                              + 0.7152f * from_u8(px[1])
                              + 0.0722f * from_u8(px[2]);

                    gxSum += lum * Gx[ky + 1][kx + 1];
                    gySum += lum * Gy[ky + 1][kx + 1];
                }
            }

            float mag2 = gxSum * gxSum + gySum * gySum;
            uint8_t edge = (mag2 >= thresh2) ? 255 : 0;

            uint8_t* oPx = outRow + x * 4;
            oPx[0] = edge;
            oPx[1] = edge;
            oPx[2] = edge;
            oPx[3] = 255;
        }
    }
}

// ──────────────────── 9. yuv420ToRgba ──────────────────────

void yuv420ToRgba(
    const uint8_t* yData, const uint8_t* uData, const uint8_t* vData,
    int yStride, int uStride, int vStride,
    int uPixelStride, int vPixelStride,
    int width, int height,
    ImageBuffer& outRgba
) {
    if (!yData || !uData || !vData || !outRgba.data) return;
    const int w = std::min(width, outRgba.width);
    const int h = std::min(height, outRgba.height);

    for (int y = 0; y < h; ++y) {
        const uint8_t* yRow = yData + y * yStride;
        const int uvY = y >> 1;
        const uint8_t* uRow = uData + uvY * uStride;
        const uint8_t* vRow = vData + uvY * vStride;
        uint8_t* dstRow = outRgba.data + y * outRgba.stride;

        for (int x = 0; x < w; ++x) {
            const int halfX = x >> 1;
            const float yVal = static_cast<float>(yRow[x]);
            const float uVal = static_cast<float>(uRow[halfX * uPixelStride]) - 128.0f;
            const float vVal = static_cast<float>(vRow[halfX * vPixelStride]) - 128.0f;

            const float r = yVal + 1.402f * vVal;
            const float g = yVal - 0.344136f * uVal - 0.714136f * vVal;
            const float b = yVal + 1.772f * uVal;

            uint8_t* px = dstRow + x * 4;
            px[0] = to_u8(r);
            px[1] = to_u8(g);
            px[2] = to_u8(b);
            px[3] = 255;
        }
    }
}

// ──────────────────── 10. temporalSpatialDenoise ───────────

// Helper: compute exposure-normalized coarse luminance map for fast alignment
static void buildCoarseLuma(
    const ImageBuffer& img,
    int dsW, int dsH,
    float expScale,
    std::vector<float>& outLuma
) {
    outLuma.resize(static_cast<size_t>(dsW) * dsH);
    const float sx = static_cast<float>(img.width) / dsW;
    const float sy = static_cast<float>(img.height) / dsH;
    for (int y = 0; y < dsH; ++y) {
        int iy = std::min(static_cast<int>(y * sy), img.height - 1);
        const uint8_t* row = img.data + iy * img.stride;
        for (int x = 0; x < dsW; ++x) {
            int ix = std::min(static_cast<int>(x * sx), img.width - 1);
            const uint8_t* px = row + ix * 4;
            float lum = 0.299f * px[0] + 0.587f * px[1] + 0.114f * px[2];
            outLuma[static_cast<size_t>(y) * dsW + x] = clampf(lum * expScale, 0.0f, 255.0f);
        }
    }
}

// Helper: compute Laplacian sharpness score on a coarse grid
static float computeSharpnessScore(const ImageBuffer& img) {
    const int stepX = std::max(2, img.width / 48);
    const int stepY = std::max(2, img.height / 48);
    double sumLap = 0.0;
    int samples = 0;
    for (int y = stepY; y < img.height - stepY; y += stepY) {
        const uint8_t* rC = img.data + y * img.stride;
        const uint8_t* rU = img.data + (y - 1) * img.stride;
        const uint8_t* rD = img.data + (y + 1) * img.stride;
        for (int x = stepX; x < img.width - stepX; x += stepX) {
            auto lum = [](const uint8_t* p) -> float {
                return 0.299f * p[0] + 0.587f * p[1] + 0.114f * p[2];
            };
            float c = lum(rC + x * 4);
            float lap = std::abs(4.0f * c - lum(rC + (x - 1) * 4) - lum(rC + (x + 1) * 4)
                                 - lum(rU + x * 4) - lum(rD + x * 4));
            sumLap += lap;
            ++samples;
        }
    }
    return static_cast<float>(sumLap / std::max(1, samples));
}

// Helper: estimate global (dx, dy) shift in full-res pixels using coarse luma pyramid
static void estimateGlobalShift(
    const std::vector<float>& refLuma,
    const std::vector<float>& curLuma,
    int dsW, int dsH,
    int fullW, int fullH,
    const ImageBuffer& refImg,
    const ImageBuffer& curImg,
    float expScale,
    int& outDx, int& outDy
) {
    const int maxCoarse = 8; // +/- 8 coarse pixels (~+/- 64 full-res pixels)
    int bestCx = 0, bestCy = 0;
    double bestSad = 1e18;

    // Coarse 2-step search
    for (int dy = -maxCoarse; dy <= maxCoarse; dy += 2) {
        for (int dx = -maxCoarse; dx <= maxCoarse; dx += 2) {
            double sad = 0.0;
            int cnt = 0;
            for (int y = maxCoarse; y < dsH - maxCoarse; y += 2) {
                const float* rRow = refLuma.data() + y * dsW;
                const float* cRow = curLuma.data() + (y + dy) * dsW + dx;
                for (int x = maxCoarse; x < dsW - maxCoarse; x += 2) {
                    sad += std::abs(rRow[x] - cRow[x]);
                    ++cnt;
                }
            }
            if (cnt > 0 && sad / cnt < bestSad) {
                bestSad = sad / cnt;
                bestCx = dx;
                bestCy = dy;
            }
        }
    }

    // Refine +/- 1 in coarse space
    int rCx = bestCx, rCy = bestCy;
    for (int dy = bestCy - 1; dy <= bestCy + 1; ++dy) {
        for (int dx = bestCx - 1; dx <= bestCx + 1; ++dx) {
            double sad = 0.0;
            int cnt = 0;
            for (int y = maxCoarse; y < dsH - maxCoarse; ++y) {
                int ny = clampf(static_cast<float>(y + dy), 0.0f, static_cast<float>(dsH - 1));
                const float* rRow = refLuma.data() + y * dsW;
                const float* cRow = curLuma.data() + ny * dsW;
                for (int x = maxCoarse; x < dsW - maxCoarse; ++x) {
                    int nx = std::min(std::max(x + dx, 0), dsW - 1);
                    sad += std::abs(rRow[x] - cRow[nx]);
                    ++cnt;
                }
            }
            if (cnt > 0 && sad / cnt < bestSad) {
                bestSad = sad / cnt;
                rCx = dx;
                rCy = dy;
            }
        }
    }

    int approxDx = static_cast<int>(rCx * (static_cast<float>(fullW) / dsW));
    int approxDy = static_cast<int>(rCy * (static_cast<float>(fullH) / dsH));

    // Fine +/- 4 full-res pixel refinement on strided grid
    const int stepX = std::max(4, fullW / 64);
    const int stepY = std::max(4, fullH / 64);
    int bestFx = approxDx, bestFy = approxDy;
    double bestFullSad = 1e18;
    const int margin = 24;
    for (int dy = approxDy - 4; dy <= approxDy + 4; dy += 2) {
        for (int dx = approxDx - 4; dx <= approxDx + 4; dx += 2) {
            double sad = 0.0;
            int cnt = 0;
            for (int y = margin; y < fullH - margin; y += stepY) {
                int cy = std::min(std::max(y + dy, 0), fullH - 1);
                const uint8_t* rRow = refImg.data + y * refImg.stride;
                const uint8_t* cRow = curImg.data + cy * curImg.stride;
                for (int x = margin; x < fullW - margin; x += stepX) {
                    int cx = std::min(std::max(x + dx, 0), fullW - 1);
                    const uint8_t* rp = rRow + x * 4;
                    const uint8_t* cp = cRow + cx * 4;
                    float rl = 0.299f * rp[0] + 0.587f * rp[1] + 0.114f * rp[2];
                    float cl = clampf((0.299f * cp[0] + 0.587f * cp[1] + 0.114f * cp[2]) * expScale, 0.0f, 255.0f);
                    sad += std::abs(rl - cl);
                    ++cnt;
                }
            }
            if (cnt > 0 && sad / cnt < bestFullSad) {
                bestFullSad = sad / cnt;
                bestFx = dx;
                bestFy = dy;
            }
        }
    }
    outDx = bestFx;
    outDy = bestFy;
}

void temporalSpatialDenoise(
    ImageBuffer* frames,
    int count,
    ImageBuffer& output,
    float lumaStrength,
    float chromaStrength
) {
    if (!frames || count <= 0 || !output.data) return;

    const int w = output.width;
    const int h = output.height;
    const size_t nPx = static_cast<size_t>(w) * h;

    // 1. Multi-frame HDR exposure fusion + aligned motion-adaptive temporal denoising
    if (count == 1) {
        if (frames[0].data != output.data) {
            for (int y = 0; y < h; ++y) {
                std::memcpy(output.data + y * output.stride,
                            frames[0].data + y * frames[0].stride,
                            static_cast<size_t>(w) * 4);
            }
        }
    } else {
        std::vector<ImageBuffer> ordered(frames, frames + count);

        // Estimate per-frame mean luminance on a coarse 32x32 grid to detect HDR bracketing
        std::vector<float> meanLum(static_cast<size_t>(count), 1.0f);
        const int stepX = std::max(1, w / 32);
        const int stepY = std::max(1, h / 32);
        for (int k = 0; k < count; ++k) {
            double acc = 0.0;
            int samples = 0;
            for (int y = 0; y < h; y += stepY) {
                const uint8_t* row = ordered[k].data + y * ordered[k].stride;
                for (int x = 0; x < w; x += stepX) {
                    const uint8_t* px = row + x * 4;
                    acc += 0.299 * px[0] + 0.587 * px[1] + 0.114 * px[2];
                    ++samples;
                }
            }
            meanLum[k] = static_cast<float>(acc / std::max(1, samples));
        }

        bool isHdrBracketed = false;
        for (int k = 1; k < count; ++k) {
            if (std::abs(meanLum[k] - meanLum[0]) > 8.0f) {
                isHdrBracketed = true;
                break;
            }
        }

        // For non-bracketed bursts, select the sharpest frame as reference anchor
        if (!isHdrBracketed) {
            int bestIdx = 0;
            float bestSharp = computeSharpnessScore(ordered[0]);
            for (int k = 1; k < count; ++k) {
                float s = computeSharpnessScore(ordered[k]);
                if (s > bestSharp) {
                    bestSharp = s;
                    bestIdx = k;
                }
            }
            if (bestIdx != 0) {
                std::swap(ordered[0], ordered[bestIdx]);
                std::swap(meanLum[0], meanLum[bestIdx]);
            }
        }

        // Coarse-to-fine alignment (global + 4x4 local tile refinement) for each non-ref frame
        static constexpr int TILES_X = 4;
        static constexpr int TILES_Y = 4;
        struct FrameAlign {
            int tileDx[TILES_Y][TILES_X];
            int tileDy[TILES_Y][TILES_X];
        };
        std::vector<FrameAlign> alignments(static_cast<size_t>(count));
        const int dsW = std::min(std::max(w / 8, 64), 200);
        const int dsH = std::min(std::max(h / 8, 64), 200);
        std::vector<float> refCoarse;
        buildCoarseLuma(ordered[0], dsW, dsH, 1.0f, refCoarse);

        for (int k = 1; k < count; ++k) {
            float expScale = meanLum[0] / std::max(meanLum[k], 4.0f);
            std::vector<float> curCoarse;
            buildCoarseLuma(ordered[k], dsW, dsH, expScale, curCoarse);

            int gDx = 0, gDy = 0;
            estimateGlobalShift(refCoarse, curCoarse, dsW, dsH, w, h, ordered[0], ordered[k], expScale, gDx, gDy);

            // Refine per-tile (+/- 3 px) around global shift for rotational/local hand-shake resilience
            const int tileW = std::max(1, w / TILES_X);
            const int tileH = std::max(1, h / TILES_Y);
            const int tStepX = std::max(4, tileW / 12);
            const int tStepY = std::max(4, tileH / 12);
            for (int ty = 0; ty < TILES_Y; ++ty) {
                int yStart = ty * tileH + 4;
                int yEnd = std::min((ty + 1) * tileH - 4, h - 1);
                for (int tx = 0; tx < TILES_X; ++tx) {
                    int xStart = tx * tileW + 4;
                    int xEnd = std::min((tx + 1) * tileW - 4, w - 1);
                    int bestLdx = gDx, bestLdy = gDy;
                    double bestSad = 1e18;
                    for (int dy = gDy - 3; dy <= gDy + 3; dy += 1) {
                        for (int dx = gDx - 3; dx <= gDx + 3; dx += 1) {
                            double sad = 0.0;
                            int cnt = 0;
                            for (int y = yStart; y < yEnd; y += tStepY) {
                                int cy = std::min(std::max(y + dy, 0), h - 1);
                                const uint8_t* rRow = ordered[0].data + y * ordered[0].stride;
                                const uint8_t* cRow = ordered[k].data + cy * ordered[k].stride;
                                for (int x = xStart; x < xEnd; x += tStepX) {
                                    int cx = std::min(std::max(x + dx, 0), w - 1);
                                    const uint8_t* rp = rRow + x * 4;
                                    const uint8_t* cp = cRow + cx * 4;
                                    float rl = 0.299f * rp[0] + 0.587f * rp[1] + 0.114f * rp[2];
                                    float cl = clampf((0.299f * cp[0] + 0.587f * cp[1] + 0.114f * cp[2]) * expScale, 0.0f, 255.0f);
                                    sad += std::abs(rl - cl);
                                    ++cnt;
                                }
                            }
                            if (cnt > 0 && sad / cnt < bestSad) {
                                bestSad = sad / cnt;
                                bestLdx = dx;
                                bestLdy = dy;
                            }
                        }
                    }
                    alignments[k].tileDx[ty][tx] = bestLdx;
                    alignments[k].tileDy[ty][tx] = bestLdy;
                }
            }
        }

        const float thresh = 22.0f + clampf(lumaStrength, 0.0f, 1.0f) * 30.0f;
        const float invThresh2 = 1.0f / (thresh * thresh);
        const int tileW = std::max(1, w / TILES_X);
        const int tileH = std::max(1, h / TILES_Y);

        for (int y = 0; y < h; ++y) {
            const uint8_t* refRow = ordered[0].data + y * ordered[0].stride;
            uint8_t* outRow = output.data + y * output.stride;
            const int ty = std::min(y / tileH, TILES_Y - 1);
            for (int x = 0; x < w; ++x) {
                const int tx = std::min(x / tileW, TILES_X - 1);
                const uint8_t* rPx = refRow + x * 4;
                float r0 = from_u8(rPx[0]);
                float g0 = from_u8(rPx[1]);
                float b0 = from_u8(rPx[2]);
                float y0 = 0.299f * r0 + 0.587f * g0 + 0.114f * b0;

                if (isHdrBracketed) {
                    // Mertens exposure-fusion weight (contrast * saturation * well-exposedness) + highlight-safe ghost rejection
                    auto computeMertensWeight = [&](const ImageBuffer& buf, int pxX, int pxY,
                                                    float r, float g, float b, float lum) -> float {
                        float normY = lum / 255.0f;
                        float d = (normY - 0.48f) / 0.26f;
                        float wellExposed = std::exp(-0.5f * d * d) + 0.03f;

                        float maxC = std::max(r, std::max(g, b));
                        float minC = std::min(r, std::min(g, b));
                        float sat = (maxC - minC) / 255.0f + 0.08f;

                        int xm = std::max(pxX - 1, 0);
                        int xp = std::min(pxX + 1, w - 1);
                        int ym = std::max(pxY - 1, 0);
                        int yp = std::min(pxY + 1, h - 1);
                        auto lumAt = [&](int lx, int ly) -> float {
                            const uint8_t* p = buf.data + ly * buf.stride + lx * 4;
                            return 0.299f * p[0] + 0.587f * p[1] + 0.114f * p[2];
                        };
                        float lap = std::abs(4.0f * lum - lumAt(xm, pxY) - lumAt(xp, pxY) - lumAt(pxX, ym) - lumAt(pxX, yp));
                        float contrast = clampf(lap / 128.0f, 0.0f, 1.0f) + 0.10f;

                        return wellExposed * std::pow(sat, 0.35f) * std::pow(contrast, 0.45f);
                    };

                    float w0Bias = (y0 > 235.0f || y0 < 15.0f) ? 0.02f : 0.10f;
                    float w0 = computeMertensWeight(ordered[0], x, y, r0, g0, b0, y0) + w0Bias;
                    float sumR = r0 * w0, sumG = g0 * w0, sumB = b0 * w0, wSum = w0;

                    for (int k = 1; k < count; ++k) {
                        int ax = std::min(std::max(x + alignments[k].tileDx[ty][tx], 0), w - 1);
                        int ay = std::min(std::max(y + alignments[k].tileDy[ty][tx], 0), h - 1);
                        const uint8_t* kPx = ordered[k].data + ay * ordered[k].stride + ax * 4;
                        float rk = from_u8(kPx[0]);
                        float gk = from_u8(kPx[1]);
                        float bk = from_u8(kPx[2]);
                        float yk = 0.299f * rk + 0.587f * gk + 0.114f * bk;

                        // Ghost rejection: skip clipping-induced false positives when ref is saturated or crushed
                        bool refClippedHigh = (y0 >= 242.0f && meanLum[k] < meanLum[0] - 8.0f);
                        bool refCrushedLow = (y0 <= 14.0f && meanLum[k] > meanLum[0] + 8.0f);
                        float ghostW = 1.0f;
                        if (!refClippedHigh && !refCrushedLow) {
                            float expScale = meanLum[0] / std::max(meanLum[k], 4.0f);
                            float normDiff = std::abs(yk * expScale - y0);
                            ghostW = 1.0f / (1.0f + normDiff * normDiff * (1.0f / (44.0f * 44.0f)));
                        }

                        float mertensW = computeMertensWeight(ordered[k], ax, ay, rk, gk, bk, yk);

                        // Strongly favour underexposed frames in bright highlights & suppress overexposed frames there
                        if (meanLum[k] < meanLum[0] - 8.0f && y0 > 185.0f) {
                            mertensW *= (y0 > 232.0f) ? 3.5f : 2.3f;
                        } else if (meanLum[k] > meanLum[0] + 8.0f && y0 > 195.0f) {
                            mertensW *= 0.05f;
                        } else if (meanLum[k] > meanLum[0] + 8.0f && y0 < 68.0f) {
                            mertensW *= 1.95f;
                        }

                        float wt = mertensW * ghostW;
                        sumR += rk * wt;
                        sumG += gk * wt;
                        sumB += bk * wt;
                        wSum += wt;
                    }
                    uint8_t* oPx = outRow + x * 4;
                    oPx[0] = to_u8(sumR / wSum);
                    oPx[1] = to_u8(sumG / wSum);
                    oPx[2] = to_u8(sumB / wSum);
                    oPx[3] = 255;
                } else {
                    float sumR = r0, sumG = g0, sumB = b0, wSum = 1.0f;
                    for (int k = 1; k < count; ++k) {
                        int ax = std::min(std::max(x + alignments[k].tileDx[ty][tx], 0), w - 1);
                        int ay = std::min(std::max(y + alignments[k].tileDy[ty][tx], 0), h - 1);
                        const uint8_t* kPx = ordered[k].data + ay * ordered[k].stride + ax * 4;
                        float rk = from_u8(kPx[0]);
                        float gk = from_u8(kPx[1]);
                        float bk = from_u8(kPx[2]);
                        float diff = (std::abs(rk - r0) + std::abs(gk - g0) + std::abs(bk - b0)) * 0.3333f;
                        float wt = 1.0f / (1.0f + diff * diff * invThresh2);
                        sumR += rk * wt;
                        sumG += gk * wt;
                        sumB += bk * wt;
                        wSum += wt;
                    }
                    uint8_t* oPx = outRow + x * 4;
                    oPx[0] = to_u8(sumR / wSum);
                    oPx[1] = to_u8(sumG / wSum);
                    oPx[2] = to_u8(sumB / wSum);
                    oPx[3] = 255;
                }
            }
        }
    }

    // Skip heavy spatial pass on ultra-high-res (>20MP) or near-zero NR settings
    if ((lumaStrength <= 0.06f && chromaStrength <= 0.08f) || nPx > 20000000) return;

    denoiseYCbCr(output, lumaStrength, chromaStrength);
}

void denoiseYCbCr(ImageBuffer& output, float lumaStrength, float chromaStrength) {
    if (!output.data || output.width <= 0 || output.height <= 0) return;
    if (lumaStrength <= 0.0f && chromaStrength <= 0.0f) return;

    const int w = output.width;
    const int h = output.height;
    const size_t nPx = static_cast<size_t>(w) * h;
    if (nPx > 20000000) return;

    // Separated YCbCr spatial denoising:
    //  - Wide 5x5-span edge-aware Chroma filter (guided by luma edge similarity)
    //  - Edge-preserving 3x3 Luma bilateral filter (spatial + range Gaussian)
    std::vector<uint8_t> yPlane(nPx);
    std::vector<uint8_t> cbPlane(nPx);
    std::vector<uint8_t> crPlane(nPx);

    for (int y = 0; y < h; ++y) {
        const uint8_t* row = output.data + y * output.stride;
        for (int x = 0; x < w; ++x) {
            const uint8_t* px = row + x * 4;
            float r = px[0], g = px[1], b = px[2];
            size_t idx = static_cast<size_t>(y) * w + x;
            yPlane[idx]  = to_u8(0.299f * r + 0.587f * g + 0.114f * b);
            cbPlane[idx] = to_u8(128.0f - 0.168736f * r - 0.331264f * g + 0.5f * b);
            crPlane[idx] = to_u8(128.0f + 0.5f * r - 0.418688f * g - 0.081312f * b);
        }
    }

    const float sigmaY = 8.0f + clampf(lumaStrength, 0.0f, 1.0f) * 28.0f;
    const float sigmaC = 18.0f + clampf(chromaStrength, 0.0f, 1.0f) * 44.0f;
    const float invSigmaY2 = -0.5f / (sigmaY * sigmaY);
    const float invSigmaC2 = -0.5f / (sigmaC * sigmaC);

    float lumaLut[256];
    float chromaLut[256];
    for (int d = 0; d < 256; ++d) {
        lumaLut[d] = std::exp(static_cast<float>(d * d) * invSigmaY2);
        chromaLut[d] = std::exp(static_cast<float>(d * d) * invSigmaC2);
    }

    // 5x5 spatial Gaussian weights for luma bilateral
    float spatialY[5][5];
    for (int dy = -2; dy <= 2; ++dy) {
        for (int dx = -2; dx <= 2; ++dx) {
            spatialY[dy + 2][dx + 2] = std::exp(-(dx * dx + dy * dy) / (2.0f * 1.4f * 1.4f));
        }
    }

    // 7x7-span 25-tap luma-guided chroma offsets to eliminate color blotches cleanly
    static constexpr int kChromaOffsets[25][2] = {
        {-3, -3}, {-1, -3}, {0, -3}, {1, -3}, {3, -3},
        {-3, -1}, {-1, -1}, {0, -1}, {1, -1}, {3, -1},
        {-3,  0}, {-1,  0}, {0,  0}, {1,  0}, {3,  0},
        {-3,  1}, {-1,  1}, {0,  1}, {1,  1}, {3,  1},
        {-3,  3}, {-1,  3}, {0,  3}, {1,  3}, {3,  3}
    };

    for (int y = 0; y < h; ++y) {
        uint8_t* outRow = output.data + y * output.stride;
        for (int x = 0; x < w; ++x) {
            const size_t cIdx = static_cast<size_t>(y) * w + x;
            const int cY = yPlane[cIdx];

            // 5x5 edge-preserving Luma bilateral (spatial + range)
            float sumY = 0.0f, wSumY = 0.0f;
            for (int dy = -2; dy <= 2; ++dy) {
                int ny = std::min(std::max(y + dy, 0), h - 1);
                size_t rowOff = static_cast<size_t>(ny) * w;
                for (int dx = -2; dx <= 2; ++dx) {
                    int nx = std::min(std::max(x + dx, 0), w - 1);
                    int nY = yPlane[rowOff + nx];
                    float wt = spatialY[dy + 2][dx + 2] * lumaLut[std::abs(nY - cY)];
                    sumY += nY * wt;
                    wSumY += wt;
                }
            }
            float outY = sumY / wSumY;

            // Wide 7x7-span luma-guided Chroma bilateral
            float sumCb = 0.0f, sumCr = 0.0f, wSumC = 0.0f;
            for (int t = 0; t < 25; ++t) {
                int nx = std::min(std::max(x + kChromaOffsets[t][0], 0), w - 1);
                int ny = std::min(std::max(y + kChromaOffsets[t][1], 0), h - 1);
                size_t nIdx = static_cast<size_t>(ny) * w + nx;
                int diffY = std::abs(static_cast<int>(yPlane[nIdx]) - cY);
                float wt = chromaLut[diffY];
                sumCb += cbPlane[nIdx] * wt;
                sumCr += crPlane[nIdx] * wt;
                wSumC += wt;
            }
            float outCb = (sumCb / wSumC) - 128.0f;
            float outCr = (sumCr / wSumC) - 128.0f;

            uint8_t* oPx = outRow + x * 4;
            oPx[0] = to_u8(outY + 1.402f * outCr);
            oPx[1] = to_u8(outY - 0.344136f * outCb - 0.714136f * outCr);
            oPx[2] = to_u8(outY + 1.772f * outCb);
        }
    }
}

// ──────────────────── 11. applyHyperOsToneAndColor ─────────

void applyHyperOsToneAndColor(
    ImageBuffer& img,
    float hdrStrength,
    float contrast,
    float saturation,
    float clarity
) {
    if (!img.data) return;
    const int w = img.width;
    const int h = img.height;

    // Gentle halo-free clarity pass (midtone-weighted, clamped high-pass) only when <= 20MP
    const bool doClarity = (clarity > 0.01f) && (static_cast<size_t>(w) * h <= 20000000);
    std::vector<uint8_t> origCopy;
    if (doClarity) {
        const size_t bufSize = static_cast<size_t>(h) * img.stride;
        origCopy.assign(img.data, img.data + bufSize);
    }

    const float highlightShoulder = 0.68f;
    const float rollGain = 0.80f + clampf(hdrStrength, 0.0f, 1.0f) * 1.15f;

    for (int y = 0; y < h; ++y) {
        uint8_t* row = img.data + y * img.stride;
        for (int x = 0; x < w; ++x) {
            uint8_t* px = row + x * 4;
            float r = from_u8(px[0]) / 255.0f;
            float g = from_u8(px[1]) / 255.0f;
            float b = from_u8(px[2]) / 255.0f;

            // Optional halo-free micro-clarity
            if (doClarity) {
                float blurR = 0.0f, blurG = 0.0f, blurB = 0.0f;
                for (int dy = -1; dy <= 1; ++dy) {
                    int ny = std::min(std::max(y + dy, 0), h - 1);
                    for (int dx = -1; dx <= 1; ++dx) {
                        int nx = std::min(std::max(x + dx, 0), w - 1);
                        const uint8_t* nPx = origCopy.data() + ny * img.stride + nx * 4;
                        blurR += from_u8(nPx[0]);
                        blurG += from_u8(nPx[1]);
                        blurB += from_u8(nPx[2]);
                    }
                }
                blurR /= (9.0f * 255.0f);
                blurG /= (9.0f * 255.0f);
                blurB /= (9.0f * 255.0f);
                // Noise-floor-gated micro-clarity: suppress flat-area grain while sharpening real edges
                float rawDR = r - blurR;
                float rawDG = g - blurG;
                float rawDB = b - blurB;
                float edgeMag = (std::abs(rawDR) + std::abs(rawDG) + std::abs(rawDB)) * 0.3333f;
                float coringGate = clampf((edgeMag - 0.020f) / 0.035f, 0.0f, 1.0f);
                float dR = clampf(rawDR * coringGate * clarity * 1.25f, -0.045f, 0.045f);
                float dG = clampf(rawDG * coringGate * clarity * 1.25f, -0.045f, 0.045f);
                float dB = clampf(rawDB * coringGate * clarity * 1.25f, -0.045f, 0.045f);
                r = clampf(r + dR, 0.0f, 1.0f);
                g = clampf(g + dG, 0.0f, 1.0f);
                b = clampf(b + dB, 0.0f, 1.0f);
            }

            float lum = 0.2126f * r + 0.7152f * g + 0.0722f * b;

            // HyperOS HDR shadow lift + S-curve contrast + filmic highlight shoulder roll-off
            float targetLum = lum;
            if (hdrStrength > 0.0f) {
                float shadowLift = hdrStrength * 0.14f * std::pow(1.0f - lum, 2.5f);
                targetLum = clampf(targetLum + shadowLift, 0.0f, 1.0f);
            }
            // S-curve contrast around 0.5 before highlight roll-off so highlights never clip back up
            if (contrast != 1.0f) {
                targetLum = clampf((targetLum - 0.5f) * contrast + 0.5f, 0.0f, 1.18f);
            }
            if (targetLum > highlightShoulder) {
                float excess = targetLum - highlightShoulder;
                targetLum = clampf(highlightShoulder + excess / (1.0f + rollGain * excess * 2.8f), 0.0f, 1.0f);
            }

            float lumScale = (lum > 0.001f) ? (targetLum / lum) : 1.0f;
            r = clampf(r * lumScale, 0.0f, 1.0f);
            g = clampf(g * lumScale, 0.0f, 1.0f);
            b = clampf(b * lumScale, 0.0f, 1.0f);

            // HyperOS rich color saturation with natural skin-tone & deep-shadow chroma protection
            float newLum = 0.2126f * r + 0.7152f * g + 0.0722f * b;
            float isSkin = (r > g && g > b && (r - g) > 0.04f && (r - b) < 0.45f) ? 0.45f : 1.0f;
            float shadowChromaGate = clampf(newLum / 0.12f, 0.45f, 1.0f);
            float effSat = (1.0f + (saturation - 1.0f) * isSkin) * shadowChromaGate;
            r = clampf(newLum + effSat * (r - newLum), 0.0f, 1.0f);
            g = clampf(newLum + effSat * (g - newLum), 0.0f, 1.0f);
            b = clampf(newLum + effSat * (b - newLum), 0.0f, 1.0f);

            px[0] = to_u8(r * 255.0f);
            px[1] = to_u8(g * 255.0f);
            px[2] = to_u8(b * 255.0f);
        }
    }
}

// ──────────────────── 12. applyProgressiveBokeh ────────────

static inline float smoothstepf(float e0, float e1, float x) {
    float t = clampf((x - e0) / (e1 - e0), 0.0f, 1.0f);
    return t * t * (3.0f - 2.0f * t);
}

static inline float sampleBilinear(const float* grid, int gw, int gh, float u, float v) {
    float gx = clampf(u * (gw - 1), 0.0f, static_cast<float>(gw - 1));
    float gy = clampf(v * (gh - 1), 0.0f, static_cast<float>(gh - 1));
    int x0 = static_cast<int>(gx);
    int y0 = static_cast<int>(gy);
    int x1 = std::min(x0 + 1, gw - 1);
    int y1 = std::min(y0 + 1, gh - 1);
    float fx = gx - x0;
    float fy = gy - y0;
    float c00 = grid[y0 * gw + x0];
    float c10 = grid[y0 * gw + x1];
    float c01 = grid[y1 * gw + x0];
    float c11 = grid[y1 * gw + x1];
    return (c00 * (1.0f - fx) + c10 * fx) * (1.0f - fy) +
           (c01 * (1.0f - fx) + c11 * fx) * fy;
}

void applyProgressiveBokeh(
    ImageBuffer& img,
    const float* depthMap, int depthW, int depthH,
    const float* subjMask, int maskW, int maskH,
    float focalDepth,
    float blurStrength,
    float ambientLightFactor
) {
    if (!img.data || !depthMap || !subjMask || depthW < 2 || maskW < 2) return;

    const int w = img.width;
    const int h = img.height;
    const size_t bufSize = static_cast<size_t>(h) * img.stride;
    std::vector<uint8_t> copy(img.data, img.data + bufSize);

    // 16-tap Golden-Angle Vogel disk offsets
    static constexpr int TAPS = 16;
    float tapX[TAPS], tapY[TAPS];
    for (int i = 0; i < TAPS; ++i) {
        float r = std::sqrt((i + 0.5f) / static_cast<float>(TAPS));
        float theta = i * 2.39996323f;
        tapX[i] = r * std::cos(theta);
        tapY[i] = r * std::sin(theta);
    }

    const float resScale = clampf(static_cast<float>(std::max(w, h)) / 1400.0f, 1.0f, 3.8f);
    const float maxRadius = clampf(blurStrength, 0.1f, 1.5f) * 14.0f * resScale;
    const float invW = 1.0f / std::max(1, w - 1);
    const float invH = 1.0f / std::max(1, h - 1);

    for (int y = 0; y < h; ++y) {
        const float v = y * invH;
        uint8_t* outRow = img.data + y * img.stride;
        for (int x = 0; x < w; ++x) {
            const float u = x * invW;
            const float maskVal = sampleBilinear(subjMask, maskW, maskH, u, v);
            const float subjAlpha = smoothstepf(0.28f, 0.76f, maskVal);
            if (subjAlpha >= 0.995f) continue;

            const float depth = sampleBilinear(depthMap, depthW, depthH, u, v);
            const float distFromFocal = std::abs(depth - focalDepth);
            const float coc = clampf(distFromFocal * 1.85f, 0.0f, 1.0f) * (1.0f - subjAlpha);
            const float rad = coc * maxRadius;
            if (rad < 0.75f) continue;

            float sumR = 0.0f, sumG = 0.0f, sumB = 0.0f, wSum = 0.0f;
            for (int t = 0; t < TAPS; ++t) {
                int sx = std::min(std::max(static_cast<int>(x + tapX[t] * rad + 0.5f), 0), w - 1);
                int sy = std::min(std::max(static_cast<int>(y + tapY[t] * rad + 0.5f), 0), h - 1);
                const uint8_t* sPx = copy.data() + sy * img.stride + sx * 4;
                float sr = from_u8(sPx[0]);
                float sg = from_u8(sPx[1]);
                float sb = from_u8(sPx[2]);
                float lum = (0.299f * sr + 0.587f * sg + 0.114f * sb) / 255.0f;
                // Specular bokeh disc highlight weighting modulated by ambient lighting
                float wt = 1.0f;
                if (lum > 0.78f) {
                    wt += ambientLightFactor * (lum - 0.78f) * 4.5f;
                }
                sumR += sr * wt;
                sumG += sg * wt;
                sumB += sb * wt;
                wSum += wt;
            }

            const uint8_t* origPx = copy.data() + y * img.stride + x * 4;
            float bgR = sumR / wSum;
            float bgG = sumG / wSum;
            float bgB = sumB / wSum;

            uint8_t* oPx = outRow + x * 4;
            oPx[0] = to_u8(from_u8(origPx[0]) * subjAlpha + bgR * (1.0f - subjAlpha));
            oPx[1] = to_u8(from_u8(origPx[1]) * subjAlpha + bgG * (1.0f - subjAlpha));
            oPx[2] = to_u8(from_u8(origPx[2]) * subjAlpha + bgB * (1.0f - subjAlpha));
        }
    }
}

// ──────────────────── 13. alignAndFuseFrames ──────────────
// Coarse global translation alignment + exposure/motion-adaptive fusion.

void alignAndFuseFrames(
    ImageBuffer* frames,
    int count,
    ImageBuffer& output,
    float lumaStrength,
    float chromaStrength
) {
    if (!frames || count <= 0 || !output.data) return;

    const int w = output.width;
    const int h = output.height;

    if (count == 1) {
        if (frames[0].data != output.data) {
            for (int y = 0; y < h; ++y) {
                std::memcpy(output.data + y * output.stride,
                            frames[0].data + y * frames[0].stride,
                            static_cast<size_t>(w) * 4);
            }
        }
        return;
    }

    // ---- Coarse global motion estimation (translation only) ----
    // Build a downscaled luma grid for the reference frame.
    const int gridW = std::min(w, 64);
    const int gridH = std::min(h, 48);
    const int stepX = std::max(1, w / gridW);
    const int stepY = std::max(1, h / gridH);
    const int gw = w / stepX;
    const int gh = h / stepY;

    std::vector<float> refLum(static_cast<size_t>(gw) * gh);
    for (int gy = 0; gy < gh; ++gy) {
        const uint8_t* row = frames[0].data + gy * stepY * frames[0].stride;
        for (int gx = 0; gx < gw; ++gx) {
            const uint8_t* px = row + gx * stepX * 4;
            refLum[gy * gw + gx] = 0.299f * px[0] + 0.587f * px[1] + 0.114f * px[2];
        }
    }

    struct Shift { int dx, dy; };
    std::vector<Shift> shifts(static_cast<size_t>(count));
    shifts[0] = {0, 0};
    const int searchRange = std::max(2, std::min(8, std::min(gw, gh) / 8));

    for (int k = 1; k < count; ++k) {
        float bestScore = -1.0e30f;
        int bestDx = 0, bestDy = 0;
        for (int dy = -searchRange; dy <= searchRange; ++dy) {
            for (int dx = -searchRange; dx <= searchRange; ++dx) {
                double acc = 0.0;
                int n = 0;
                for (int gy = 2; gy < gh - 2; gy += 2) {
                    int sy = gy + dy;
                    if (sy < 0 || sy >= gh) continue;
                    const uint8_t* row = frames[k].data + sy * stepY * frames[k].stride;
                    for (int gx = 2; gx < gw - 2; gx += 2) {
                        int sx = gx + dx;
                        if (sx < 0 || sx >= gw) continue;
                        const uint8_t* px = row + sx * stepX * 4;
                        float lum = 0.299f * px[0] + 0.587f * px[1] + 0.114f * px[2];
                        float diff = lum - refLum[gy * gw + gx];
                        acc += diff * diff;
                        ++n;
                    }
                }
                float score = (n > 0) ? -static_cast<float>(acc / n) : -1.0e30f;
                if (score > bestScore) {
                    bestScore = score;
                    bestDx = dx;
                    bestDy = dy;
                }
            }
        }
        shifts[k] = {bestDx * stepX, bestDy * stepY};
    }

    // ---- Exposure statistics for Mertens weighting ----
    std::vector<float> meanLum(static_cast<size_t>(count), 1.0f);
    {
        const int stX = std::max(1, w / 32);
        const int stY = std::max(1, h / 32);
        for (int k = 0; k < count; ++k) {
            double acc = 0.0; int samples = 0;
            for (int y = 0; y < h; y += stY) {
                const uint8_t* row = frames[k].data + y * frames[k].stride;
                for (int x = 0; x < w; x += stX) {
                    const uint8_t* px = row + x * 4;
                    acc += 0.299 * px[0] + 0.587 * px[1] + 0.114 * px[2];
                    ++samples;
                }
            }
            meanLum[k] = static_cast<float>(acc / std::max(1, samples));
        }
    }

    bool isHdrBracketed = false;
    for (int k = 1; k < count; ++k) {
        if (std::abs(meanLum[k] - meanLum[0]) > 8.0f) { isHdrBracketed = true; break; }
    }

    const float thresh = 22.0f + clampf(lumaStrength, 0.0f, 1.0f) * 30.0f;
    const float invThresh2 = 1.0f / (thresh * thresh);

    for (int y = 0; y < h; ++y) {
        const uint8_t* refRow = frames[0].data + y * frames[0].stride;
        uint8_t* outRow = output.data + y * output.stride;
        for (int x = 0; x < w; ++x) {
            const uint8_t* rPx = refRow + x * 4;
            float r0 = from_u8(rPx[0]);
            float g0 = from_u8(rPx[1]);
            float b0 = from_u8(rPx[2]);
            float y0 = 0.299f * r0 + 0.587f * g0 + 0.114f * b0;

            float sumR = r0, sumG = g0, sumB = b0, wSum = 1.0f;

            for (int k = 1; k < count; ++k) {
                int sx = x + shifts[k].dx;
                int sy = y + shifts[k].dy;
                if (sx < 0 || sx >= w || sy < 0 || sy >= h) continue;
                const uint8_t* kPx = frames[k].data + sy * frames[k].stride + sx * 4;
                float rk = from_u8(kPx[0]);
                float gk = from_u8(kPx[1]);
                float bk = from_u8(kPx[2]);
                float yk = 0.299f * rk + 0.587f * gk + 0.114f * bk;

                float wt;
                if (isHdrBracketed) {
                    // Mertens well-exposedness + saturation + contrast, plus ghost rejection.
                    float normY = yk / 255.0f;
                    float d = (normY - 0.5f) / 0.28f;
                    float wellExposed = std::exp(-0.5f * d * d) + 0.05f;
                    float maxC = std::max(rk, std::max(gk, bk));
                    float minC = std::min(rk, std::min(gk, bk));
                    float sat = (maxC - minC) / 255.0f + 0.08f;
                    float mertensW = wellExposed * std::pow(sat, 0.35f);
                    float expScale = meanLum[0] / std::max(meanLum[k], 4.0f);
                    float normDiff = std::abs(yk * expScale - y0);
                    float ghostW = 1.0f / (1.0f + normDiff * normDiff * (1.0f / (42.0f * 42.0f)));
                    if (meanLum[k] < meanLum[0] - 8.0f && y0 > 185.0f) mertensW *= 2.2f;
                    else if (meanLum[k] > meanLum[0] + 8.0f && y0 < 68.0f) mertensW *= 1.85f;
                    wt = mertensW * ghostW;
                } else {
                    float diff = (std::abs(rk - r0) + std::abs(gk - g0) + std::abs(bk - b0)) * 0.3333f;
                    wt = 1.0f / (1.0f + diff * diff * invThresh2);
                }
                sumR += rk * wt; sumG += gk * wt; sumB += bk * wt; wSum += wt;
            }
            uint8_t* oPx = outRow + x * 4;
            oPx[0] = to_u8(sumR / wSum);
            oPx[1] = to_u8(sumG / wSum);
            oPx[2] = to_u8(sumB / wSum);
            oPx[3] = 255;
        }
    }

    // Spatial chroma/luma denoise pass (same as temporalSpatialDenoise tail).
    if ((lumaStrength <= 0.06f && chromaStrength <= 0.08f) ||
        static_cast<size_t>(w) * h > 20000000) return;
    denoiseYCbCr(output, lumaStrength, chromaStrength);
}

// ──────────────────── 14. chromaDenoiseNoTint ──────────────

void chromaDenoiseNoTint(ImageBuffer& img, float strength) {
    if (!img.data || strength <= 0.0f) return;
    const int w = img.width;
    const int h = img.height;
    const size_t nPx = static_cast<size_t>(w) * h;
    if (nPx > 24000000) return;

    std::vector<uint8_t> yPlane(nPx), cbPlane(nPx), crPlane(nPx);
    for (int y = 0; y < h; ++y) {
        const uint8_t* row = img.data + y * img.stride;
        for (int x = 0; x < w; ++x) {
            const uint8_t* px = row + x * 4;
            float r = px[0], g = px[1], b = px[2];
            size_t idx = static_cast<size_t>(y) * w + x;
            yPlane[idx]  = to_u8(0.299f * r + 0.587f * g + 0.114f * b);
            cbPlane[idx] = to_u8(128.0f - 0.168736f * r - 0.331264f * g + 0.5f * b);
            crPlane[idx] = to_u8(128.0f + 0.5f * r - 0.418688f * g - 0.081312f * b);
        }
    }

    const float sigmaC = 20.0f + clampf(strength, 0.0f, 1.0f) * 50.0f;
    const float invSigmaC2 = -0.5f / (sigmaC * sigmaC);
    float chromaLut[256];
    for (int d = 0; d < 256; ++d)
        chromaLut[d] = std::exp(static_cast<float>(d * d) * invSigmaC2);

    static constexpr int kOff[25][2] = {
        {-3,-3},{-1,-3},{0,-3},{1,-3},{3,-3},
        {-3,-1},{-1,-1},{0,-1},{1,-1},{3,-1},
        {-3, 0},{-1, 0},{0, 0},{1, 0},{3, 0},
        {-3, 1},{-1, 1},{0, 1},{1, 1},{3, 1},
        {-3, 3},{-1, 3},{0, 3},{1, 3},{3, 3}
    };

    for (int y = 0; y < h; ++y) {
        uint8_t* outRow = img.data + y * img.stride;
        for (int x = 0; x < w; ++x) {
            const size_t cIdx = static_cast<size_t>(y) * w + x;
            const int cY = yPlane[cIdx];
            float sumCb = 0.0f, sumCr = 0.0f, wSum = 0.0f;
            for (int t = 0; t < 25; ++t) {
                int nx = std::min(std::max(x + kOff[t][0], 0), w - 1);
                int ny = std::min(std::max(y + kOff[t][1], 0), h - 1);
                size_t nIdx = static_cast<size_t>(ny) * w + nx;
                int diffY = std::abs(static_cast<int>(yPlane[nIdx]) - cY);
                float wt = chromaLut[diffY];
                sumCb += cbPlane[nIdx] * wt;
                sumCr += crPlane[nIdx] * wt;
                wSum += wt;
            }
            float outCb = (sumCb / wSum) - 128.0f;
            float outCr = (sumCr / wSum) - 128.0f;
            // Deep-shadow chroma gate: force shadows neutral to kill tint/noise.
            float shadowGate = clampf(cY / 40.0f, 0.0f, 1.0f);
            outCb *= shadowGate;
            outCr *= shadowGate;

            uint8_t* oPx = outRow + x * 4;
            oPx[0] = to_u8(cY + 1.402f * outCr);
            oPx[1] = to_u8(cY - 0.344136f * outCb - 0.714136f * outCr);
            oPx[2] = to_u8(cY + 1.772f * outCb);
        }
    }
}

// ──────────────────── 15. applyHighlightRecoveryTone ───────

void applyHighlightRecoveryTone(
    ImageBuffer& img,
    float hdrStrength,
    float contrast,
    float saturation,
    float clarity
) {
    if (!img.data) return;
    const int w = img.width;
    const int h = img.height;
    const float hlShoulder = 0.68f;
    const float rollGain = 0.80f + clampf(hdrStrength, 0.0f, 1.0f) * 1.10f;

    for (int y = 0; y < h; ++y) {
        uint8_t* row = img.data + y * img.stride;
        for (int x = 0; x < w; ++x) {
            uint8_t* px = row + x * 4;
            float r = from_u8(px[0]) / 255.0f;
            float g = from_u8(px[1]) / 255.0f;
            float b = from_u8(px[2]) / 255.0f;

            // Highlight recovery: if green is clipped but red/blue are not fully
            // clipped, reconstruct highlight detail from the unclipped channels.
            if (g >= 0.996f && (r < 0.985f || b < 0.985f)) {
                float rec = 0.5f * (r + b);
                g = std::min(g, rec + 0.02f);
            }

            float lum = 0.2126f * r + 0.7152f * g + 0.0722f * b;

            // Filmic highlight shoulder roll-off — compress highlights, never brighten.
            float targetLum = lum;
            if (targetLum > hlShoulder) {
                float excess = targetLum - hlShoulder;
                targetLum = hlShoulder + excess / (1.0f + rollGain * excess * 3.0f);
            }
            // Very gentle midtone contrast — do NOT lift shadows.
            if (contrast != 1.0f && targetLum > 0.2f) {
                float diff = targetLum - 0.5f;
                targetLum = clampf(targetLum + diff * (contrast - 1.0f) * 0.15f, 0.0f, 1.0f);
            }
            // Hard shadow preservation: never lift below 0.12 luminance.
            if (targetLum < 0.12f) targetLum = lum;

            float lumScale = (lum > 0.001f) ? (targetLum / lum) : 1.0f;
            r = clampf(r * lumScale, 0.0f, 1.0f);
            g = clampf(g * lumScale, 0.0f, 1.0f);
            b = clampf(b * lumScale, 0.0f, 1.0f);

            // Saturation with deep-shadow chroma protection.
            float newLum = 0.2126f * r + 0.7152f * g + 0.0722f * b;
            float shadowGate = clampf(newLum / 0.12f, 0.45f, 1.0f);
            float effSat = (1.0f + (saturation - 1.0f) * shadowGate);
            r = clampf(newLum + effSat * (r - newLum), 0.0f, 1.0f);
            g = clampf(newLum + effSat * (g - newLum), 0.0f, 1.0f);
            b = clampf(newLum + effSat * (b - newLum), 0.0f, 1.0f);

            px[0] = to_u8(r * 255.0f);
            px[1] = to_u8(g * 255.0f);
            px[2] = to_u8(b * 255.0f);
        }
    }
}

// ──────────────────── 16. applySkinToneAwareColor ──────────

void applySkinToneAwareColor(ImageBuffer& img, float saturation, float contrast) {
    if (!img.data) return;
    const int w = img.width;
    const int h = img.height;

    for (int y = 0; y < h; ++y) {
        uint8_t* row = img.data + y * img.stride;
        for (int x = 0; x < w; ++x) {
            uint8_t* px = row + x * 4;
            float r = from_u8(px[0]) / 255.0f;
            float g = from_u8(px[1]) / 255.0f;
            float b = from_u8(px[2]) / 255.0f;

            float lum = 0.2126f * r + 0.7152f * g + 0.0722f * b;

            // South-Asian skin-tone detection in normalized RGB:
            // warm hue (R>G>B), moderate saturation, mid-to-high luminance.
            bool isSkin =
                (r > g && g > b) &&
                ((r - b) > 0.08f) && ((r - b) < 0.42f) &&
                (lum > 0.28f) && (lum < 0.92f) &&
                ((r - g) < 0.22f);

            float effSat = isSkin ? (1.0f + (saturation - 1.0f) * 0.35f) : saturation;
            r = clampf(lum + effSat * (r - lum), 0.0f, 1.0f);
            g = clampf(lum + effSat * (g - lum), 0.0f, 1.0f);
            b = clampf(lum + effSat * (b - lum), 0.0f, 1.0f);

            // Gentle contrast S-curve around mid; protect skin from harsh contrast.
            if (contrast != 1.0f) {
                float cAmt = isSkin ? (contrast - 1.0f) * 0.4f : (contrast - 1.0f);
                float s = clampf(0.5f + (lum - 0.5f) * (1.0f + cAmt * 0.5f), 0.0f, 1.0f);
                float scale = (lum > 0.001f) ? (s / lum) : 1.0f;
                r = clampf(r * scale, 0.0f, 1.0f);
                g = clampf(g * scale, 0.0f, 1.0f);
                b = clampf(b * scale, 0.0f, 1.0f);
            }

            px[0] = to_u8(r * 255.0f);
            px[1] = to_u8(g * 255.0f);
            px[2] = to_u8(b * 255.0f);
        }
    }
}

} // namespace hypercam
