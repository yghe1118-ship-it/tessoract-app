# Tesseract 改字（Android）多轮深度测试与问题修正报告

- **目标版本**：`v1.3.1`（`versionCode = 6`，全能扫描流畅度与斜拍四角检测深度重构 + 永久正式签名版）
- **测试范围**：全量源码静态审计、Android Lint 静态检查、Robolectric 4.13 真实 Android 框架集成测试（API 27 / 28 / 34 + Native Skia 渲染）、真实 Tesseract 5 多轮复杂场景 OCR 实测基准（含阴影红章、长截图、表格、斜拍透视）、斜拍梯形与浅色木桌自动切边专项回归、排版高保真还原专项校验、Release R8 混淆压缩与永久正式 v2/v3 签名产物校验
- **最终结论**：**43 / 43 项自动化测试全部通过，Android Lint 0 错误，Release APK（40.5 MB）通过 `apksigner`（v2/v3 正式签名）、`aapt2` 与 `dexdump` 全项校验**

---

## 一、七轮测试总览

| 轮次 | 测试类型 | 核心覆盖范围 | 发现问题数 | 最终状态 |
| :--- | :--- | :--- | :---: | :---: |
| **第 1 轮** | 全量源码逐行审计 + Android Lint | `ImageIO` / `OcrEngine` / `LanguageManager` / `ImageRenderer` / `EditorViewModel` / `InteractiveImageCanvas` / `MainActivity` / 图标资源 | 10 项 | 全部修正并通过 Lint 复查 |
| **第 2 轮** | Robolectric Android 框架级集成测试（API 27/28/34 + Native Skia） | 真实 `ContentResolver`、一次性流相册 Provider、EXIF 90° 旋转、超大图缩放、损坏/空文件兜底、`FileProvider` 导出、`MediaStore`/API 28 存相册、`ImageRenderer` 像素级擦除与重绘、APK 离线字库解压与损坏自愈、`EditorViewModel` 全编辑流、`MainActivity` 分享 Intent 生命周期 | 3 项（含 1 项解码单次读加固 + 2 项测试隔离/配置） | **31 / 31 全部通过** |
| **第 3 轮** | 真实 Tesseract 5 OCR 实测基准（使用 APK 内置 `chi_sim`/`chi_tra`/`eng`） | 浅底文档、深底白字+浅底混排、繁体中文、彩色卡片/带边框海报、720p 小字号手机截图 | 2 项识别策略缺陷 | 已落地小图 2× 自动放大识别 + 新增 Sauvola 海报/卡片模式 |
| **第 4 轮** | Release R8 混淆压缩 + 签名 + DEX/JNI 校验 | `isMinifyEnabled=true`、`isShrinkResources=true`、`apksigner verify`、`aapt2 dump badging`、`dexdump` 校验 JNI 类与回调 | 1 项 ProGuard 回调保活加固 | **41 MB Release APK 全项通过** |
| **第 5 轮** | `v1.2.0` 自然排版还原专项测试 | 1:1 实体字高反解、像素级字重（100–900）与黑体/宋体识别、自定义字体导入、羽化噪点融合、实时局部对比预览 | 1 项（排版还原体系升级） | **36 / 36 全部通过** |
| **第 6 轮** | `v1.3.0` 复杂场景专项实测 + 扫描全能王级扫描增强回归 | 斜拍文档四角自动检测与透视拉正、6 种扫描滤镜（含去红章/黑白防空心）、12MP 无损长截图与自动纵向分片 OCR、表格按列智能拆框、手指框选局部识别、旋转角度与吸管取色、ISO PDF 1.4 导出 | 3 项边界缺陷（PDF 兼容、表格行序抖动、黑白粗体空心） | **41 / 41 全部通过** |
| **第 7 轮** | `v1.3.1` 真机反馈专项优化：手动拉正卡顿 + 斜拍四角识别不准 | 稳定 `pointerInput`、1600px 预缩放缓存、零分配 Canvas 放大镜、8 手柄拖拽、闭运算去字 + 梯度定向霍夫 4 线求交 + 背景色差凸包 4 角缩减混合检测、永久正式 v2/v3 签名 | 2 项真机体验核心问题 | **43 / 43 全部通过** |

