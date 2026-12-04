# Changelog

All notable changes to HyperCam are documented in this file.  
Format follows [Keep a Changelog](https://keepachangelog.com/en/1.0.0/).

---

## [1.4.3] — 2026-12-05

### ✨ What's Improved
- **Outdoor Daylight & Highlight Protection**:
  - Smart scene-luminance detection automatically adjusts exposure bias and HDR brackets in bright sun/sky so clouds and highlights keep their detail instead of blowing out white.
  - Fixed conflicting Camera2 HDR scene mode & ZSL flags during multi-frame bursts so every bracketed frame captures at its true target exposure.
  - Improved C++ tone-mapping highlight roll-off and Mertens HDR fusion so bright skies and deep shadows blend naturally.
- **Crisper, Better-Exposed Front Camera (Selfies)**:
  - Separated front-camera (`LENS_FACING_FRONT`) tuning from the rear camera: dedicated upper-center metering, subtle `-0.25 to -0.50 EV` highlight protection, and proper fixed-focus handling so selfies don't overexpose or stall waiting for AF.
  - Tuned post-processing for the front lens (gentler luma smoothing, stronger chroma noise cleanup, and boosted micro-contrast/clarity) for sharper, higher-contrast portraits without waxy skin.
- **Hand-Shake & Motion Resilience**:
  - Added multi-scale coarse-to-fine global + `4×4` local tile alignment in C++ (`image_processor.cpp`) and sharpest-frame anchor selection so slight hand tremor no longer blurs multi-frame bursts.
  - Handheld shutter speeds are now capped (`1/30s` in Photo/Portrait/Front, `1/15s` in Night) with automatic ISO trade-off to keep shots sharp.
- **Smoother Viewfinder & Background Processing**:
  - YUV-to-RGBA decoding and NDK multi-frame fusion now run on dedicated background threads, keeping the camera preview and shutter responsive.

---

## [1.4.0] — 2026-11-29

### ✨ Added — Strong Image Engine
A complete rework of the still-image processing pipeline that runs on **every lens** (wide, ultra-wide, telephoto, macro, front) and finishes within a short time after the shutter tap.

- **Multi-frame alignment + fusion with ghost rejection** (`alignAndFuseFrames` in `image_processor.cpp`)
  Coarse global translation alignment (luma search) aligns every frame in a burst / EV bracket before fusion, then merges them with Mertens exposure weighting + motion-adaptive ghost rejection. Handles both same-exposure burst stacks and true EV brackets. Falls back to the previous temporal+spatial denoiser when native fusion is unavailable.

- **Zero-tint chroma denoise** (`chromaDenoiseNoTint`)
  Luma-guided chroma-plane filtering with a deep-shadow chroma gate that forces shadows neutral — eliminates colour blotches, colour noise and any colour tint/cast without brightening the shadows.

- **Highlight-recovery tone curve** (`applyHighlightRecoveryTone`)
  Reconstructs clipped highlights from the unclipped channels, applies a filmic shoulder roll-off, and lifts midtones **without** lifting the deep-shadow noise floor — preserves the authenticity of dark scenes instead of forcing a bright, noisy enhancement.

- **South-Asian skin-tone aware colour** (`applySkinToneAwareColor`)
  Detects warm skin-hue pixels (R>G>B, mid luminance) and protects them from over-saturation and harsh contrast, keeping faces natural and even-toned while the rest of the scene stays vivid and clean.

- **Low-light adaptive shutter** (`CameraEngine.computeLowLightExposureBoost`)
  When the metered scene is dim and the user is not in full manual mode, the primary frame's exposure time is lengthened slightly (max ~1.7×) to gain light **in-camera** rather than amplifying noise in post. The rest of the burst keeps the metered exposure for alignment fusion.

### 🔧 Changed
- `ImageProcessor.processPhotoPayload` now runs: align+fusion → zero-tint chroma denoise → highlight-recovery tone → skin-tone-aware colour → optional Leica look → portrait bokeh → Display P3 → watermark.
- `NativeProcessor.kt` exposes new safe wrappers: `alignAndFuseFramesSafe`, `chromaDenoiseNoTintSafe`, `applyHighlightRecoveryToneSafe`, `applySkinToneAwareColorSafe`.
- Version bumped to **1.4.0** (versionCode 8).

### ✅ Verified on device
- Installed and tested on a Samsung SM-S721B (Galaxy S24+) over USB debugging.
- Native library `libhypercam-native.so` loads; all new JNI symbols exported for arm64-v8a / armeabi-v7a / x86_64.
- Two consecutive captures processed and saved to `DCIM/HyperCam/` with no crash, no colour tint, recovered highlights and neutral shadows.

---

## [1.3.1] — 2026-11-28

### 🐛 Fixed
- **Viewfinder stretch on video recording start**  
  Added `PreviewTransformUtils.kt` with a sensor-orientation-aware center-crop matrix (`applyPreviewTransform`). The matrix correctly accounts for 90°/270° sensor buffer swaps, locking the `SurfaceTexture` buffer size to the target video aspect ratio before the `TEMPLATE_RECORD` session opens. The transform is now re-applied on every change to `isRecording`, `previewSize`, `sensorOrientation`, `aspectRatio`, and camera mode.

### ✨ Added
- **Smooth multi-lens zoom transitions** (`ZoomMath.kt`)  
  Perceptual log-space interpolation with a C²-continuous quintic smoothstep `s(u) = 6u⁵ − 15u⁴ + 10u³`. Adaptive duration scales between 220–460 ms based on zoom delta. Frame-rate-independent exponential damping with Gaussian crossover attenuation near 1×/2×/5× lens boundaries eliminates jarring physical-lens handoffs.

- **Android 17+ background lens warming during video**  
  On API 37+, `CameraEngine` calls `cameraManager.concurrentCameraIds` to open all available physical lenses before recording starts. `VideoRecorder` attaches 64×48 `YUV_420_888` keep-alive output configurations per physical lens so the hardware sensor remains warm, eliminating the lag when the user switches lenses mid-recording. Gracefully falls back to standard `[preview, recorder]` outputs if the HAL rejects multi-lens mode.

- **Multi-frame YUV burst capture with HDR exposure bracketing**  
  Switched photo capture pipeline to `YUV_420_888` bursts (4 frames for Photo/Portrait, 5 frames for Night, 1 for 50MP/Video/Manual-Pro). When HDR mode is enabled, three exposures are bracketed automatically (EV 0 / EV −1.3 / EV +1.0 stops) and fused together for a wider dynamic range.

- **Vivo X-series style low-light denoising (NDK C++ pipeline)**  
  `image_processor.cpp` `temporalSpatialDenoise()` rewritten with:
  - Multi-frame HDR exposure fusion with Mertens-style well-exposedness weights and ghost-rejection
  - Separated YCbCr denoising: 5×5-span luma-guided chroma filter + 3×3 edge-preserving luma bilateral filter
  - Noise-floor-gated micro-clarity coring (`edgeMag > 0.012f` threshold) for crisp detail without over-sharpening
  `ImageProcessor.kt` updated with tuned `lumaNr`/`chromaNr` curves and increased `hdrStrength`/`contrast`/`clarity` parameters.

- **LOG Video recording (flat logarithmic tone profile)**  
  New `logVideoEnabled` toggle in Settings ("LOG Video — Flat Profile"). When enabled:
  - A logarithmic `TonemapCurve` (8-point) is applied at the camera capture request level
  - `EDGE_MODE_OFF` and `NOISE_REDUCTION_MODE_HIGH_QUALITY` preserve maximum raw data
  - Bitrate boosted 1.35× (up to 105 Mbps) to retain the extra highlight/shadow detail
  - Live viewfinder shows a flat-log ColorMatrix preview (desaturated + lifted blacks) so what you see reflects the LOG profile
  - `LOG` pill indicator appears in the top bar during Video mode when active

---

## [1.2.1] — 2026-11-28

### ✨ Added
- Predictive back-gesture navigation (Android 14+)
- `DEPTH16` depth buffer support for AI-assisted portrait bokeh
- HyperOS NDK C++ image processing pipeline (3D LUT, bilateral NR, unsharp mask, edge detection)
- Live pinch-to-zoom with real-time CropRegion updates while recording video

### 🐛 Fixed
- Stability improvements to Camera2 session lifecycle on device rotation

---

## [1.1.0] — 2026-11-28

### ✨ Added
- Display cutout safe-area padding for notch/punch-hole displays
- Balanced auto-exposure tuning (metering weighted to subject face)
- Live Leica-inspired color filters: Natural, Vivid, Classic, Monochrom, Chrome, Warm Tone
- ML Kit face-detection-based DSLR-style portrait processing
- Settings screen (resolution, aspect ratio, shutter sound, watermark, timer)

### 🐛 Fixed
- Video recording session failed to restart after first stop — fixed `MediaRecorder` state machine reset

---

## [1.0.0] — 2026-11-28

### 🎉 Initial Release
- Camera2 API foundation with FULL/LEVEL_3 hardware capability detection
- Modes: Photo, Video, Portrait, Night, Pro (manual), 50MP, Panorama
- 4K 60fps HEVC video recording with optional audio
- 0.5×–30× zoom range with physical multi-lens handoff
- Pro controls: ISO 50–12800, shutter 1/8000s–30s, EV ±3, manual WB, manual focus
- Focus peaking overlay via OpenGL ES Sobel edge detection
- Rule-of-Thirds, Golden Ratio, and Crosshair grid overlays
- Leica-style dual-line watermark with GPS/date/focal-length metadata
- Hardware-accelerated OpenGL ES rendering pipeline
- NDK C++ JNI bridge for zero-copy bitmap processing

---

[1.3.1]: https://github.com/prantopream420/HyperCam/releases/tag/v1.3.1
[1.2.1]: https://github.com/prantopream420/HyperCam/releases/tag/v1.2.1
[1.1.0]: https://github.com/prantopream420/HyperCam/releases/tag/v1.1.0
[1.0.0]: https://github.com/prantopream420/HyperCam/releases/tag/v1.0.0
