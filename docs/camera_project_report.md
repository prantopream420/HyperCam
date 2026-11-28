# HyperCam Android Camera Project – Detailed Technical Report

*Last updated: 2026-11-28*

---

## 1. Overview
**Project Name:** HyperCam  
**Package / App ID:** `com.hypercam` (`com.hypercam.debug` for debug builds)  
**Purpose:** A native Android camera application built with **Jetpack Compose**, **Camera2 API**, and **native C++17 (NDK)** image processing. It provides a Leica-inspired HyperOS-style UI with manual Pro controls, aspect-ratio-accurate viewfinder, multi-lens zoom (`0.5×`–`30×` on logical multi-camera devices), 4K 60fps HEVC video recording, Portrait bokeh, Night mode, 50MP high-res capture, and Leica LUT/watermark processing.

**Verified Target Device:** Google Pixel 7 Pro (`cheetah`), Android 17 (`2A281FDH300CL1`).

---

## 2. Repository Layout
```
C:/Users/HP/.gemini/antigravity/scratch/HyperCam/
├─ app/
│  ├─ build.gradle.kts                          # Module build config (AGP 9.1.0, compileSdk 37, minSdk 28, targetSdk 35, Compose BOM)
│  ├─ proguard-rules.pro                        # Release ProGuard rules
│  └─ src/main/
│     ├─ AndroidManifest.xml                    # Permissions & MainActivity
│     ├─ assets/luts/leica_natural.cube         # Fallback 3D .cube LUT
│     ├─ cpp/
│     │  ├─ CMakeLists.txt                      # CMake 3.22.1, C++17 (-O3 Release, -O2 Debug)
│     │  ├─ image_processor.h                   # Native image buffer & LUT structs
│     │  ├─ image_processor.cpp                 # 3D LUT trilinear interp, tone mapping, bilateral NR, sharpening
│     │  └─ jni_bridge.cpp                      # JNI bindings for NativeProcessor
│     ├─ java/com/hypercam/
│     │  ├─ HyperCamApp.kt                      # Application class (context, StrictMode in debug)
│     │  ├─ MainActivity.kt                     # Single-activity Compose host, edge-to-edge, FLAG_KEEP_SCREEN_ON
│     │  ├─ camera/
│     │  │  ├─ CameraConfig.kt                  # Enums (CameraMode, FlashMode, AspectRatio, VideoQuality, etc.), CameraInfo, CaptureConfig
│     │  │  ├─ CameraEngine.kt                  # Core Camera2 engine (session, AF/AE state machine, zoom, OIS, HDR, ZSL, still capture)
│     │  │  ├─ FocusPeaking.kt                  # OpenGL ES 2.0 Sobel edge-detection overlay renderer
│     │  │  └─ VideoRecorder.kt                 # MediaRecorder + Camera2 TEMPLATE_RECORD (up to 4K 60fps HEVC, EIS/OIS)
│     │  ├─ processing/
│     │  │  ├─ ImageProcessor.kt                # Decode/EXIF-orient → crop → HDR/Night/AI → Leica LUT → Portrait → sharpen → Watermark
│     │  │  ├─ LutProcessor.kt                  # .cube 3D LUT parser & CPU fallback
│     │  │  ├─ NativeProcessor.kt               # JNI wrapper around libhypercam-native.so
│     │  │  ├─ PortraitProcessor.kt             # Skia-accelerated RadialGradient + downscaled box-blur bokeh
│     │  │  └─ WatermarkEngine.kt               # Leica red-dot bottom frame & EXIF telemetry renderer
│     │  ├─ ui/
│     │  │  ├─ components/
│     │  │  │  ├─ ExposureIndicator.kt          # Right-edge EV indicator
│     │  │  │  ├─ FilterSelector.kt             # Leica look strip (Natural, Vivid, Classic, Monochrom, Chrome, Warm)
│     │  │  │  ├─ GalleryPreview.kt             # Bottom-left media thumbnail (opens image/* or video/*)
│     │  │  │  ├─ GridOverlay.kt                # Rule of thirds, golden ratio, crosshair
│     │  │  │  ├─ ManualControlPanel.kt         # Pro mode sliders (ISO, Shutter, EV, WB, Manual Focus)
│     │  │  │  ├─ ModeCarousel.kt               # Swipeable mode selector (PRO, PHOTO, PORTRAIT, VIDEO, NIGHT, 50MP)
│     │  │  │  ├─ ShutterButton.kt              # Animated photo/video shutter button
│     │  │  │  ├─ TopBar.kt                     # Flash, HDR, AI, AspectRatio / VideoQuality pill, Timer, Grid, Watermark, Focus Peaking
│     │  │  │  └─ ZoomControl.kt                # Dynamic zoom pills (e.g. .5×, 1×, 2×, 5×) + fine slider
│     │  │  ├─ screens/
│     │  │  │  ├─ CameraScreen.kt               # Main UI, TextureView + Matrix transform, lifecycle observer, gestures
│     │  │  │  └─ CameraViewModel.kt            # StateFlow orchestration between UI, CameraEngine, VideoRecorder, ImageProcessor, MediaSaver
│     │  │  └─ theme/
│     │  │     ├─ Color.kt                      # LeicaRed, LeicaAmber, HyperCamBlack, OverlayDark, etc.
│     │  │     ├─ Theme.kt                      # Material3 dark theme
│     │  │     └─ Type.kt                       # Typography
│     │  └─ utils/
│     │     ├─ ExifHelper.kt                    # Writes Make, Model, ISO, Shutter, Focal Length, Aperture, GPS
│     │     ├─ MediaSaver.kt                    # Scoped Storage MediaStore saver (DCIM/HyperCam) & latest photo/video query
│     │     ├─ OrientationListener.kt           # 90°-step OrientationEventListener with hysteresis
│     │     ├─ PermissionHandler.kt             # CameraPermissionGate composable
│     │     └─ SoundPlayer.kt                   # Shutter, focus, video start/stop audio
│     └─ res/                                   # Drawables, raw/camera_click.wav, values, xml/file_paths.xml
├─ build.gradle.kts
├─ gradle/wrapper/gradle-wrapper.properties     # Gradle 9.3.1
├─ local.properties                             # sdk.dir=C:\Users\HP\AppData\Local\Android\Sdk
└─ settings.gradle.kts
```