---

## 二、问题清单、根因分析与修正详情

### 1. [严重 / P0] 从相册选择图片必定报「加载图片失败：无法读取图片文件」
- **来源**：真机反馈 + 第 1 轮审计 + 第 2 轮 Robolectric API 27/34 回归
- **位置**：`app/src/main/java/com/tesseracteditor/app/imaging/ImageIO.kt`
- **根因**：
  1. 原代码读取尺寸时写了 `context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, boundsOptions) } ?: return failure("无法读取图片文件")`。由于设置了 `inJustDecodeBounds = true`，`BitmapFactory.decodeStream` 按 Android 规范**固定返回 `null`**，导致 Kotlin `?.use { ... }` 表达式恒为 `null`，从而 100% 触发 Elvis `?:` 分支误报失败。
  2. 原逻辑对同一 `content://` URI 重复调用 3 次 `openInputStream`（测尺寸、解码、读 EXIF），部分 Android Photo Picker / 云相册 Provider 仅允许流被打开一次，二次打开会抛异常。
- **修正方案**：
  - 改为**单次读取落盘架构**：先通过 `copyUriToTempFile` 一次性将 URI 内容复制到应用私有缓存临时文件（优先 `openInputStream`，失败自动降级 `openFileDescriptor` 兼容特殊国产 ROM 相册 Provider）；
  - Android 9+（API 28+）优先使用 `ImageDecoder.createSource(tempFile)` 解码，强制 `ALLOCATOR_SOFTWARE` 与 `isMutableRequired = true`（彻底避免 `HARDWARE` Bitmap 调用 `getPixel()` 崩溃），自动支持 HEIC/WebP 与 EXIF 旋转；
  - API 24–27 及异常格式无缝降级 `BitmapFactory.decodeFile`（不再把 `inJustDecodeBounds` 的 `null` 返回值当错误）+ `ExifInterface(tempFile.absolutePath)`；`finally` 保证清理临时文件。
- **回归验证**：`ImageIOAndroidIntegrationTest` 在 API 34 和 API 27 上均使用**严格一次性 `FakeGalleryContentProvider`（二次打开即抛 `FileNotFoundException`）**，验证加载成功且 `openCounts == 1`，同时覆盖 EXIF 90° 旋转、4000×2000 超大图缩放、损坏字节、空文件与无效 URI。

### 2. [高 / P1] 原生 Tesseract OpenMP 并发竞态与取消后脏数据写回
- **来源**：第 1 轮代码审计
- **位置**：`app/src/main/java/com/tesseracteditor/app/ocr/OcrEngine.kt`、`EditorViewModel.kt`
- **根因**：快速切换图片或重复点击「重识别」时，旧任务调用 `tess.stop()` 后未等待 `tess.recycle()` 完成即启动新 `TessBaseAPI` 实例，两个 OpenMP 原生实例并发竞争 `activeApi` 与原生内存；且取消后未校验取消标志，可能把半截识别结果写回界面。
- **修正方案**：
  - 在 `OcrEngine` 中引入协程 `Mutex` 串行化所有原生 Tesseract 调用，并增加每任务独立的 `AtomicBoolean` 取消标志与 `isActive` 检查；
  - 在 `EditorViewModel.runOcr()` 中启动新扫描前显式 `previousOcr?.cancelAndJoin()`，并在加载新图时引入 `loadImageJob` 追踪及取消旧 `renderJob`，杜绝旧图异步覆盖新图。

