# Tesseract 改字 (Tesseract Editor Android)

基于开源 **Tesseract 5.5.1 OCR**（通过 [Tesseract4Android](https://github.com/adaptech-cz/Tesseract4Android) OpenMP 多线程版本）构建的原生 Android（Kotlin + Jetpack Compose + Material 3）离线图片文字识别与**原图内直接改字**应用。

> 详细的多轮自动化测试与问题修正记录请见 [TEST_REPORT.md](./TEST_REPORT.md)。

## 核心功能

- **原图内直接改字**：使用 Tesseract 5 OCR 自动识别图片中每行/每词的精准坐标框，点击文字框即可直接替换文字、擦除原文字或留空纯擦除。
- **三大版面识别模式 & 小图智能放大**：
  - **自动版面（PSM 3）**：适合文档、聊天截图、深色横幅+浅色卡片混排；
  - **海报/卡片（PSM 6 + Sauvola 自适应二值化）**：专为彩色卡片、带边框海报与促销图优化；
  - **稀疏文字（PSM 11）**：适合零散标语与标签；
  - 自动对 `< 1400px` 小尺寸截图进行 2× 双线性放大识别并精准映射回原图坐标，显著提升小字号符号与数字识别准确率。
- **自动吸色与智能擦除**：
  - 自动采样文字框四周边缘像素（上下左右四边），采用双方向渐变平滑擦除（`智能擦除`），在纯色、轻微渐变或带阴影纸张背景上过渡更自然；
  - 自动从框内前景像素提取原文字墨水色，并支持纯色填充、不擦除、手动选色、动态字号调节（最高 320px）、自动适配框体、粗体/斜体与左/中/右对齐；
  - 支持直接拖动已选中的文字框调整位置，拖拽右下角手柄调整大小。
- **离线内置字库 + 多镜像按需下载多语种**：
  - 安装包已内置 `tessdata_fast` 的 **简体中文 (`chi_sim`)**、**繁體中文 (`chi_tra`)** 与 **英文 (`eng`)** 字库，无需联网开箱即用；
  - 应用内「语言包管理」支持通过多镜像自动降级（含 jsDelivr CDN）按需下载或删除日语、韩语、法语、德语、西班牙语、俄语、阿拉伯语及竖排中文等语言包。
- **专业编辑与全机型兼容**：
  - 单次读取缓存 + Android 9+ `ImageDecoder`（软件 `ARGB_8888`）+ 低版本 `BitmapFactory`/EXIF 自动降级，兼容一次性相册流、HEIC/WebP 与国产 ROM；
  - 双指缩放与防跳动平滑拖拽、双击复原缩放、撤销/重做历史栈、长按「按住对比」查看原图；
  - 原始分辨率无损 PNG / 高清 JPEG 合成导出至相册或一键分享。

## 本地编译与测试

环境要求：JDK 17+、Android SDK (API 35)、Gradle 8.8+。

```bash
# 运行全部 31 项单元与 Robolectric Android 框架级集成测试
./gradlew testDebugUnitTest

# 运行 Android Lint 静态检查
./gradlew lintDebug

# 编译 R8 优化并签名的 Release 正式 APK（41 MB）
./gradlew assembleRelease
```

编译生成的 Release APK 位于：`app/build/outputs/apk/release/app-release.apk`。
