# Tesseract 改字 · Tesseract Editor Android

<p align="center">
  <strong>基于 Tesseract 5.5.1 OCR 的 Android 离线图片文字识别与原图内直接改字应用</strong><br/>
  <em>Offline Android OCR & In-Place Image Text Editor powered by Tesseract 5.5.1</em>
</p>

<p align="center">
  <a href="#中文说明">中文说明</a> ·
  <a href="#english">English</a> ·
  <a href="https://github.com/yghe1118-ship-it/tessoract-app/releases/latest">下载最新 APK / Download APK</a> ·
  <a href="./TEST_REPORT.md">测试报告 / Test Report</a>
</p>

---

<a id="中文说明"></a>
## 中文说明

基于开源 **Tesseract 5.5.1 OCR**（通过 [Tesseract4Android](https://github.com/adaptech-cz/Tesseract4Android) `4.9.0` OpenMP 多线程版本）构建的原生 Android（Kotlin + Jetpack Compose + Material 3）离线图片文字编辑应用。全程本地运行，无需联网或上传隐私图片，即可识别图片中的文字并在原图位置自然擦除重绘。

### 下载安装

- 前往 [Releases 页面](https://github.com/yghe1118-ship-it/tessoract-app/releases/latest) 下载最新的 `TesseractEditor-v*-release.apk`（R8 压缩优化 + v2 签名，约 40.5 MB，支持 Android 7.0 / API 24 及以上全架构设备）。
- 首次启动会自动将内置离线字库解压至应用私有目录，点击首页 **「示例图片」** 即可立刻体验 OCR 识别与原图改字。

### 核心功能

- **原图内直接改字与纯擦除**
  - 利用 Tesseract 5 `ResultIterator` 精准定位每行或每词的边界框；点选任意文字框即可直接修改文本，留空即仅擦除原文字；支持自由新增自定义文字框、拖动移位与拖拽右下角手柄调大小。
- **高保真自然排版还原（`v1.2.0`）**
  - **1:1 实体字高与基线校准**：通过 `Paint.getTextBounds` 反解精确字号，并按原框宽高比自动推算初始字间距与字宽比例，单行按字形实体垂直居中，消除字号偏小与基线错位；
  - **像素级自动识别字重（100–900）与字体风格**：分析框内笔画游程厚度估算 300–900 连续字重（Android 9+ 原生连续字重，低版本辅以亚像素圆角描边），并通过横竖笔画厚度比自动区分 **宋体（Serif）** 与 **黑体（Sans-Serif）**；
  - **支持导入自定义字体**：内置黑体 / 宋体 / 等宽体，并支持在编辑面板直接导入手机中的 `.ttf` / `.otf` / `.ttc` 同款字体；
  - **羽化 + 颗粒噪点质感融合**：自动采样四边背景色做双方向平滑羽化擦除，并在实拍纸张/压缩图上叠加匹配高频背景颗粒；支持边缘柔化（`0–1.8 px`）与不透明度调节；
  - **实时局部原图对比预览**：编辑面板顶部实时渲染带周围原文字上下文的局部预览，支持一键切换「对比原图」。
- **三大版面识别模式与小图智能放大**
  - **自动版面（`PSM 3`）**：适合文档、聊天截图、深色横幅与浅色卡片混排；
  - **海报/卡片（`PSM 6` + Sauvola 自适应二值化）**：专为彩色卡片、带边框海报与促销图优化；
  - **稀疏文字（`PSM 11`）**：适合零散标语与标签；
  - 自动对 `< 1400px` 的小尺寸截图进行 2× 双线性放大识别并映射回原图坐标，大幅提升小字号符号与数字准确率。
- **离线内置字库 + 多镜像按需下载多语种**
  - APK 内置 `tessdata_fast` 的 **简体中文 (`chi_sim`)**、**繁體中文 (`chi_tra`)** 与 **英文 (`eng`)** 字库，开箱即用；
  - 应用内「语言包管理」支持通过三路镜像（含 jsDelivr CDN）按需下载或删除日语、韩语、法语、德语、西班牙语、俄语、阿拉伯语及竖排中文等语言包，支持多语言组合识别。
- **全机型相册兼容与高清导出**
  - 单次读取落盘缓存 + Android 9+ `ImageDecoder`（软件 `ARGB_8888`）+ 低版本 `BitmapFactory`/EXIF 自动降级，兼容一次性相册流、HEIC/WebP、国产 ROM 及外部 App 分享直达；
  - 支持双指缩放/防跳动拖拽、双击复原缩放、撤销/重做历史栈、长按「按住对比」原图，并按原始分辨率导出无损 PNG 或高清 JPEG 至相册或一键分享。

### 本地编译与测试

环境要求：JDK 17+、Android SDK (API 35)、Gradle 8.8+。

```bash
# 运行全部 36 项单元测试与 Robolectric Android 框架集成测试
./gradlew testDebugUnitTest

# 运行 Android Lint 静态检查
./gradlew lintDebug

# 编译 R8 混淆优化并签名的 Release APK（约 41 MB）
./gradlew assembleRelease
```

编译产物位于 `app/build/outputs/apk/release/app-release.apk`。详细的多轮自动化测试与问题修正记录请见 [TEST_REPORT.md](./TEST_REPORT.md)。

---

<a id="english"></a>
## English

A native Android (Kotlin + Jetpack Compose + Material 3) offline OCR and **in-place image text editor**, powered by open-source **Tesseract 5.5.1 OCR** via [Tesseract4Android](https://github.com/adaptech-cz/Tesseract4Android) `4.9.0` (OpenMP multi-threaded variant). All recognition, background erasure, and text rendering run 100% locally on-device with zero cloud uploads.

### Download & Install

- Download the latest `TesseractEditor-v*-release.apk` from [GitHub Releases](https://github.com/yghe1118-ship-it/tessoract-app/releases/latest) (R8-minified, v2-signed, ~40.5 MB universal APK for Android 7.0 / API 24+).
- On first launch, bundled offline OCR models are extracted to app private storage automatically. Tap **"示例图片" (Sample Image)** on the home screen to try OCR and in-place text replacement right away.

### Key Features

- **In-Place Image Text Editing & Pure Erasure**
  - Uses Tesseract 5 `ResultIterator` to detect line-level or word-level bounding boxes; tap any detected box to replace text directly (or leave it empty to erase the original text cleanly). Also supports adding custom text boxes, dragging to reposition, and dragging the corner handle to resize.
- **Natural Typography Matching (`v1.2.0`)**
  - **1:1 Tight-Ink Font Size & Baseline Calibration**: Solves exact `Paint.textSize` via `Paint.getTextBounds` to match original glyph ink height 1:1, auto-estimates initial `letterSpacing` and horizontal `textScaleX`, and vertically centers single-line ink cleanly to eliminate baseline shift.
  - **Pixel-Level Font Weight (100–900) & Serif/Sans Detection**: Analyzes stroke run-length thickness to estimate continuous font weights (300–900, rendered via native API 28+ `Typeface.create(base, weight, italic)` with sub-pixel rounded stroke compensation on older devices), and uses vertical-vs-horizontal stroke anisotropy to distinguish **Serif (宋体)** from **Sans-Serif (黑体)**.
  - **Custom Font Import**: Includes Sans-Serif, Serif, and Monospace styles, plus on-device import of custom `.ttf` / `.otf` / `.ttc` font files directly inside the edit sheet.
  - **Feathered & Grain-Matched Background Erasure**: Samples all four surrounding edges for 2D gradient feathered erasure and matches measured high-frequency paper/camera noise grain; supports adjustable text edge softness (`0–1.8 px`) and opacity.
  - **Real-Time Cropped Before/After Preview**: Live-renders the edited text inside its real surrounding image pixels at the top of the edit sheet with one-tap original comparison while adjusting any slider.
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

### Local Build & Testing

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