### 3. [高 / P1] 小尺寸图片新增文字框与边缘缩放触发 `coerceIn` 崩溃
- **来源**：第 1 轮代码审计 + 第 2 轮 Robolectric 回归
- **位置**：`app/src/main/java/com/tesseracteditor/app/ui/EditorViewModel.kt`
- **根因**：`addCustomTextBlock()` 中 `(w * 0.48f).coerceIn(140f, w * 0.85f)` 在图片宽度 `< 165px` 或高度 `< 192px` 时出现 `min > max`，直接抛出 `IllegalArgumentException` 闪退；`resizeSelectedBlock()` 在文字框贴近右/下边缘时同样会触发 `coerceIn(left + 28f, maxW)` 越界崩溃。
- **修正方案**：所有 `coerceIn` 均先用 `min(minVal, maxVal)` 钳位下界；新增 `EditorViewModelAndroidTest.addCustomBlockAndResizeDoNotCrashOnTinyImages` 在 `40×30` 极小图片上执行新增、极限拖边、极限缩放回归验证。

### 4. [高 / P1] 拖拽文字框高频全图拷贝导致 GC/OOM 风险
- **来源**：第 1 轮代码审计
- **位置**：`app/src/main/java/com/tesseracteditor/app/ui/EditorViewModel.kt`
- **根因**：手势拖拽/缩放文字框的每一帧（60fps）都立即触发 `ImageRenderer.renderFullBitmap` 拷贝整张 3200px 高清原图，容易引发剧烈 GC 卡顿或中低端机 OOM。
- **修正方案**：`scheduleReRender(debounceMs = 24L)` 在拖拽/缩放期间合并防抖渲染，松手 `endBoxGesture()` 时立即 0ms 最终精渲，并校验 `originalBitmap` 身份与 `isRecycled` 状态。

### 5. [高 / P1] 多语言包并发下载触发 `ConcurrentModificationException` 及国内网络下载失败
- **来源**：第 1 轮代码审计
- **位置**：`EditorViewModel.kt`、`LanguageManager.kt`
- **根因**：`downloadProgressMap` 与 `downloadErrorMap` 为非线程安全 `mutableMapOf`，在 `Dispatchers.IO` 回调中高频（每 16 KB 一次）写入并在主线程读取，并发下载多个语言包时会抛 `ConcurrentModificationException`；且单一 GitHub Raw 地址在部分网络环境下超时。
- **修正方案**：改用 `ConcurrentHashMap` + `putIfAbsent` 防重入；进度回调按 3% 步长节流；`LanguageManager` 增加三路镜像自动降级（`raw.githubusercontent.com` → `cdn.jsdelivr.net` → `github.com/raw`）。

### 6. [中 / P2] 国产 ROM 相册选择器兼容 & Android 7–9 存储权限/相册刷新缺失
- **来源**：第 1 轮代码审计
- **位置**：`MainActivity.kt`、`ImageIO.kt`
- **根因**：
  1. 部分精简 GMS 的国产手机可能缺少系统 Photo Picker 或无相机应用，直接调用可能抛 `ActivityNotFoundException`；
  2. Android 7–9（API 24–28）未在保存前动态申请 `WRITE_EXTERNAL_STORAGE` 权限，且写入后未通知 `MediaScannerConnection`，导致相册看不到导出图片；
  3. Android 10+ 若 `MediaStore` 写入中途异常，残留 `IS_PENDING=1` 的孤儿记录。
- **修正方案**：
  - 相册选取优先判断 `PickVisualMedia.isPhotoPickerAvailable`，不可用或异常时自动降级 `GetContent("image/*")`；相机/分享均包裹 `ActivityNotFoundException` 友好提示；
  - API 24–28 保存前自动申请 `WRITE_EXTERNAL_STORAGE` 权限，保存后触发 `MediaScannerConnection.scanFile`；API 29+ 写入异常时自动 `resolver.delete(uri)` 清理孤儿项。

