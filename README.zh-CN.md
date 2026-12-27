# Tesseract 改字（Android）

<p align="center">
  <strong>基于 Tesseract 5.5.1 OCR 的 Android 离线图片文字识别与原图内直接改字应用</strong>
</p>

<p align="center">
  <a href="./README.md">English</a> |
  <strong>简体中文</strong>
</p>

<p align="center">
  <a href="https://github.com/yghe1118-ship-it/tessoract-app/releases/latest">下载最新 APK</a> ·
  <a href="./TEST_REPORT.md">测试与修正报告</a>
</p>

---

基于开源 **Tesseract 5.5.1 OCR**（通过 [Tesseract4Android](https://github.com/adaptech-cz/Tesseract4Android) `4.9.0` OpenMP 多线程版本）构建的原生 Android（Kotlin + Jetpack Compose + Material 3）离线图片文字编辑应用。全程本地运行，无需联网或上传隐私图片，即可识别图片中的文字并在原图位置自然擦除重绘。

## 下载与安装

- 前往 [GitHub Releases](https://github.com/yghe1118-ship-it/tessoract-app/releases/latest) 下载最新的 `TesseractEditor-v*-release.apk`（R8 压缩优化 + v2 签名，约 40.5 MB，支持 Android 7.0 / API 24 及以上全架构设备）。
- 首次启动会自动将内置离线字库解压至应用私有目录，点击首页 **「示例图片」** 即可立刻体验 OCR 识别与原图改字。

## 核心功能

- **扫描全能王级文档扫描与滤镜工作室（`v1.3.0`，零 OpenCV 依赖、体积仍约 41 MB）**
  - **自动四角切边与透视拉正**：自动识别深色桌面上的纸张边界，支持拖拽四角微调并带实时 **角点放大镜（Loupe）**、一键 90° 旋转，使用原生 `Matrix.setPolyToPoly` 精准拉正斜拍文档（拍照后自动进入扫描拉正流程）；
  - **6 种文档扫描滤镜 + 亮度/对比度滑块**：内置「原图」、「增亮增彩」、「高清文档（去阴影飘白）」、「去红章（发票公章实测 OCR 从 43% 恢复至 100%）」、「黑白扫描（防粗体空心自适应二值化）」、「灰度清晰」，基于积分图 `O(1)` 算法流畅实时预览；
  - **一键导出标准 PDF 文档**：内置紧凑 ISO 32000-1 PDF 1.4（`/DCTDecode`）导出器，普通文档自动适配 A4 横/竖版，超长截图自动适配长页不压扁，支持直接保存至系统 `Downloads` 目录或一键分享。
- **原图内直接改字、框选改字与表格防串列**
  - **表格按列智能拆框（`v1.3.0`）**：按列间大空白与字号突变自动拆分成独立单元格框，改表格某一列数字不再误擦竖向表格线；
  - **手指框选局部识别（`框选改字`）**：对漏检、艺术字或局部复杂区域直接手动画框，仅对该小块秒级局部 OCR 并直达编辑面板（即使无法识别也可直接擦除或重打）；
  - 支持 **文字旋转角度（`-45°..+45°`）** 贴合斜拍海报/印章、编辑预览图内 **一键吸管取色（`吸管取色`）**、自由新增/拖拽/缩放文字框，以及 **重识别防丢改字确认**（可选「保留已改文字并补识别」或「清空重识别」）。
- **高保真自然排版还原（`v1.2.0`）**
  - **1:1 实体字高与基线校准**：通过 `Paint.getTextBounds` 反解精确字号，并按原框宽高比自动推算初始字间距与字宽比例，单行按字形实体垂直居中，消除字号偏小与基线错位；
  - **像素级自动识别字重（100–900）与字体风格**：分析框内笔画游程厚度估算 300–900 连续字重（Android 9+ 原生连续字重，低版本辅以亚像素圆角描边），并通过横竖笔画厚度比自动区分 **宋体（Serif）** 与 **黑体（Sans-Serif）**；
  - **支持导入自定义字体**：内置黑体 / 宋体 / 等宽体，并支持在编辑面板直接导入手机中的 `.ttf` / `.otf` / `.ttc` 同款字体；
  - **羽化 + 颗粒噪点质感融合**：自动采样四边背景色做双方向平滑羽化擦除，并在实拍纸张/压缩图上叠加匹配高频背景颗粒；支持边缘柔化（`0–1.8 px`）与不透明度调节；
  - **实时局部原图对比预览**：编辑面板顶部实时渲染带周围原文字上下文的局部预览，支持一键切换「对比原图」与「吸管取色」。
- **四大版面识别模式、12MP 无损长截图与自动分片 OCR**
  - **自动版面（`PSM 3`）**：适合文档、聊天截图、深色横幅与浅色卡片混排；
  - **文档/去阴影（`v1.3.0`）**：OCR 内部自动压平阴影并抑制红章，同时保留原图画质用于无痕改字；
  - **海报/卡片（`PSM 6` + Sauvola 自适应二值化）**：专为彩色卡片、带边框海报与促销图优化；
  - **稀疏文字（`PSM 11`）**：适合零散标语与标签；
  - **1200 万像素预算无损长截图 + 自动纵向分片 OCR（`v1.3.0`）**：`1080×4800` 等长截图 100% 保留原生宽度，识别时自动带重叠纵向切块并用 IoU 去重；对 `< 1400px` 小图自动 2× 放大识别。
- **离线内置字库 + 多镜像按需下载多语种**
  - APK 内置 `tessdata_fast` 的 **简体中文 (`chi_sim`)**、**繁體中文 (`chi_tra`)** 与 **英文 (`eng`)** 字库，开箱即用；
  - 应用内「语言包管理」支持通过三路镜像（含 jsDelivr CDN）按需下载或删除日语、韩语、法语、德语、西班牙语、俄语、阿拉伯语及竖排中文等语言包，支持多语言组合识别。
- **全机型相册兼容与高清导出**
  - 单次读取落盘缓存 + Android 9+ `ImageDecoder`（软件 `ARGB_8888`）+ 低版本 `BitmapFactory`/EXIF 自动降级，兼容一次性相册流、HEIC/WebP、国产 ROM、拍照扫描与外部 App 分享直达；
  - 支持双指缩放/防跳动拖拽、双击复原缩放、撤销/重做历史栈、长按「按住对比」原图，支持导出无损 PNG、高清 JPEG 与标准 PDF 文档。

## 本地编译与测试

环境要求：JDK 17+、Android SDK (API 35)、Gradle 8.8+。

```bash
# 运行全部 41 项单元测试与 Robolectric Android 框架集成测试
./gradlew testDebugUnitTest

# 运行 Android Lint 静态检查
./gradlew lintDebug

# 编译 R8 混淆优化并签名的 Release APK（约 41 MB）
./gradlew assembleRelease
```

编译产物位于 `app/build/outputs/apk/release/app-release.apk`。详细的六轮自动化测试与问题修正记录请见 [TEST_REPORT.md](./TEST_REPORT.md)。

### 固定正式版签名配置（GitHub Actions）

在仓库的 **Settings → Secrets and variables → Actions** 中配置以下 4 个 Secret，后续每个 Release 都会自动使用同一份正式 v2/v3 证书签名（消除调试签名警告，且支持后续版本直接覆盖升级）：

- `ANDROID_KEYSTORE_BASE64`：Base64 编码后的 `.jks` / `.p12` 密钥库内容
- `ANDROID_KEYSTORE_PASSWORD`：密钥库密码
- `ANDROID_KEY_ALIAS`：密钥别名
- `ANDROID_KEY_PASSWORD`：密钥密码