---

## 3. Build & Environment Configuration
- **Gradle Wrapper:** `9.3.1`
- **AGP:** `9.1.0` (`compileSdk = 37`, `minSdk = 28`, `targetSdk = 35`)
- **Kotlin:** `2.0.0`, JVM target `17`
- **Compose BOM:** `androidx.compose:compose-bom:2026.11.01` (includes `ui`, `material3`, `material-icons-extended`, `foundation`, `animation`)
- **NDK / C++:** CMake `3.22.1`, C++17, `c++_shared` STL, ABIs `arm64-v8a`, `armeabi-v7a`, `x86_64`.
  - Release flags: `-O3 -ffast-math -funroll-loops -fvectorize -DNDEBUG`
  - Debug flags: `-O2 -g`
- **Key Libraries:** `kotlinx-coroutines-android:1.9.0`, `lifecycle-viewmodel-compose:2.8.7`, `exifinterface:1.3.7`, `datastore-preferences:1.1.1`, `navigation-compose:2.8.5`, `accompanist-permissions:0.36.0`, `coil-compose:2.7.0`, `media3-common:1.5.1`.

### Build, Install & Run Commands (Windows PowerShell)
```powershell
cd C:\Users\HP\.gemini\antigravity\scratch\HyperCam
.\gradlew.bat assembleDebug --stacktrace
```
**APK Output:** `app/build/outputs/apk/debug/app-debug.apk`

**ADB Install & Launch:**
```powershell
$adb = "C:\Users\HP\AppData\Local\Android\Sdk\platform-tools\adb.exe"
& $adb install -r app\build\outputs\apk\debug\app-debug.apk
& $adb shell am start -n com.hypercam.debug/com.hypercam.MainActivity
```

---

## 4. Architecture & Data Flow

### 4.1 Viewfinder & Aspect Ratio Pipeline
1. `CameraScreen` hosts a `TextureView` inside a container sized to the active ratio (`3:4`, `9:16`, `1:1`, or `fillMaxSize()` for `RATIO_FULL`; `9:16` in `VIDEO` mode).
2. `CameraEngine.choosePreviewSize(targetRatio)` selects the best `SurfaceTexture` output size from `StreamConfigurationMap`, calls `surfaceTexture.setDefaultBufferSize(w, h)`, and emits `_previewSize: StateFlow<Size>`.
3. `applyPreviewTransform(textureView, viewWidth, viewHeight, previewSize)` in `CameraScreen.kt` computes a center-crop `Matrix` (`textureView.setTransform(matrix)`) so the landscape camera buffer maps to the portrait viewfinder with **zero stretching**.
4. Lifecycle events (`ON_PAUSE` / `ON_RESUME`) are observed in `CameraScreen` via `DisposableEffect(LocalLifecycleOwner.current)` to call `viewModel.pauseCamera()` / `viewModel.resumeCamera()`.

### 4.2 Camera2 Capture & Hardware Capabilities
- **`CameraInfo.fromCharacteristics()`** (`CameraConfig.kt`):
  - Uses `CONTROL_ZOOM_RATIO_RANGE` on API 30+ to expose full logical multi-camera zoom (e.g., `0.5×`–`30.0×` on Pixel 7 Pro rear, `1.0×`–`10.0×` front).
  - Queries `getOutputSizes(JPEG)` + `getHighResolutionOutputSizes(JPEG)`, `LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION`, `CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES`, `CONTROL_AVAILABLE_SCENE_MODES` (HDR), `CONTROL_AE_COMPENSATION_RANGE`, and `LENS_INFO_MINIMUM_FOCUS_DISTANCE`.