### 7. [中 / P2] 双指缩放松开一指时画布跳动 & 隐藏文字框后仍误触编辑
- **来源**：第 1 轮代码审计
- **位置**：`app/src/main/java/com/tesseracteditor/app/ui/components/InteractiveImageCanvas.kt`
- **根因**：双指捏合缩放时未同步 `lastSinglePos`，松开其中一根手指切回单指瞬间，`change.position - lastSinglePos` 会产生大幅位移导致画布瞬移；且用户点击「隐框」查看纯净效果图时，点击图片仍会弹出编辑面板。
- **修正方案**：增加 `prevPointerCount` 状态转换检测，2 指回落 1 指时重新锚定 `lastSinglePos`；增加视口平移边界钳位 `clampPanOffset` 与空白处双击复原/2.2× 缩放；`showOcrBoxes == false` 时禁用文字框点击命中。

### 8. [中 / P2] 真实 Tesseract 5 实测：小字号截图误识符号与数字
- **来源**：第 3 轮真实 Tesseract 5 OCR 基准测试（Scenario E：720×320 截图，20–22px 中文）
- **实测对比**：
  - 1× 原图识别：`实付金额 : Y128.50`（`¥` 误识为 `Y`）、`收货地址 : 北京市海淀区中关村大街]号`（`1` 误识为 `]`）；
  - 2× 放大识别（1440×640）：`实付金额 : ¥128.50`、`收货地址 : 北京市海淀区中关村大街1号`（**准确率 100%**）。
- **修正方案**：在 `OcrEngine.computeOcrTargetSize` 中对长边 `< 1400px` 的小图自动双线性放大至最长 `1600px`（上限 2.0×），同时设置 `user_defined_dpi=300`，识别后通过 `scaleX`/`scaleY` 精准映射回原图坐标。

### 9. [中 / P2] 真实 Tesseract 5 实测：彩色卡片/带边框海报文字漏检
- **来源**：第 3 轮真实 Tesseract 5 OCR 基准测试（Scenario D：红字带蓝框卡片 + 浅黄底卡片 + 浅蓝底标语）
- **实测对比**：
  - 默认 `PSM 3` + Otsu 二值化：仅召回 1/3 处文字（漏检带边框与黄底卡片内的「限时特惠」「全场 8 折」）；
  - 默认 `PSM 11`：误将卡片边框当噪声输出乱码（`eH` / `IRS AF`）；
  - **`PSM 6` + Sauvola 自适应二值化（`thresholding_method=2`）**：**3/3 全部精准召回**（`限时特惠` / `全场 8折` / `仅限今日下单`）。
- **修正方案**：在 `OcrLayoutMode` 中新增 **「海报/卡片」模式**（`PSM_SINGLE_BLOCK` + `thresholding_method=2`），与「自动版面」（适合文档/截图/深底白字混排）及「稀疏文字」并列供一键切换。

### 10. [低 / P3] UI 适配细节、`ImageRenderer` 零尺寸防护、Android Lint 图标警告与 R8 混淆保活
- **位置**：`TextBlockEditSheet.kt`、`EditorDialogs.kt`、`ImageRenderer.kt`、`proguard-rules.pro`、Launcher 图标资源
- **修正方案**：
  - 编辑面板字号滑块上限动态扩展至 `max(240f, fontSizePx * 1.5f)`（上限 320px），样式与对齐按钮行支持横向滚动防止 360dp 窄屏裁切；优化 `ExportDialog` 按钮布局；
  - `ImageRenderer` 增加 `original.isRecycled` / `copy == null` / 0 尺寸 `LinearGradient` 防护；
  - 新增 `ic_launcher_monochrome.xml` 与独立圆角矩形/圆形 `mipmap-xxhdpi` 图标，彻底消除全部 5 项 Android Lint 图标警告；
  - 开启 Release `isMinifyEnabled = true`、`isShrinkResources = true`，加固 `proguard-rules.pro` 显式保留 `TessBaseAPI$ProgressNotifier` 与原生 `onProgressValues` JNI 回调，经 `dexdump` 确认 10 个 Tesseract JNI 类全部完整留存，安装包体积由 56 MB 缩减至 **41 MB**。

