package com.tesseracteditor.app.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tesseracteditor.app.imaging.ColorSampler
import com.tesseracteditor.app.imaging.DocumentQuad
import com.tesseracteditor.app.imaging.DocumentScanner
import com.tesseracteditor.app.imaging.ExportFormat
import com.tesseracteditor.app.imaging.FontManager
import com.tesseracteditor.app.imaging.ImageIO
import com.tesseracteditor.app.imaging.ImageRenderer
import com.tesseracteditor.app.imaging.ScanFilterMode
import com.tesseracteditor.app.model.BoxRect
import com.tesseracteditor.app.model.CustomFontInfo
import com.tesseracteditor.app.model.EditableTextBlock
import com.tesseracteditor.app.model.EraseMode
import com.tesseracteditor.app.model.LanguagePack
import com.tesseracteditor.app.model.OcrGranularity
import com.tesseracteditor.app.model.OcrLayoutMode
import com.tesseracteditor.app.ocr.LanguageManager
import com.tesseracteditor.app.ocr.OcrEngine
import com.tesseracteditor.app.ocr.OcrResultProcessor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.min

data class EditorUiState(
    val rawImportedBitmap: Bitmap? = null,
    val originalBitmap: Bitmap? = null,
    val renderedBitmap: Bitmap? = null,
    val blocks: List<EditableTextBlock> = emptyList(),
    val selectedBlockId: String? = null,
    val editingBlockId: String? = null,
    val showOcrBoxes: Boolean = true,
    val isComparingOriginal: Boolean = false,
    val isRoiDrawMode: Boolean = false,
    val isScanStudioOpen: Boolean = false,
    val scanQuad: DocumentQuad = DocumentQuad.DEFAULT_INSET,
    val scanFilterMode: ScanFilterMode = ScanFilterMode.ORIGINAL,
    val scanBrightness: Float = 0f,
    val scanContrast: Float = 1.0f,
    val isApplyingScan: Boolean = false,
    val isInitializingModels: Boolean = true,
    val isScanning: Boolean = false,
    val scanProgress: Int = 0,
    val isExporting: Boolean = false,
    val granularity: OcrGranularity = OcrGranularity.LINE,
    val layoutMode: OcrLayoutMode = OcrLayoutMode.AUTO,
    val selectedLanguageCodes: Set<String> = setOf("chi_sim", "eng"),
    val languages: List<LanguagePack> = emptyList(),
    val customFonts: List<CustomFontInfo> = emptyList(),
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val statusMessage: String? = null
) {
    val selectedBlock: EditableTextBlock?
        get() = blocks.firstOrNull { it.id == selectedBlockId }

    val editingBlock: EditableTextBlock?
        get() = blocks.firstOrNull { it.id == editingBlockId }

    val modifiedCount: Int
        get() = blocks.count { it.hasVisualEffect }
}

class EditorViewModel(application: Application) : AndroidViewModel(application) {

    private val languageManager = LanguageManager(application)
    private val ocrEngine = OcrEngine(languageManager)
    private val history = EditorHistory()

    private val _uiState = MutableStateFlow(EditorUiState())
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

    private val downloadProgressMap = ConcurrentHashMap<String, Float>()
    private val downloadErrorMap = ConcurrentHashMap<String, String>()
    private var loadImageJob: Job? = null
    private var ocrJob: Job? = null
    private var renderJob: Job? = null
    private var gestureStartSnapshot: List<EditableTextBlock>? = null

    init {
        initializeModels()
        refreshCustomFonts()
    }

    private fun refreshCustomFonts() {
        val list = FontManager.listCustomFonts(getApplication())
        _uiState.update { it.copy(customFonts = list) }
    }

