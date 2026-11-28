# Changelog

All notable changes to HyperCam are documented in this file.  
Format follows [Keep a Changelog](https://keepachangelog.com/en/1.0.0/).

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