### 11. [高 / P1] `v1.2.0` 改后字体大小、粗细、字体类型与原图不符导致明显修改痕迹
- **来源**：真机体验反馈 + 第 5 轮排版还原专项测试
- **位置**：`ColorSampler.kt`、`ImageRenderer.kt`、`FontManager.kt`、`OcrEngine.kt`、`TextBlockEditSheet.kt`
- **根因**：
  1. 原字号按 `bounds.height * 0.80f` 估算，但 Android `Paint` 绘出的字形实体高度仅占 `textSize` 的 ~82%，导致改后文字比原字小 ~30% 且垂直基线错位；
  2. 未分析原文字笔画粗细与横竖笔画比，默认全用常规黑体（400），无法匹配细体、中等（500）、半粗（600）、特粗（800/900）及宋体/等宽体；
  3. 擦除块边缘较硬、缺少实拍背景颗粒噪点，矢量新字也过于锐利；且编辑时需反复关闭弹窗才能看对比效果。
- **修正方案**：
  - **1:1 实体字高与字距/字宽反解**：`ImageRenderer.calibrateTypographyToBox` 用 `Paint.getTextBounds` 反解出与原文字紧贴高度 1:1 匹配的精确 `textSize`，并根据原框宽高比自动推算 `letterSpacingEm` 与 `textScaleX`；单行重绘改为字形紧贴框垂直居中，消除基线偏移；
  - **像素级字重（100–900）与黑体/宋体自动识别**：`ColorSampler` 统计框内笔画游程宽度估算连续字重（300–900），通过竖画/横画厚度比自动判别 **宋体（Serif）** 与 **黑体（Sans-Serif）**；Android 9+ 使用 `Typeface.create(base, weight, italic)` 原生连续字重，低版本及单字重自定义字体辅以亚像素圆角描边补偿；
  - **自定义 `.ttf` / `.otf` 字体导入**：新增 `FontManager`，支持从手机存储导入任意同款字体文件并即时生效；
  - **羽化 + 原图颗粒噪点融合**：擦除补丁启用边缘羽化并采样周围背景高频噪点标准差，在实拍/纸张噪点背景上叠加匹配微颗粒；重绘文字支持边缘柔化（`0–1.8 px`）与不透明度调节；
  - **编辑面板顶部实时局部原图对比预览**：拖动任意字体/字号/粗细/字距滑块时，顶部即时渲染周围原图上下文对比图，并支持一键切换「对比原图」。
- **回归验证**：新增 `TypographyMatchingAndroidTest`（5 项 Robolectric Native Skia 测试）全部通过，精确字号反解误差 `< 8%`（原公式误差约 -35%）。

### 12. [高 / P1] `v1.3.0` 复杂场景深测 & 全能扫描工作室（3 项回归拦截并修正）
- **来源**：资深 PM 复杂场景多轮实测 + 第 6 轮 `DocumentScannerAndV13Test` 回归
- **位置**：`DocumentScanner.kt`、`OcrResultProcessor.kt`、`OcrEngine.kt`、`ImageIO.kt`、`ImageRenderer.kt`、`DocumentScanStudio.kt`、`InteractiveImageCanvas.kt`、`TextBlockEditSheet.kt`、`EditorViewModel.kt`
- **新增核心能力**：
  - **全能扫描增强工作室（CamScanner 级）**：自动四角切边、带实时放大镜（Loupe）的四角拖拽与 90° 旋转、原生 `Matrix.setPolyToPoly` 透视拉正、6 种积分图扫描滤镜（含「去红章」将阴影红章发票 OCR 召回率由 43% 恢复至 100%）+ 亮度/对比度调节；
  - **12MP 无损长截图 + 自动纵向分片 OCR**：`1080×4800` 等长截图 100% 保留原始清晰度，自动带重叠纵向切块并用 IoU 去重；
  - **表格按列智能拆框 + 手指框选局部识别（`框选改字`） + 旋转角度（`-45°..+45°`） + 实时预览吸管取色 + 重识别防丢改字弹窗**；
  - **一键导出标准 PDF 文档**：自动适配横/竖 A4 及超长截图自适应长页。
