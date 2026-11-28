## 🚀 HyperCam v1.3.1

A major quality and feature update bringing professional-grade video, smooth multi-lens transitions, and Vivo X-series style computational photography to open-source Android.

---

### 🐛 Bug Fixes

#### Viewfinder No Longer Stretches When Starting Video
The viewfinder would briefly distort (stretch/squish) the moment video recording began. This was caused by the `SurfaceTexture` buffer not being locked to the correct video aspect ratio before the Camera2 `TEMPLATE_RECORD` session opened.

**Fix**: Added `PreviewTransformUtils.kt` — a sensor-orientation-aware center-crop matrix that correctly handles 90°/270° sensor buffer swaps. The transform is now re-applied on every change to recording state, preview size, sensor orientation, aspect ratio, and camera mode. The final saved video was always correct; now the viewfinder matches it exactly.

---

### ✨ New Features

#### 🔭 Smooth Multi-Lens Zoom Transitions
Switching between ultra-wide (0.5×), main (1×), tele (2×), and periscope (5×+) lenses is now fluid and visually polished.

- **Quintic smoothstep interpolation** (`ZoomMath.kt`): `s(u) = 6u⁵ − 15u⁴ + 10u³` for a C²-continuous, acceleration-smooth curve
- **Log-space perceptual zoom**: equal angular velocity across the entire zoom range so 1×→2× feels the same visual speed as 10×→20×
- **Adaptive duration**: 220–460 ms, scaled to the actual zoom delta — small tweaks feel snappy, large jumps feel cinematic
- **Gaussian crossover attenuation**: eliminates the jarring "pop" at physical lens boundaries (1×, 2×, 5×)
- Preset pill taps animate at 60 fps; pinch/slider uses frame-rate-independent exponential damping

#### 📱 Android 17 Background Lens Warming (API 37+)
On devices running Android 17 (API 37+) with multi-camera HAL support, HyperCam now keeps all physical camera sensors warm while recording video.

- Uses `cameraManager.concurrentCameraIds` to identify available lenses
- Attaches lightweight 64×48 `YUV_420_888` keep-alive output configurations per physical lens
- Switching lenses mid-recording is now **instant** — no black frame, no refocus delay
- Automatically falls back to standard `[preview, recorder]` outputs on unsupported hardware

#### 🌙 Multi-Frame Burst + HDR Exposure Bracketing
Photos are now built from multiple frames fused together, not a single shot.

| Mode | Burst Frames | HDR Bracketing |
|------|-------------|----------------|
| Photo | 4 | EV 0 / −1.3 / +1.0 |
| Portrait | 4 | EV 0 / −1.3 / +1.0 |
| Night | 5 | EV 0 / −1.3 / +1.0 |
| 50MP / Pro / Video | 1 | Off |

Captured as `YUV_420_888` for lossless processing before JPEG compression. Ghost rejection prevents moving subjects from blurring across frames.

#### 🎨 Vivo X-Series Style Low-Light Denoising (NDK C++)
The NDK image processing pipeline has been fully rewritten for dramatically cleaner indoor and night shots:

- **Multi-frame exposure fusion** with Mertens-style well-exposedness weights for natural highlight/shadow balance
- **Ghost rejection** to prevent motion blur from handheld micro-shake between frames
- **Separated YCbCr denoising**:
  - Luma channel: 3×3 edge-preserving bilateral filter — sharpens edges, smooths flat areas
  - Chroma channels: 5×5 luma-guided filter — eliminates colour noise without washing out saturation
- **Noise-floor-gated micro-clarity**: only sharpens edges above a `0.012f` magnitude threshold, preventing noise amplification in dark regions
- Tuned `lumaNr` / `chromaNr` curves with increased `hdrStrength`, `contrast`, and `clarity` for a results that look like a computational photography flagship

#### 📼 LOG Video Recording
Professional videographers can now record in a flat logarithmic tone profile for maximum post-production flexibility.

**How to enable**: Settings → "LOG Video (Flat Profile)" toggle

- 8-point logarithmic `TonemapCurve` applied at the Camera2 request level
- `EDGE_MODE_OFF` + `NOISE_REDUCTION_MODE_HIGH_QUALITY` preserve raw sensor data
- Bitrate boosted 1.35× (up to **105 Mbps**) to retain extra highlight and shadow detail
- **Live flat-log preview**: the viewfinder shows a desaturated, lifted-black ColorMatrix so the footage looks as it will in an editing timeline
- **`LOG` pill** appears in the top-bar during Video mode when active

---

### 📦 Installation

Download `HyperCam-v1.3.1.apk` below and sideload it on any Android 9.0+ device.  
Enable **Install from unknown sources** in Settings → Security if prompted.

> **Recommended**: Android 12+ with a Camera2 FULL or LEVEL_3 device for best results.  
> Android 17 (API 37+) required for background lens warming feature.

---

### 🏗️ Build from Source

```bash
git clone https://github.com/prantopream420/HyperCam.git
cd HyperCam
./gradlew assembleDebug
```

Requires Android Studio Ladybug+, JDK 17, NDK r27+, CMake 3.22.1+.

---

### 📋 Full Changelog

See [CHANGELOG.md](https://github.com/prantopream420/HyperCam/blob/main/CHANGELOG.md) for the complete version history.
