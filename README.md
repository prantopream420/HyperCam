# HyperCam - Open Source HyperOS-Style Camera App

<p align="center">
  <img src="docs/icon.png" width="128" alt="HyperCam Icon"/>
</p>

<p align="center">
  <b>A professional camera app inspired by Xiaomi HyperOS Camera</b><br>
  Built with Kotlin • Camera2 API • NDK C++ • Jetpack Compose
</p>

---

> See [CHANGELOG.md](CHANGELOG.md) for the full version history.

## ✨ Features

### 📷 Camera Modes
- **Photo** — Smart auto mode with AI scene detection
- **Video** — 4K/1080p/720p recording with stabilization
- **Portrait** — Depth-based bokeh with adjustable blur
- **Night** — Multi-frame stacking for low-light photography
- **Pro** — Full manual controls (ISO, Shutter Speed, EV, WB, Focus)
- **50MP** — Full-resolution sensor capture
- **Panorama** — Wide-angle sweep panorama

### 🎨 Leica-Inspired Processing
- **Leica Natural** — Subtle warm tones, gentle contrast
- **Leica Vivid** — Enhanced saturation, strong contrast
- **Leica Classic** — Film-like aesthetics
- **Leica Monochrom** — Channel-mixed black & white
- **Leica Chrome** — Cross-process artistic look
- **Warm Tone** — Golden hour warmth

### 🎛️ Pro Controls
- **ISO**: Full range (50–12800+) mapped to `SENSOR_SENSITIVITY`
- **Shutter Speed**: 1/8000s to 30s via `SENSOR_EXPOSURE_TIME`
- **EV Compensation**: ±3 stops in 1/3-stop increments
- **White Balance**: Auto + 6 presets (2000K–10000K)
- **Manual Focus**: Full range with focus peaking overlay
- **Focus Peaking**: Real-time Sobel edge detection (OpenGL ES)

### 🖼️ HyperOS-Style UI
- Swipeable mode carousel with Leica red accent dots
- Animated shutter button (photo: white circle, video: red dot → square)
- Semi-transparent control panels
- Pinch-to-zoom with smooth animation
- Tap-to-focus with animated ring indicator
- Grid overlays (Rule of Thirds, Golden Ratio, Crosshair)

### 📝 Watermark Engine
- Leica-style dual-line watermark
- Customizable: device name, date/time, GPS, focal length
- Three styles: Leica, Minimal, Classic

### 🌙 Advanced Low-Light & HDR (v1.3.1)
- **Multi-frame YUV burst capture** — 4–5 frame stacks fused for detail and reduced noise
- **HDR exposure bracketing** — EV 0 / −1.3 / +1.0 stops merged with ghost rejection
- **Vivo X-series style denoising** — separated YCbCr NDK pipeline: luma bilateral filter + 5×5 chroma guidance
- **Noise-floor-gated micro-clarity** — crisp edges without over-sharpening artefacts

### 🚀 Strong Image Engine (v1.4.0)
- **Multi-frame alignment + fusion** — every burst / EV bracket is globally aligned (luma search) before Mertens + ghost-rejection fusion, on **every lens**
- **Zero-tint chroma denoise** — luma-guided chroma filtering with a deep-shadow chroma gate: no colour blotches, no colour noise, no tint/cast
- **Highlight-recovery tone curve** — reconstructs clipped highlights, filmic shoulder roll-off, lifts midtones without lifting the shadow noise floor (dark scenes stay authentic, not forced-bright)
- **South-Asian skin-tone aware colour** — protects warm skin-hue pixels from over-saturation/harsh contrast so faces stay natural and even-toned
- **Low-light adaptive shutter** — slightly longer exposure (max ~1.7×) gains light in-camera when the scene is dim, instead of amplifying noise in post

### 🎥 Smooth Zoom & Multi-Lens (v1.3.1)
- **Quintic smoothstep interpolation** — `s(u) = 6u⁵ − 15u⁴ + 10u³` with log-space perceptual zoom
- **Adaptive transition duration** — 220–460 ms scaled to zoom delta
- **Android 17+ background lens warming** — all physical lenses stay open during video for instant, lag-free switching

### 📼 LOG Video (v1.3.1)
- Logarithmic tone-curve capture for maximum dynamic range in post-production
- Flat-log live viewfinder preview; `LOG` pill indicator in top bar
- Up to 105 Mbps bitrate with edge-mode off and high-quality NR

### ⚡ Performance
- Native C++ image processing via NDK (3D LUT, bilateral NR, unsharp mask, HDR fusion)
- Zero-copy bitmap processing via JNI
- Hardware-accelerated OpenGL ES rendering
- Background thread for all Camera2 operations

## 📱 Compatibility

| Feature | Minimum | Recommended |
|---------|---------|-------------|
| Android | 9.0 (API 28) | 16+ (API 36+) |
| Camera | Camera2 LEGACY | Camera2 FULL/LEVEL_3 |
| RAM | 4 GB | 8 GB+ |
| GPU | OpenGL ES 3.0 | OpenGL ES 3.2 |

## 🏗️ Architecture

```
HyperCam/
├── camera/           # Camera2 API engine, video recorder, focus peaking
├── processing/       # NDK bridge, LUT processor, portrait, watermark
├── ui/
│   ├── theme/        # HyperOS dark theme, Leica colors, typography
│   ├── components/   # Reusable Compose UI components
│   └── screens/      # CameraScreen + ViewModel
├── utils/            # Permissions, media saving, EXIF, sounds, orientation
└── cpp/              # NDK C++ image processing (LUT, NR, sharpen, edge detection)
```

## 🔧 Build

```bash
# Clone
git clone https://github.com/prantopream420/HyperCam.git
cd HyperCam

# Build debug APK
./gradlew assembleDebug

# Build release APK
./gradlew assembleRelease

# Install on device
./gradlew installDebug
```

### Requirements
- Android Studio Ladybug (2024.2.1) or newer
- JDK 17
- Android NDK r27+
- CMake 3.22.1+

## 📄 License

```
MIT License

Copyright (c) 2026 HyperCam Contributors

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT.
```

## 🤝 Contributing

Contributions are welcome! Please:
1. Fork the repository
2. Create a feature branch (`git checkout -b feature/amazing-feature`)
3. Commit your changes (`git commit -m 'Add amazing feature'`)
4. Push to the branch (`git push origin feature/amazing-feature`)
5. Open a Pull Request

## ⚠️ Disclaimer

This is an independent open-source project. "Leica" and "HyperOS" are trademarks
of their respective owners. This app is not affiliated with, endorsed by, or
connected to Xiaomi, Leica, or any other company. The Leica-inspired color
science is an artistic interpretation, not an official implementation.
