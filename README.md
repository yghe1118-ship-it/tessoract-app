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

- **Document Scan & Filter Studio (`v1.3.0`, CamScanner-Style — Zero OpenCV Bloat)**
  - **Auto 4-Corner Detection & Perspective Deskew**: Automatically detects paper edges on dark desks, lets you fine-tune all 4 corners with a real-time **corner magnifier loupe**, supports 90° rotation, and rectifies oblique photos via native `Matrix.setPolyToPoly`.
  - **6 Document Enhancement Filters + Brightness/Contrast**: `Original`, `Magic Color (增亮增彩)`, `Sharp Document (高清文档)`, `Remove Red Stamp (去红章)` (proven 43% → 100% OCR recovery on stamped invoices), `B&W Scan (黑白扫描)` with anti-hollow adaptive thresholding, and `Clean Grayscale (灰度清晰)`, all powered by `O(1)`-per-pixel integral images.
  - **One-Tap PDF Export**: Export edited scans as compact, standards-compliant **PDF 1.4 (`/DCTDecode`)** documents (auto-fitted portrait/landscape A4 or adaptive tall pages for long scrolling screenshots) to `Downloads` or system Share.
- **In-Place Image Text Editing, ROI OCR & Pure Erasure**
  - Uses Tesseract 5 `ResultIterator` with **column-aware table splitting (`v1.3.0`)**: detects line boxes while splitting at wide table column gaps and font-size jumps so editing one cell never erases vertical table borders.
  - **Finger-Drawn ROI Local OCR ("框选改字")**: Draw a box over any missed or complex region to run fast local cropped OCR and jump straight into editing (or erase/retype even unreadable text).
  - Supports **rotation angle (`-45°..+45°`)** for tilted stamps/posters, **tap-to-sample eyedropper (`吸管取色`)** directly on the live crop preview, custom text boxes, drag-to-move/resize, and **anti-data-loss rescan confirmation** (`keep modified edits` vs. `reset all`).
- **Natural Typography Matching (`v1.2.0`)**
  - **1:1 Tight-Ink Font Size & Baseline Calibration**: Solves exact `Paint.textSize` via `Paint.getTextBounds` to match original glyph ink height 1:1, auto-estimates initial `letterSpacing` and horizontal `textScaleX`, and vertically centers single-line ink to eliminate baseline shift.
  - **Pixel-Level Font Weight (100–900) & Serif/Sans Detection**: Analyzes stroke run-length thickness to estimate continuous weights (300–900, rendered natively on Android 9+ via `Typeface.create(base, weight, italic)` with sub-pixel rounded stroke compensation on older devices), and uses vertical-vs-horizontal stroke anisotropy to distinguish **Serif** from **Sans-Serif**.
  - **Custom Font Import**: Built-in Sans-Serif, Serif, and Monospace styles, plus direct import of `.ttf` / `.otf` / `.ttc` font files from device storage inside the edit sheet.
  - **Feathered & Grain-Matched Background Erasure**: Samples all four surrounding edges for 2D gradient feathered erasure and matches measured high-frequency paper/camera noise grain; supports adjustable text edge softness (`0–1.8 px`) and opacity.
  - **Real-Time Cropped Before/After Preview**: Live-renders the edited text inside its actual surrounding image pixels at the top of the edit sheet with one-tap original comparison and tap-to-sample eyedropper.
- **Four OCR Modes, Lossless Long Screenshots & Smart Upscaling**
  - **Auto (`PSM 3`)**: Best for documents, chat screenshots, and mixed dark-banner + light-card layouts.
  - **Document / De-shadow (`v1.3.0`)**: Automatically flattens shadows and suppresses red stamps internally for OCR while preserving the original photo for natural in-place editing.
  - **Poster / Card (`PSM 6` + Sauvola Adaptive Thresholding)**: Empirically tuned to recover text inside colored cards and bordered posters.
  - **Sparse (`PSM 11`)**: Best for scattered labels and signs.
  - **12 MP Lossless Long Screenshots + Automatic Vertical Tiling OCR (`v1.3.0`)**: Preserves native width on tall scrolling screenshots (e.g., `1080×4800`) and automatically tiles OCR with IoU overlap deduplication; upscales small `< 1400px` screenshots 2× before OCR.
- **Bundled Offline Models + On-Demand Multi-Mirror Language Packs**
  - Ships offline `tessdata_fast` models for **Simplified Chinese (`chi_sim`)**, **Traditional Chinese (`chi_tra`)**, and **English (`eng`)** inside the APK.
  - Built-in Language Manager supports downloading/deleting Japanese, Korean, French, German, Spanish, Russian, Arabic, and vertical Chinese packs with 3-mirror automatic fallback (including jsDelivr CDN) and multi-language OCR combinations.
- **Broad Android Device Compatibility & Full-Res Export**
  - Single-pass cache import (`openInputStream` + `openFileDescriptor` fallback) with Android 9+ `ImageDecoder` (software `ARGB_8888`) and `BitmapFactory`/EXIF fallback — handles one-shot Photo Picker streams, HEIC/WebP, custom OEM galleries, camera capture (auto-opens Scan Studio), and incoming `ACTION_SEND` share intents.
  - Smooth pinch-to-zoom & pan with boundary clamping, double-tap zoom reset, undo/redo history stack, press-and-hold original comparison, and full-resolution PNG / JPEG / PDF export.

## Local Build & Testing

Requirements: JDK 17+, Android SDK (API 35), Gradle 8.8+.

```bash
# Run all 41 unit & Robolectric Android framework integration tests
./gradlew testDebugUnitTest

# Run Android Lint static analysis
./gradlew lintDebug

# Assemble R8-minified & signed Release APK (~41 MB)
./gradlew assembleRelease
```

The Release APK is output to `app/build/outputs/apk/release/app-release.apk`. See [TEST_REPORT.md](./TEST_REPORT.md) for the full 6-round testing, bug-fix, and verification report.

### Permanent Release Signing (GitHub Actions)

Configure the following 4 repository secrets under **Settings → Secrets and variables → Actions** so every release is signed with your permanent v2/v3 certificate (supporting seamless in-place upgrades):

- `ANDROID_KEYSTORE_BASE64`: Base64-encoded `.jks` / `.p12` keystore
- `ANDROID_KEYSTORE_PASSWORD`: Keystore password
- `ANDROID_KEY_ALIAS`: Key alias
- `ANDROID_KEY_PASSWORD`: Key password