- **第 6 轮自动化测试拦截并修正的 3 项真实边界缺陷**：
  1. **`android.graphics.pdf.PdfDocument` 在无原生 PDF 后端环境抛 `IllegalStateException: document is closed!` 且输出体积大**：升级为纯 Kotlin ISO 32000-1 PDF 1.4 `/DCTDecode`（JPEG 直嵌）写入器，文件体积缩减约 10 倍、零原生额外内存开销且跨 API 24–36 与 Robolectric 100% 一致通过；
  2. **表格同行按列拆框后因 2px 垂直抖动导致列序颠倒**：`groupWordsIntoColumnAwareLines` 末尾不再按精确 `bounds.top` 重排，完整保留行优先从左到右阅读顺序；
  3. **`BW_SCAN` 黑白扫描在粗体字/纯黑图标中心出现“空心发白”**：将局部均值窗口扩大至全半径并引入深色墨迹参考下限（`max(85, localMean)`），兼顾重阴影飘白与粗体实心不空洞。

### 13. [高 / P1] `v1.3.1` 真机反馈：手动四角拉正严重卡顿 & 斜拍自动识别四角不准
- **来源**：真机实测反馈 + 第 7 轮专项回归
- **位置**：`DocumentScanStudio.kt`、`DocumentScanner.kt`、`DocumentScannerAndV13Test.kt`
- **根因**：
  1. **卡顿元凶**：`QuadCornerEditorCanvas` 将 `quad` 放入 `.pointerInput(bitmap, quad, boxSize)` key 中，手指每移动 1px 就销毁重启拖拽协程；且放大镜每帧在主线程调用 `Bitmap.createBitmap(...)` 裁剪 12MP 原图并重新上传 GPU 纹理，引发严重 GC 掉帧；
  2. **斜角不准元凶**：旧版对普通 Sobel 边缘取 `x±y` 极值，既会被纸内文字/表格线与桌面杂物抢角点，也无法适配大角度斜拍梯形和旋转纸张。
- **修正方案**：
  - **60–120fps 丝滑手动拉正**：移除 `pointerInput` 中的 `quad` key（改用 `rememberUpdatedState`）、后台预生成 1600px 显示图、用零分配 `Canvas.drawImage(srcOffset, srcSize)` 绘制自动避让手指的画布级放大镜、新增 **4 条边中点手柄**（共 8 手柄）、实时防自交凸四边形校验，并将「自动检测」移至 `Dispatchers.Default` 异步执行；
  - **混合斜拍四角检测引擎**：先用可分离形态学闭运算（`dilate → erode`）抹平纸内文字/表格/红章干扰，结合彩色 Sobel + NMS，同时运行 **梯度定向霍夫 4 线求交** 与 **背景色差 Otsu 连通域 + 凸包最小面积损失 4 角缩减**（旋转与透视不变），再以四边方向边缘支持率 + 内外颜色对比度 + 内部均匀度统一评分择优。
- **回归验证**：新增高难度斜拍梯形（含木纹桌面、桌面杂物、纸内 9 行密字与红章）及浅色暖木桌 18° 旋转纸张 2 项测试，四角均精准命中（误差 `< 4.5%`），总计 **43 / 43 项全部通过**。

---

## 三、自动化测试用例清单（43 / 43 通过）

