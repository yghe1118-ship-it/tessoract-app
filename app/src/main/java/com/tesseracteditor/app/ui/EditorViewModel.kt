package com.tesseracteditor.app.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tesseracteditor.app.imaging.ColorSampler
import com.tesseracteditor.app.imaging.ExportFormat
import com.tesseracteditor.app.imaging.ImageIO
import com.tesseracteditor.app.imaging.ImageRenderer
import com.tesseracteditor.app.model.BoxRect
import com.tesseracteditor.app.model.EditableTextBlock
import com.tesseracteditor.app.model.EraseMode
import com.tesseracteditor.app.model.LanguagePack
import com.tesseracteditor.app.model.OcrGranularity
import com.tesseracteditor.app.model.OcrLayoutMode
import com.tesseracteditor.app.ocr.LanguageManager
import com.tesseracteditor.app.ocr.OcrEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.max
import kotlin.math.min

data class EditorUiState(
    val originalBitmap: Bitmap? = null,
    val renderedBitmap: Bitmap? = null,
    val blocks: List<EditableTextBlock> = emptyList(),
    val selectedBlockId: String? = null,
    val editingBlockId: String? = null,
    val showOcrBoxes: Boolean = true,
    val isComparingOriginal: Boolean = false,
    val isInitializingModels: Boolean = true,
    val isScanning: Boolean = false,
    val scanProgress: Int = 0,
    val isExporting: Boolean = false,
    val granularity: OcrGranularity = OcrGranularity.LINE,
    val layoutMode: OcrLayoutMode = OcrLayoutMode.AUTO,
    val selectedLanguageCodes: Set<String> = setOf("chi_sim", "eng"),
    val languages: List<LanguagePack> = emptyList(),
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

    private val downloadProgressMap = mutableMapOf<String, Float>()
    private val downloadErrorMap = mutableMapOf<String, String>()
    private var ocrJob: Job? = null
    private var renderJob: Job? = null
    private var gestureStartSnapshot: List<EditableTextBlock>? = null

    init {
        initializeModels()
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
            downloadingProgress = downloadProgressMap.toMap(),
            errors = downloadErrorMap.toMap()
        )
        _uiState.update { it.copy(languages = list) }
    }

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    fun loadImageFromUri(uri: Uri) {
        ocrEngine.cancelCurrentRecognition()
        ocrJob?.cancel()
        viewModelScope.launch {
            val result = ImageIO.loadBitmapFromUri(getApplication(), uri)
            result.onSuccess { bitmap ->
                setLoadedBitmap(bitmap)
            }.onFailure { err ->
                _uiState.update { it.copy(statusMessage = "加载图片失败：${err.localizedMessage}") }
            }
        }
    }

    fun loadSampleImage() {
        ocrEngine.cancelCurrentRecognition()
        ocrJob?.cancel()
        viewModelScope.launch {
            val bitmap = withContext(Dispatchers.Default) { ImageIO.generateSampleBitmap() }
            setLoadedBitmap(bitmap)
        }
    }

    private fun setLoadedBitmap(bitmap: Bitmap) {
        history.clear()
        _uiState.update {
            it.copy(
                originalBitmap = bitmap,
                renderedBitmap = bitmap,
                blocks = emptyList(),
                selectedBlockId = null,
                editingBlockId = null,
                showOcrBoxes = true,
                isComparingOriginal = false,
                canUndo = false,
                canRedo = false
            )
        }
        runOcr()
    }

    fun runOcr() {
        val bitmap = _uiState.value.originalBitmap ?: return
        ocrEngine.cancelCurrentRecognition()
        ocrJob?.cancel()

        ocrJob = viewModelScope.launch {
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
                    editingBlockId = null
                )
            }

            val state = _uiState.value
            val customBlocksToKeep = state.blocks.filter { it.isCustom }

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
                val combined = detected + customBlocksToKeep
                _uiState.update {
                    it.copy(
                        isScanning = false,
                        scanProgress = 100,
                        blocks = combined,
                        canUndo = false,
                        canRedo = false,
                        statusMessage = if (detected.isEmpty()) {
                            "未检测到明显文字，可尝试切换语言包或「稀疏/海报」模式，或手动添加文字"
                        } else {
                            "识别完成：共发现 ${detected.size} 处文字，点击任意文字框即可直接修改"
                        }
                    )
                }
                scheduleReRender()
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isScanning = false,
                        statusMessage = "OCR 识别中断或失败：${err.localizedMessage}"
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
            val sampled = if (bitmap != null) {
                ColorSampler.sampleBitmap(bitmap, target.originalBounds)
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
                        textColor = sampled?.textColor ?: it.textColor,
                        fontSizePx = sampled?.estimatedFontSizePx ?: it.fontSizePx,
                        autoFitText = true,
                        isBold = false,
                        isItalic = false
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
        val w = bitmap.width.toFloat()
        val h = bitmap.height.toFloat()
        val boxW = (w * 0.48f).coerceIn(140f, w * 0.85f)
        val boxH = (h * 0.08f).coerceIn(48f, h * 0.25f)
        val left = (w - boxW) * 0.5f
        val top = (h - boxH) * 0.5f
        val bounds = BoxRect(left, top, left + boxW, top + boxH)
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
            fontSizePx = (boxH * 0.70f).coerceIn(18f, 120f),
            autoFitText = true
        )

        val current = _uiState.value.blocks
        history.recordBeforeMutation(current)
        val next = current + newBlock
        _uiState.update {
            it.copy(
                selectedBlockId = newBlock.id,
                editingBlockId = newBlock.id,
                showOcrBoxes = true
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
            val bw = block.bounds.width
            val bh = block.bounds.height
            val newLeft = (block.bounds.left + dxImage).coerceIn(0f, max(0f, maxW - bw))
            val newTop = (block.bounds.top + dyImage).coerceIn(0f, max(0f, maxH - bh))
            block.copy(
                bounds = BoxRect(newLeft, newTop, newLeft + bw, newTop + bh),
                isModified = true
            )
        }
        _uiState.update { it.copy(blocks = next) }
        scheduleReRender()
    }

    fun resizeSelectedBlock(dwImage: Float, dhImage: Float) {
        val bitmap = _uiState.value.originalBitmap ?: return
        val selectedId = _uiState.value.selectedBlockId ?: return
        val maxW = bitmap.width.toFloat()
        val maxH = bitmap.height.toFloat()

        val next = _uiState.value.blocks.map { block ->
            if (block.id != selectedId) return@map block
            val newRight = (block.bounds.right + dwImage).coerceIn(block.bounds.left + 28f, maxW)
            val newBottom = (block.bounds.bottom + dhImage).coerceIn(block.bounds.top + 20f, maxH)
            block.copy(
                bounds = BoxRect(block.bounds.left, block.bounds.top, newRight, newBottom),
                isModified = true
            )
        }
        _uiState.update { it.copy(blocks = next) }
        scheduleReRender()
    }

    fun endBoxGesture() {
        val start = gestureStartSnapshot ?: return
        gestureStartSnapshot = null
        if (start != _uiState.value.blocks) {
            history.recordBeforeMutation(start)
            _uiState.update {
                it.copy(canUndo = history.canUndo, canRedo = history.canRedo)
            }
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
        scheduleReRender()
    }

    private fun scheduleReRender() {
        val original = _uiState.value.originalBitmap ?: return
        val blocksSnapshot = _uiState.value.blocks
        renderJob?.cancel()
        renderJob = viewModelScope.launch(Dispatchers.Default) {
            val composed = if (blocksSnapshot.none { it.hasVisualEffect }) {
                original
            } else {
                ImageRenderer.renderFullBitmap(original, blocksSnapshot)
            }
            _uiState.update { it.copy(renderedBitmap = composed) }
        }
    }

    fun toggleShowOcrBoxes() {
        _uiState.update { it.copy(showOcrBoxes = !it.showOcrBoxes) }
    }

    fun setComparingOriginal(comparing: Boolean) {
        _uiState.update { it.copy(isComparingOriginal = comparing) }
    }

    fun updateOcrSettings(granularity: OcrGranularity, layoutMode: OcrLayoutMode, rescan: Boolean) {
        _uiState.update {
            it.copy(granularity = granularity, layoutMode = layoutMode)
        }
        if (rescan && _uiState.value.originalBitmap != null) {
            runOcr()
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
        if (downloadProgressMap.containsKey(code)) return
        downloadErrorMap.remove(code)
        downloadProgressMap[code] = 0.02f
        refreshLanguageList()

        viewModelScope.launch {
            val result = languageManager.downloadLanguage(code) { progress ->
                downloadProgressMap[code] = progress
                refreshLanguageList()
            }
            downloadProgressMap.remove(code)
            result.onSuccess {
                // Automatically select newly downloaded language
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
            if (finalBitmap != original) {
                finalBitmap.recycle()
            }
            _uiState.update {
                it.copy(
                    isExporting = false,
                    statusMessage = result.fold(
                        onSuccess = { msg -> msg },
                        onFailure = { e -> "保存失败：${e.localizedMessage}" }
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
            if (finalBitmap != original) {
                finalBitmap.recycle()
            }
            _uiState.update { it.copy(isExporting = false) }
            result.onSuccess { uri ->
                onShareReady(uri, format.mimeType)
            }.onFailure { e ->
                _uiState.update { it.copy(statusMessage = "导出分享失败：${e.localizedMessage}") }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        ocrEngine.cancelCurrentRecognition()
    }
}
