# Tesseract Editor Android

<p align="center">
  <strong>Offline Android OCR & In-Place Image Text Editor powered by Tesseract 5.5.1</strong>
</p>

<p align="center">
  <strong>English</strong> |
  <a href="./README.zh-CN.md">简体中文</a>
</p>

<p align="center">
  <a href="https://github.com/yghe1118-ship-it/tessoract-app/releases/latest">Download Latest APK</a> ·
  <a href="./TEST_REPORT.md">Test Report</a>
</p>

---

A native Android (Kotlin + Jetpack Compose + Material 3) offline OCR and **in-place image text editor**, powered by open-source **Tesseract 5.5.1 OCR** via [Tesseract4Android](https://github.com/adaptech-cz/Tesseract4Android) `4.9.0` (OpenMP multi-threaded variant). All recognition, background erasure, and text rendering run 100% locally on-device with zero cloud uploads.

## Download & Install

- Download the latest `TesseractEditor-v*-release.apk` from [GitHub Releases](https://github.com/yghe1118-ship-it/tessoract-app/releases/latest) (R8-minified, v2-signed, ~40.5 MB universal APK for Android 7.0 / API 24+).
- On first launch, bundled offline OCR models are extracted to app private storage automatically. Tap **Sample Image (示例图片)** on the home screen to try OCR and in-place text replacement right away.

## Key Features

- **In-Place Image Text Editing & Pure Erasure**
  - Uses Tesseract 5 `ResultIterator` to detect line-level or word-level bounding boxes; tap any detected box to replace text directly, or leave it empty to erase the original text cleanly.
  - Supports adding custom text boxes, dragging boxes to reposition, and dragging the corner handle to resize.
- **Natural Typography Matching (`v1.2.0`)**
  - **1:1 Tight-Ink Font Size & Baseline Calibration**: Solves exact `Paint.textSize` via `Paint.getTextBounds` to match original glyph ink height 1:1, auto-estimates initial `letterSpacing` and horizontal `textScaleX`, and vertically centers single-line ink to eliminate baseline shift.
  - **Pixel-Level Font Weight (100–900) & Serif/Sans Detection**: Analyzes stroke run-length thickness to estimate continuous weights (300–900, rendered natively on Android 9+ via `Typeface.create(base, weight, italic)` with sub-pixel rounded stroke compensation on older devices), and uses vertical-vs-horizontal stroke anisotropy to distinguish **Serif** from **Sans-Serif**.
  - **Custom Font Import**: Built-in Sans-Serif, Serif, and Monospace styles, plus direct import of `.ttf` / `.otf` / `.ttc` font files from device storage inside the edit sheet.
  - **Feathered & Grain-Matched Background Erasure**: Samples all four surrounding edges for 2D gradient feathered erasure and matches measured high-frequency paper/camera noise grain; supports adjustable text edge softness (`0–1.8 px`) and opacity.
  - **Real-Time Cropped Before/After Preview**: Live-renders the edited text inside its actual surrounding image pixels at the top of the edit sheet with one-tap original comparison while adjusting any slider.
- **Three OCR Layout Modes & Smart Small-Image Upscaling**
  - **Auto (`PSM 3`)**: Best for documents, chat screenshots, and mixed dark-banner + light-card layouts.
  - **Poster / Card (`PSM 6` + Sauvola Adaptive Thresholding)**: Empirically tuned to recover text inside colored cards and bordered posters.
  - **Sparse (`PSM 11`)**: Best for scattered labels and signs.
  - Automatically upscales small screenshots (`< 1400px`, up to 2× bilinear) before OCR and maps coordinates back to original pixels, significantly reducing CJK/symbol/digit misreads.
- **Bundled Offline Models + On-Demand Multi-Mirror Language Packs**
  - Ships offline `tessdata_fast` models for **Simplified Chinese (`chi_sim`)**, **Traditional Chinese (`chi_tra`)**, and **English (`eng`)** inside the APK.
  - Built-in Language Manager supports downloading/deleting Japanese, Korean, French, German, Spanish, Russian, Arabic, and vertical Chinese packs with 3-mirror automatic fallback (including jsDelivr CDN) and multi-language OCR combinations.
- **Broad Android Device Compatibility & Full-Res Export**
  - Single-pass cache import (`openInputStream` + `openFileDescriptor` fallback) with Android 9+ `ImageDecoder` (software `ARGB_8888`) and `BitmapFactory`/EXIF fallback — handles one-shot Photo Picker streams, HEIC/WebP, custom OEM galleries, camera capture, and incoming `ACTION_SEND` share intents.
  - Smooth pinch-to-zoom & pan with boundary clamping, double-tap zoom reset, undo/redo history stack, press-and-hold original comparison, and full-resolution lossless PNG / high-quality JPEG export to Gallery or system Share sheet.

## Local Build & Testing

Requirements: JDK 17+, Android SDK (API 35), Gradle 8.8+.

```bash
# Run all 36 unit & Robolectric Android framework integration tests
./gradlew testDebugUnitTest

# Run Android Lint static analysis
./gradlew lintDebug

# Assemble R8-minified & signed Release APK (~41 MB)
./gradlew assembleRelease
```

The Release APK is output to `app/build/outputs/apk/release/app-release.apk`. See [TEST_REPORT.md](./TEST_REPORT.md) for the full multi-round testing, bug-fix, and verification report.