    fun importCustomFont(uri: Uri) {
        viewModelScope.launch {
            val result = FontManager.importFontFromUri(getApplication(), uri)
            result.onSuccess { font ->
                refreshCustomFonts()
                val editId = _uiState.value.editingBlockId
                if (editId != null) {
                    val target = _uiState.value.blocks.firstOrNull { it.id == editId }
                    if (target != null) {
                        updateBlock(target.copy(customFontPath = font.filePath))
                    }
                }
                _uiState.update { it.copy(statusMessage = "已导入字体：${font.name}") }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(statusMessage = "导入字体失败：${err.localizedMessage ?: "格式不支持"}")
                }
            }
        }
    }

    fun deleteCustomFont(filePath: String) {
        if (FontManager.deleteCustomFont(filePath)) {
            refreshCustomFonts()
            _uiState.update { it.copy(statusMessage = "已删除自定义字体") }
        }
    }

    private fun initializeModels() {
        viewModelScope.launch {
            try {
                languageManager.ensureBundledLanguagesExtracted()
            } catch (e: Exception) {
                _uiState.update { it.copy(statusMessage = "初始化离线字库失败：${e.localizedMessage}") }
            } finally {
                refreshLanguageList()
                _uiState.update { it.copy(isInitializingModels = false) }
            }
        }
    }

    private fun refreshLanguageList() {
        val selected = _uiState.value.selectedLanguageCodes
        val list = languageManager.buildLanguageList(
            selectedCodes = selected,
            downloadingProgress = HashMap(downloadProgressMap),
            errors = HashMap(downloadErrorMap)
        )
        _uiState.update { it.copy(languages = list) }
    }

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    fun showStatusMessage(message: String) {
        _uiState.update { it.copy(statusMessage = message) }
    }

    fun loadImageFromUri(uri: Uri, openScanStudioFirst: Boolean = false) {
        loadImageJob?.cancel()
        ocrEngine.cancelCurrentRecognition()
        loadImageJob = viewModelScope.launch {
            val result = ImageIO.loadBitmapFromUri(getApplication(), uri)
            result.onSuccess { bitmap ->
                if (openScanStudioFirst) {
                    val detectedQuad = withContext(Dispatchers.Default) {
                        DocumentScanner.detectDocumentQuad(bitmap)
                    }
                    setLoadedBitmap(bitmap, autoScan = false, updateRawSource = true)
                    _uiState.update {
                        it.copy(
                            isScanStudioOpen = true,
                            scanQuad = detectedQuad,
                            scanFilterMode = ScanFilterMode.MAGIC_COLOR,
                            scanBrightness = 0f,
                            scanContrast = 1.0f
                        )
                    }
                } else {
                    setLoadedBitmap(bitmap, autoScan = true, updateRawSource = true)
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(statusMessage = "加载图片失败：${err.localizedMessage ?: "未知错误"}")
                }
            }
        }
    }

    fun loadSampleImage() {
        loadImageJob?.cancel()
        ocrEngine.cancelCurrentRecognition()
        loadImageJob = viewModelScope.launch {
            val bitmap = withContext(Dispatchers.Default) { ImageIO.generateSampleBitmap() }
            setLoadedBitmap(bitmap, autoScan = true, updateRawSource = true)
        }
    }

    internal fun setLoadedBitmap(
        bitmap: Bitmap,
        autoScan: Boolean = true,
        updateRawSource: Boolean = true
    ) {
        renderJob?.cancel()
        history.clear()
        gestureStartSnapshot = null
        _uiState.update {
            it.copy(
                rawImportedBitmap = if (updateRawSource) bitmap else it.rawImportedBitmap,
                originalBitmap = bitmap,
                renderedBitmap = bitmap,
                blocks = emptyList(),
                selectedBlockId = null,
                editingBlockId = null,
                showOcrBoxes = true,
                isComparingOriginal = false,
                isRoiDrawMode = false,
                isScanStudioOpen = false,
                scanQuad = if (updateRawSource) DocumentQuad.FULL_IMAGE else it.scanQuad,
                scanFilterMode = if (updateRawSource) ScanFilterMode.ORIGINAL else it.scanFilterMode,
                scanBrightness = if (updateRawSource) 0f else it.scanBrightness,
                scanContrast = if (updateRawSource) 1.0f else it.scanContrast,
                canUndo = false,
                canRedo = false
            )
        }
        if (autoScan) {
            runOcr(keepModifiedBlocks = false)
        }
    }

    fun openDocumentScanStudio() {
        val raw = _uiState.value.rawImportedBitmap ?: _uiState.value.originalBitmap ?: return
        viewModelScope.launch {
            val initialQuad = if (_uiState.value.scanQuad.isFullImage()) {
                withContext(Dispatchers.Default) { DocumentScanner.detectDocumentQuad(raw) }
            } else {
                _uiState.value.scanQuad
            }
            _uiState.update {
                it.copy(
                    isScanStudioOpen = true,
                    isRoiDrawMode = false,
                    scanQuad = initialQuad
                )
            }
        }
    }

    fun closeDocumentScanStudio() {
        _uiState.update { it.copy(isScanStudioOpen = false) }
        // If user came from camera scan and skipped straight through with no blocks yet, run OCR
        if (_uiState.value.originalBitmap != null && _uiState.value.blocks.isEmpty() && !_uiState.value.isScanning) {
            runOcr(keepModifiedBlocks = false)
        }
    }

    fun rotateRawImage90InScanStudio() {
        val raw = _uiState.value.rawImportedBitmap ?: _uiState.value.originalBitmap ?: return
        viewModelScope.launch {
            val rotated = withContext(Dispatchers.Default) { DocumentScanner.rotate90Clockwise(raw) }
            val quad = withContext(Dispatchers.Default) { DocumentScanner.detectDocumentQuad(rotated) }
            _uiState.update {
                it.copy(
                    rawImportedBitmap = rotated,
                    originalBitmap = rotated,
                    renderedBitmap = rotated,
                    scanQuad = quad
                )
            }
        }
    }

    fun applyDocumentScan(
        quad: DocumentQuad,
        filterMode: ScanFilterMode,
        brightness: Float,
        contrast: Float
    ) {
        val raw = _uiState.value.rawImportedBitmap ?: _uiState.value.originalBitmap ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isApplyingScan = true) }
            val processed = withContext(Dispatchers.Default) {
                val warped = DocumentScanner.warpPerspective(raw, quad)
                val enhanced = DocumentScanner.applyEnhancement(warped, filterMode, brightness, contrast)
                if (warped !== raw && warped !== enhanced && !warped.isRecycled) {
                    warped.recycle()
                }
                enhanced
            }
            _uiState.update {
                it.copy(
                    isApplyingScan = false,
                    isScanStudioOpen = false,
                    scanQuad = quad,
                    scanFilterMode = filterMode,
                    scanBrightness = brightness,
                    scanContrast = contrast,
                    statusMessage = "已完成文档透视拉正与「${filterMode.label}」增强，正在识别文字…"
                )
            }
            setLoadedBitmap(processed, autoScan = true, updateRawSource = false)
        }
    }

    internal fun setDetectedBlocksForTest(blocks: List<EditableTextBlock>) {
        history.clear()
        applyBlocksState(blocks)
    }

    fun runOcr(keepModifiedBlocks: Boolean = false) {
        val bitmap = _uiState.value.originalBitmap ?: return
        val previousOcr = ocrJob
        ocrEngine.cancelCurrentRecognition()

        ocrJob = viewModelScope.launch {
            previousOcr?.cancelAndJoin()

            if (_uiState.value.isInitializingModels) {
                languageManager.ensureBundledLanguagesExtracted()
                refreshLanguageList()
                _uiState.update { it.copy(isInitializingModels = false) }
            }

            _uiState.update {
                it.copy(
                    isScanning = true,
                    scanProgress = 0,
                    selectedBlockId = null,
                    editingBlockId = null,
                    isRoiDrawMode = false
                )
            }

            val state = _uiState.value
            val preservedBlocks = if (keepModifiedBlocks) {
                state.blocks.filter { it.hasVisualEffect }
            } else {
                state.blocks.filter { it.isCustom }
            }

            val result = ocrEngine.recognizeTextBlocks(
                originalBitmap = bitmap,
                languages = state.selectedLanguageCodes.toList(),
                granularity = state.granularity,
                layoutMode = state.layoutMode,
                onProgress = { pct ->
                    _uiState.update { it.copy(scanProgress = pct) }
                }
            )

            result.onSuccess { detected ->
                history.clear()
                // Drop newly detected boxes that overlap user-preserved modified blocks
                val filteredNew = if (preservedBlocks.isEmpty()) {
                    detected
                } else {
                    detected.filter { newBlk ->
                        preservedBlocks.none { kept ->
                            OcrResultProcessor.computeIoU(kept.originalBounds, newBlk.originalBounds) >= 0.35f
                        }
                    }
                }
                val combined = filteredNew + preservedBlocks
                _uiState.update {
                    it.copy(
                        isScanning = false,
                        scanProgress = 100,
                        blocks = combined,
                        canUndo = false,
                        canRedo = false,
                        statusMessage = if (filteredNew.isEmpty() && preservedBlocks.isEmpty()) {
                            "未检测到明显文字，可尝试「框选改字」、切换「文档/去阴影」或「海报/卡片」模式"
                        } else if (keepModifiedBlocks && preservedBlocks.isNotEmpty()) {
                            "重新识别完成：保留 ${preservedBlocks.size} 处已改文字，补充 ${filteredNew.size} 处文字框"
                        } else {
                            "识别完成：共发现 ${filteredNew.size} 处文字，点击任意文字框即可直接修改"
                        }
                    )
                }
                scheduleReRender(debounceMs = 0L)
            }.onFailure { err ->
                if (err is CancellationException) {
                    _uiState.update { it.copy(isScanning = false) }
                } else {
                    _uiState.update {
                        it.copy(
                            isScanning = false,
                            statusMessage = "OCR 识别中断或失败：${err.localizedMessage ?: "未知错误"}"
                        )
                    }
                }
            }
        }
    }

    fun toggleRoiDrawMode() {
        _uiState.update {
            val next = !it.isRoiDrawMode
            it.copy(
                isRoiDrawMode = next,
                selectedBlockId = if (next) null else it.selectedBlockId,
                statusMessage = if (next) "请在图片上直接单指拖框，松手即可局部识别并改字" else null
            )
        }
    }

    fun recognizeRegionAndEdit(regionBox: BoxRect) {
        val bitmap = _uiState.value.originalBitmap ?: return
        if (regionBox.width < 14f || regionBox.height < 14f) {
            _uiState.update { it.copy(statusMessage = "框选区域过小，请拉大一些再试") }
            return
        }

        _uiState.update { it.copy(isRoiDrawMode = false, isScanning = true, scanProgress = 35) }
        viewModelScope.launch {
            if (_uiState.value.isInitializingModels) {
                languageManager.ensureBundledLanguagesExtracted()
                refreshLanguageList()
                _uiState.update { it.copy(isInitializingModels = false) }
            }

            val result = ocrEngine.recognizeRegion(
                originalBitmap = bitmap,
                regionBox = regionBox,
                languages = _uiState.value.selectedLanguageCodes.toList()
            )
            result.onSuccess { block ->
                val current = _uiState.value.blocks
                history.recordBeforeMutation(current)
                val next = current + block
                _uiState.update {
                    it.copy(
                        isScanning = false,
                        scanProgress = 100,
                        selectedBlockId = block.id,
                        editingBlockId = block.id,
                        showOcrBoxes = true
                    )
                }
                applyBlocksState(next)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isScanning = false,
                        statusMessage = "局部识别失败：${err.localizedMessage ?: "未知错误"}"
                    )
                }
            }
        }
    }

    fun cancelOcr() {
        ocrEngine.cancelCurrentRecognition()
        ocrJob?.cancel()
        _uiState.update { it.copy(isScanning = false, statusMessage = "已取消识别") }
    }

    fun selectBlock(id: String?, openEditor: Boolean = false) {
        _uiState.update {
            it.copy(
                selectedBlockId = id,
                editingBlockId = if (openEditor && id != null) id else null
            )
        }
    }

    fun openEditorForSelected() {
        val id = _uiState.value.selectedBlockId ?: return
        _uiState.update { it.copy(editingBlockId = id) }
    }

    fun closeEditorSheet() {
        _uiState.update { it.copy(editingBlockId = null) }
    }

    fun updateBlock(updated: EditableTextBlock) {
        val current = _uiState.value.blocks
        history.recordBeforeMutation(current)
        val marked = updated.copy(isModified = true)
        val next = current.map { if (it.id == marked.id) marked else it }
        applyBlocksState(next)
    }

    fun resetBlockToOriginal(id: String) {
        val current = _uiState.value.blocks
        val target = current.firstOrNull { it.id == id } ?: return
        history.recordBeforeMutation(current)
        val next = if (target.isCustom) {
            current.filterNot { it.id == id }
        } else {
            val bitmap = _uiState.value.originalBitmap
            val sampled = if (bitmap != null && !bitmap.isRecycled) {
                ColorSampler.sampleBitmap(bitmap, target.originalBounds)
            } else null
            val calibrated = if (sampled != null) {
                ImageRenderer.calibrateTypographyToBox(
                    sampleText = target.originalText.ifBlank { "国A" },
                    targetBox = target.originalBounds,
                    family = sampled.estimatedFontFamily,
                    customFontPath = null,
                    weight = sampled.estimatedFontWeight,
                    isItalic = sampled.estimatedItalic
                )
            } else null

            current.map {
                if (it.id == id) {
                    it.copy(
                        editedText = it.originalText,
                        bounds = it.originalBounds,
                        isModified = false,
                        eraseMode = EraseMode.SMART_INTERPOLATE,
                        backgroundColor = sampled?.backgroundColor ?: it.backgroundColor,
                        edgeColors = sampled?.edgeColors ?: it.edgeColors,
                        backgroundNoiseStd = sampled?.backgroundNoiseStd ?: it.backgroundNoiseStd,
                        textColor = sampled?.textColor ?: it.textColor,
                        fontSizePx = calibrated?.exactFontSizePx ?: sampled?.estimatedFontSizePx ?: it.fontSizePx,
                        fontFamily = sampled?.estimatedFontFamily ?: it.fontFamily,
                        customFontPath = null,
                        fontWeight = sampled?.estimatedFontWeight ?: 400,
                        letterSpacingEm = calibrated?.letterSpacingEm ?: 0f,
                        textScaleX = calibrated?.textScaleX ?: 1f,
                        rotationDeg = 0f,
                        textSoftnessPx = sampled?.estimatedSoftnessPx ?: 0.35f,
                        textOpacity = 1f,
                        autoFitText = true,
                        isBold = (sampled?.estimatedFontWeight ?: 400) >= 650,
                        isItalic = sampled?.estimatedItalic ?: false
                    )
                } else it
            }
        }
        _uiState.update {
            it.copy(
                editingBlockId = null,
                selectedBlockId = if (target.isCustom) null else it.selectedBlockId
            )
        }
        applyBlocksState(next)
    }

    fun addCustomTextBlock() {
        val bitmap = _uiState.value.originalBitmap ?: return
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return

        val w = bitmap.width.toFloat()
        val h = bitmap.height.toFloat()

        val maxBoxW = max(12f, w * 0.85f)
        val minBoxW = min(140f, maxBoxW)
        val boxW = (w * 0.48f).coerceIn(minBoxW, maxBoxW)

        val maxBoxH = max(12f, h * 0.25f)
        val minBoxH = min(48f, maxBoxH)
        val boxH = (h * 0.08f).coerceIn(minBoxH, maxBoxH)

        val left = max(0f, (w - boxW) * 0.5f)
        val top = max(0f, (h - boxH) * 0.5f)
        val bounds = BoxRect(left, top, min(w, left + boxW), min(h, top + boxH))
        val sampled = ColorSampler.sampleBitmap(bitmap, bounds)

        val newBlock = EditableTextBlock(
            id = UUID.randomUUID().toString(),
            originalText = "",
            editedText = "新文字",
            originalBounds = bounds,
            bounds = bounds,
            confidence = 100f,
            isCustom = true,
            isModified = true,
            eraseMode = EraseMode.TRANSPARENT,
            backgroundColor = sampled.backgroundColor,
            edgeColors = sampled.edgeColors,
            textColor = sampled.textColor,
            fontSizePx = (boxH * 0.70f).coerceIn(12f, 120f),
            autoFitText = true
        )

        val current = _uiState.value.blocks
        history.recordBeforeMutation(current)
        val next = current + newBlock
        _uiState.update {
            it.copy(
                selectedBlockId = newBlock.id,
                editingBlockId = newBlock.id,
                showOcrBoxes = true,
                isRoiDrawMode = false
            )
        }
        applyBlocksState(next)
    }

    fun beginBoxGesture() {
        if (gestureStartSnapshot == null) {
            gestureStartSnapshot = _uiState.value.blocks
        }
    }

    fun dragSelectedBlock(dxImage: Float, dyImage: Float) {
        val bitmap = _uiState.value.originalBitmap ?: return
        val selectedId = _uiState.value.selectedBlockId ?: return
        val maxW = bitmap.width.toFloat()
        val maxH = bitmap.height.toFloat()

        val next = _uiState.value.blocks.map { block ->
            if (block.id != selectedId) return@map block
            val bw = min(block.bounds.width, maxW)
            val bh = min(block.bounds.height, maxH)
            val newLeft = (block.bounds.left + dxImage).coerceIn(0f, max(0f, maxW - bw))
            val newTop = (block.bounds.top + dyImage).coerceIn(0f, max(0f, maxH - bh))
            block.copy(
                bounds = BoxRect(newLeft, newTop, newLeft + bw, newTop + bh),
                isModified = true
            )
        }
        _uiState.update { it.copy(blocks = next) }
        scheduleReRender(debounceMs = 24L)
    }

    fun resizeSelectedBlock(dwImage: Float, dhImage: Float) {
        val bitmap = _uiState.value.originalBitmap ?: return
        val selectedId = _uiState.value.selectedBlockId ?: return
        val maxW = bitmap.width.toFloat()
        val maxH = bitmap.height.toFloat()

        val next = _uiState.value.blocks.map { block ->
            if (block.id != selectedId) return@map block
            val minRight = min(maxW, block.bounds.left + min(28f, maxW))
            val minBottom = min(maxH, block.bounds.top + min(20f, maxH))
            val newRight = (block.bounds.right + dwImage).coerceIn(minRight, maxW)
            val newBottom = (block.bounds.bottom + dhImage).coerceIn(minBottom, maxH)
            block.copy(
                bounds = BoxRect(block.bounds.left, block.bounds.top, newRight, newBottom),
                isModified = true
            )
        }
        _uiState.update { it.copy(blocks = next) }
        scheduleReRender(debounceMs = 24L)
    }

    fun endBoxGesture() {
        val start = gestureStartSnapshot ?: return
        gestureStartSnapshot = null
        if (start != _uiState.value.blocks) {
            history.recordBeforeMutation(start)
            _uiState.update {
                it.copy(canUndo = history.canUndo, canRedo = history.canRedo)
            }
            scheduleReRender(debounceMs = 0L)
        }
    }

    fun undo() {
        val prev = history.undo(_uiState.value.blocks) ?: return
        applyBlocksState(prev)
    }

    fun redo() {
        val next = history.redo(_uiState.value.blocks) ?: return
        applyBlocksState(next)
    }

    private fun applyBlocksState(next: List<EditableTextBlock>) {
        _uiState.update {
            it.copy(
                blocks = next,
                canUndo = history.canUndo,
                canRedo = history.canRedo
            )
        }
        scheduleReRender(debounceMs = 0L)
    }

    private fun scheduleReRender(debounceMs: Long) {
        val original = _uiState.value.originalBitmap ?: return
        if (original.isRecycled) return
        val blocksSnapshot = _uiState.value.blocks
        renderJob?.cancel()
        renderJob = viewModelScope.launch(Dispatchers.Default) {
            if (debounceMs > 0L) {
                delay(debounceMs)
            }
            if (_uiState.value.originalBitmap !== original || original.isRecycled) return@launch
            val composed = if (blocksSnapshot.none { it.hasVisualEffect }) {
                original
            } else {
                ImageRenderer.renderFullBitmap(original, blocksSnapshot)
            }
            if (_uiState.value.originalBitmap === original) {
                _uiState.update { it.copy(renderedBitmap = composed) }
            } else if (composed !== original && !composed.isRecycled) {
                composed.recycle()
            }
        }
    }

    fun toggleShowOcrBoxes() {
        _uiState.update { it.copy(showOcrBoxes = !it.showOcrBoxes) }
    }

    fun setComparingOriginal(comparing: Boolean) {
        _uiState.update { it.copy(isComparingOriginal = comparing) }
    }

    fun updateOcrSettings(
        granularity: OcrGranularity,
        layoutMode: OcrLayoutMode,
        rescan: Boolean,
        keepModifiedBlocks: Boolean = false
    ) {
        _uiState.update {
            it.copy(granularity = granularity, layoutMode = layoutMode)
        }
        if (rescan && _uiState.value.originalBitmap != null) {
            runOcr(keepModifiedBlocks = keepModifiedBlocks)
        }
    }

    fun toggleLanguageSelection(code: String) {
        if (!languageManager.isInstalled(code)) return
        val current = _uiState.value.selectedLanguageCodes.toMutableSet()
        if (current.contains(code)) {
            if (current.size <= 1) {
                _uiState.update { it.copy(statusMessage = "请至少保留一种识别语言") }
                return
            }
            current.remove(code)
        } else {
            current.add(code)
        }
        _uiState.update { it.copy(selectedLanguageCodes = current) }
        refreshLanguageList()
    }

    fun downloadLanguage(code: String) {
        if (downloadProgressMap.putIfAbsent(code, 0.02f) != null) return
        downloadErrorMap.remove(code)
        refreshLanguageList()

        viewModelScope.launch {
            val result = languageManager.downloadLanguage(code) { progress ->
                downloadProgressMap[code] = progress
                refreshLanguageList()
            }
            downloadProgressMap.remove(code)
            result.onSuccess {
                val nextSelected = _uiState.value.selectedLanguageCodes + code
                _uiState.update {
                    it.copy(
                        selectedLanguageCodes = nextSelected,
                        statusMessage = "语言包 $code 下载完成并已启用"
                    )
                }
            }.onFailure { err ->
                downloadErrorMap[code] = err.localizedMessage ?: "下载失败"
            }
            refreshLanguageList()
        }
    }

    fun deleteLanguage(code: String) {
        if (languageManager.deleteLanguage(code)) {
            val nextSelected = (_uiState.value.selectedLanguageCodes - code)
                .ifEmpty { setOf("eng") }
            _uiState.update {
                it.copy(
                    selectedLanguageCodes = nextSelected,
                    statusMessage = "已删除语言包 $code"
                )
            }
            refreshLanguageList()
        }
    }

    fun saveImage(format: ExportFormat) {
        val original = _uiState.value.originalBitmap ?: return
        val blocks = _uiState.value.blocks
        viewModelScope.launch {
            _uiState.update { it.copy(isExporting = true) }
            val finalBitmap = withContext(Dispatchers.Default) {
                ImageRenderer.renderFullBitmap(original, blocks)
            }
            val result = ImageIO.saveToGallery(getApplication(), finalBitmap, format)
            if (finalBitmap !== original && !finalBitmap.isRecycled) {
                finalBitmap.recycle()
            }
            _uiState.update {
                it.copy(
                    isExporting = false,
                    statusMessage = result.fold(
                        onSuccess = { msg -> msg },
                        onFailure = { e -> "保存失败：${e.localizedMessage ?: "未知错误"}" }
                    )
                )
            }
        }
    }

    fun exportAndShare(format: ExportFormat, onShareReady: (Uri, String) -> Unit) {
        val original = _uiState.value.originalBitmap ?: return
        val blocks = _uiState.value.blocks
        viewModelScope.launch {
            _uiState.update { it.copy(isExporting = true) }
            val finalBitmap = withContext(Dispatchers.Default) {
                ImageRenderer.renderFullBitmap(original, blocks)
            }
            val result = ImageIO.exportForShare(getApplication(), finalBitmap, format)
            if (finalBitmap !== original && !finalBitmap.isRecycled) {
                finalBitmap.recycle()
            }
            _uiState.update { it.copy(isExporting = false) }
            result.onSuccess { uri ->
                onShareReady(uri, format.mimeType)
            }.onFailure { e ->
                _uiState.update {
                    it.copy(statusMessage = "导出分享失败：${e.localizedMessage ?: "未知错误"}")
                }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        loadImageJob?.cancel()
        renderJob?.cancel()
        ocrEngine.cancelCurrentRecognition()
    }
}