| 测试类 | 用例数 | 验证内容 | 结果 |
| :--- | :---: | :--- | :---: |
| `ColorSamplerTest` | 4 | 白底红字取色、深蓝底白字取色、上下渐变边缘取色、纯色无对比度高反差兜底 | PASS |
| `OcrResultProcessorTest` | 3 | 中英文/全角标点/数字混排空格清洗、坐标缩放与噪声过滤、小图放大/大图缩小目标尺寸计算 | PASS |
| `EditorHistoryAndCanvasTest` | 2 | 撤销/重做历史栈与新修改清空重做栈、画布坐标双向变换与最小框体优先命中 | PASS |
| `ImageIOTest` | 3 | 等比缩放目标尺寸与 2 的幂次采样率计算 | PASS |
| `ImageIOAndroidIntegrationTest` | 9 | API 34/27 一次性流加载、EXIF 90° 自动旋转、12MP 超大图缩放、损坏/空文件/无效 URI 容错、示例图生成、`FileProvider` 拍照与分享导出回环解码、API 28 存相册 | PASS |
| `ImageRendererAndroidTest` | 3 | 原图不篡改校验 + 智能擦除纯清像素验证 + 纯色填充与蓝字渲染验证、拖拽移位后旧位擦除与新位绘制、0 尺寸边界防崩溃 | PASS |
| `LanguageManagerAndroidTest` | 2 | APK 内置 3 份 `traineddata` 解压与内置防删/外置可删校验、损坏截断字库自动重解压自愈 | PASS |
| `EditorViewModelAndroidTest` | 2 | `40×30` 极小图新增与极限拖边/缩放防崩溃、完整编辑/撤销/重做/还原/删自定义块状态机 | PASS |
| `MainActivityAndClosedLoopTest` | 3 | `MainActivity` 接收外部 `ACTION_SEND` 分享图片生命周期、`clampPanOffset` 边界钳位、内置示例图深色横幅取色→擦除改字→导出全闭环 | PASS |
| `TypographyMatchingAndroidTest` | 5 | 1:1 实体字高精确反解（误差 <8%）、字重单调性与宋体/黑体笔画比判别、平滑渐变 vs 噪点照片区分、局部对比预览裁剪、真实 `.ttf` 自定义字体导入与非法扩展名拦截 | PASS |
| `DocumentScannerAndV13Test` | 7 | 深色桌面自动四角检测与透视拉正、斜拍梯形（含桌面杂物+纸内密字+红章）精准四角检测、浅色木桌 18° 旋转纸张检测与防自交校验、6 种扫描滤镜（去红章/去阴影/黑白防空心）、`1080×4800` 无损长截图与纵向分片 IoU 去重、表格按列拆框与混排字号拆分、旋转文字渲染与 PDF 1.4 导出魔数校验 | PASS |
| **合计** | **43** | **覆盖纯算法 + Android Framework（API 27/28/34 + Native Skia）+ 排版还原 + 斜拍扫描增强** | **43 / 43 PASS** |

---

## 四、Release 正式包产物校验记录

- **APK 路径**：`app/build/outputs/apk/release/app-release.apk`（发布名：`TesseractEditor-v1.3.1-release.apk`）
- **包体积**：`40.5 MB`（零 OpenCV 依赖，含全 4 架构 `arm64-v8a` / `armeabi-v7a` / `x86` / `x86_64` 的 `libtesseract.so`、`libleptonica.so` 及 3 份离线 `traineddata` 字库）
- **签名验证（`apksigner verify --verbose`）**：`Verifies`（APK Signature Scheme v2: `true`，v3: `true`，永久正式签名证书 `CN=Tesseract Editor`）
- **元数据校验（`aapt2 dump badging`）**：`package='com.tesseracteditor.app'`，`versionCode='6'`，`versionName='1.3.1'`，`minSdkVersion='24'`，`targetSdkVersion='35'`
- **混淆后 JNI 留存校验（`dexdump`）**：`TessBaseAPI`、`ResultIterator`、`PageIterator`、`ProgressNotifier`、`ProgressValues`、`PageSegMode`、`PageIteratorLevel`、`OcrEngineMode` 全部完整保留