- **`CameraEngine.kt`**:
  - **Still capture (`captureStillPicture`)**: Uses `TEMPLATE_STILL_CAPTURE` with `JPEG_QUALITY = 98`, `CONTROL_ENABLE_ZSL = true` (API 26+), `getJpegOrientation()` (computed from `sensorOrientation` + `OrientationListener` device rotation + lens facing), and `HIGH_QUALITY` edge/NR/CA/tonemap/shading + OIS.
  - **Preview (`startPreview`)**: Uses `FAST` edge/NR modes for smooth 60fps viewfinder.
  - **AF/AE lock timeout**: `capturePhoto()` sets a `1200ms` timeout runnable on `backgroundHandler` so captures never hang in dark scenes.
  - **Tap-to-focus (`triggerAutofocus`)**: Transforms normalized `(nx, ny)` view coordinates into `SENSOR_INFO_ACTIVE_ARRAY_SIZE` coordinates accounting for `sensorOrientation` and front-camera mirroring.
  - **Session reconfiguration**: `reconfigureSession(previewAspectRatio, targetStillSize)` updates preview buffer size and `ImageReader` without closing the `CameraDevice`.

### 4.3 Post-Processing Pipeline (`ImageProcessor.kt`)
1. `decodeToBitmap(bytes)`: Reads `ExifInterface.TAG_ORIENTATION` from the JPEG bytes (avoids double-rotation) and produces a mutable `ARGB_8888` bitmap.
2. `cropToAspectRatio(bitmap, aspectRatio)`: Center-crops to `4:3`, `16:9`, or `1:1` (skipped for `RATIO_FULL`).
3. `applyAutoEnhancements(...)`: Runs native C++ tone mapping / bilateral NR when `HDR`, `NIGHT`, or `AI` is enabled (skips heavy NR on `>25MP` images to prevent stalls).
4. `applyLeicaColorScience(...)`: Runs native C++ Leica LUT (`Natural`, `Vivid`, `Leica Classic`, `BW Monochrom`, `Leica Chrome`, `Warm Tone`) with `.cube` fallback.
5. `PortraitProcessor.applyPortraitBokeh(...)`: Downscaled separable box-blur + hardware-accelerated Skia `RadialGradient` (`PorterDuff.Mode.DST_OUT`) compositing.
6. `applyFinalSharpening(...)` (skipped on `>25MP`) → `WatermarkEngine.applyWatermark(...)` → `MediaSaver.savePhoto(..., quality = 98)` + `ExifHelper.writeExif(...)`.

### 4.4 Video Recording Pipeline (`VideoRecorder.kt`)
- Supports `VideoQuality`: `UHD_4K_60` (80 Mbps HEVC), `UHD_4K_30` (55 Mbps HEVC), `FHD_1080_60` (32 Mbps HEVC), `FHD_1080_30` (20 Mbps H.264), `HD_720` (10 Mbps H.264), with automatic fallback to `cameraInfo.supportedVideoSizes`.
- Applies `CONTROL_AE_TARGET_FPS_RANGE`, `CONTROL_VIDEO_STABILIZATION_MODE_ON`, `LENS_OPTICAL_STABILIZATION_MODE_ON`, `CONTROL_ZOOM_RATIO`, `FLASH_MODE_TORCH`, EV, and WB to `TEMPLATE_RECORD`.
- Saves MP4 to `DCIM/HyperCam` via `MediaSaver.saveVideo(...)`; `MediaSaver.getLastCapturedMediaUri()` queries both `Images` and `Video` MediaStore tables.

---

## 5. Known Warnings & Future Improvement Ideas
- **Non-blocking compiler warnings:**
  - `Slider(...)` deprecated overload in `ZoomControl.kt` and `ManualControlPanel.kt` (still compiles and works).
  - `MediaStore.Images.Media.LATITUDE` / `LONGITUDE` deprecated in Java (`MediaSaver.kt`).
  - `kotlinCompilerVersion` in `app/build.gradle.kts` and AGP 9.1.0 vs `compileSdk = 37` warning (can suppress with `android.suppressUnsupportedCompileSdk=37.0` in `gradle.properties`).
- **Potential next enhancements:**
  - Wire `FocusPeakingRenderer` (`FocusPeaking.kt`) to live preview frames (currently renders on `GLSurfaceView` with `RENDERMODE_WHEN_DIRTY`).
  - Add RAW (`DNG`) capture support using `ImageFormat.RAW_SENSOR` + `DngCreator` (hardware capability `isRawSupported` is already detected in `CameraInfo`).
  - Implement `CameraMode.PANO` (currently in `CameraMode` enum, not yet in `ModeCarousel`).
  - Add a dedicated Settings screen or in-app gallery viewer.
