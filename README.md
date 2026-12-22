# Tesseract 改字 (Tesseract Editor Android)

基于开源 **Tesseract 5.5.1 OCR**（通过 [Tesseract4Android](https://github.com/adaptech-cz/Tesseract4Android) OpenMP 多线程版本）构建的原生 Android（Kotlin + Jetpack Compose + Material 3）离线图片文字识别与**原图内直接改字**应用。

## 核心功能

- **原图内直接改字**：使用 Tesseract OCR 自动识别图片中每行/每词的精准坐标框，点击文字框即可直接替换文字、擦除原文字或留空纯擦除。
- **自动吸色与智能擦除**：
  - 自动采样文字框四周边缘像素（上下左右四边），采用双方向渐变平滑擦除（`智能擦除`），在纯色、轻微渐变或带阴影纸张背景上过渡更自然；
  - 自动从框内前景像素提取原文字墨水色，并支持纯色填充、不擦除、手动选色、字号调节、自动适配框体、粗体/斜体与左/中/右对齐；
  - 支持直接拖动已选中的文字框调整位置，拖拽右下角手柄调整大小。
- **离线内置字库 + 按需下载多语种**：
  - 安装包已内置 `tessdata_fast` 的 **简体中文 (`chi_sim`)**、**繁體中文 (`chi_tra`)** 与 **英文 (`eng`)** 字库，无需联网开箱即用；
  - 应用内「语言包管理」支持按需下载或删除日语、韩语、法语、德语、西班牙语、俄语、阿拉伯语及竖排中文等语言包，支持多语言组合识别（如 `chi_sim+eng`）。
- **专业编辑体验**：
  - 双指缩放与拖拽浏览高清原图；
  - 撤销 / 重做历史栈；
  - 长按「按住对比」即时查看原图与改字后效果；
  - 原始分辨率无损 PNG / 高清 JPEG 合成导出至相册或一键分享；
  - 内置双语测试示例图，并支持从其他 App 直接「分享图片」进入编辑。

## 本地编译

环境要求：JDK 17+、Android SDK (API 35)、Gradle 8.8+。

```bash
# 运行核心算法单元测试
./gradlew testDebugUnitTest

# 编译可安装的 Debug APK
./gradlew assembleDebug
```

编译生成的 APK 位于：
`app/build/outputs/apk/debug/app-debug.apk`
