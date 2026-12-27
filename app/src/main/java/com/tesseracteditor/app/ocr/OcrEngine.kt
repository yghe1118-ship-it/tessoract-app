package com.tesseracteditor.app.ocr

import android.graphics.Bitmap
import com.googlecode.tesseract.android.TessBaseAPI
import com.tesseracteditor.app.imaging.ColorSampler
import com.tesseracteditor.app.imaging.DocumentScanner
import com.tesseracteditor.app.imaging.ImageRenderer
import com.tesseracteditor.app.imaging.ScanFilterMode
import com.tesseracteditor.app.model.BoxRect
import com.tesseracteditor.app.model.EditableTextBlock
import com.tesseracteditor.app.model.OcrGranularity
import com.tesseracteditor.app.model.OcrLayoutMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Runs Tesseract 5 (via Tesseract4Android OpenMP) to extract positioned text blocks:
 * - Automatic vertical tiling for tall scrolling screenshots (preserves crisp native width)
 * - Column-aware table splitting (prevents erasing vertical gridlines on multi-column rows)
 * - Document shadow/red-stamp enhancement preprocessing mode
 * - Fast Region-of-Interest (ROI) local OCR for user-drawn boxes on complex posters
 */
class OcrEngine(private val languageManager: LanguageManager) {

    private val nativeMutex = Mutex()
    private val activeApi = AtomicReference<TessBaseAPI?>(null)
    private val activeCancelFlag = AtomicReference<AtomicBoolean?>(null)

    fun cancelCurrentRecognition() {
        activeCancelFlag.get()?.set(true)
        try {
            activeApi.get()?.stop()
        } catch (_: Exception) {
        }
    }

    companion object {
        private const val MAX_OCR_DIMENSION = 2200
        private const val MIN_OPTIMAL_OCR_DIMENSION = 1400
        private const val TARGET_UPSCALE_DIMENSION = 1600

        /**
         * Normalizes image resolution for optimal Tesseract 5 LSTM accuracy:
         * - Downscales huge photos (> 2200px) for speed
         * - Upscales small screenshots (< 1400px, up to 2x) to dramatically reduce CJK/symbol errors
         */
        internal fun computeOcrTargetSize(origW: Int, origH: Int): Pair<Int, Int> {
            val longest = max(origW, origH)
            if (longest <= 0) return origW to origH
            return when {
                longest > MAX_OCR_DIMENSION -> {
                    val ratio = MAX_OCR_DIMENSION.toFloat() / longest.toFloat()
                    max(1, (origW * ratio).roundToInt()) to max(1, (origH * ratio).roundToInt())
                }
                longest < MIN_OPTIMAL_OCR_DIMENSION -> {
                    val ratio = (TARGET_UPSCALE_DIMENSION.toFloat() / longest.toFloat()).coerceAtMost(2.0f)
                    max(1, (origW * ratio).roundToInt()) to max(1, (origH * ratio).roundToInt())
                }
                else -> origW to origH
            }
        }
    }

    suspend fun recognizeTextBlocks(
        originalBitmap: Bitmap,
        languages: List<String>,
        granularity: OcrGranularity,
        layoutMode: OcrLayoutMode,
        onProgress: (Int) -> Unit
    ): Result<List<EditableTextBlock>> = withContext(Dispatchers.Default) {
        if (originalBitmap.isRecycled || originalBitmap.width <= 0 || originalBitmap.height <= 0) {
            return@withContext Result.failure(IllegalArgumentException("图片无效或已释放"))
        }

        val cancelFlag = AtomicBoolean(false)

        nativeMutex.withLock {
            if (!currentCoroutineContext().isActive || cancelFlag.get()) {
                return@withLock Result.failure(CancellationException("OCR cancelled"))
            }

            val langString = languages.filter { languageManager.isInstalled(it) }
                .ifEmpty { listOf("eng") }
                .joinToString("+")

            val origW = originalBitmap.width
            val origH = originalBitmap.height
            val tiles = OcrResultProcessor.computeVerticalTiles(origW, origH)
            val allDetections = mutableListOf<RawOcrDetection>()

            val tess = TessBaseAPI { progressValues ->
                // Progress handled per-tile below via activeTileIndex
                if (!cancelFlag.get()) {
                    val tilePct = progressValues.percent.coerceIn(0, 100)
                    onProgress(tilePct)
                }
            }
            activeCancelFlag.set(cancelFlag)
            activeApi.set(tess)

            try {
                val initialized = tess.init(
                    languageManager.tessRootDir.absolutePath,
                    langString,
                    TessBaseAPI.OEM_LSTM_ONLY
                )
                if (!initialized) {
                    return@withLock Result.failure(
                        IllegalStateException("Tesseract 初始化失败，请检查语言包：$langString")
                    )
                }

                tess.setPageSegMode(
                    when (layoutMode) {
                        OcrLayoutMode.AUTO, OcrLayoutMode.DOCUMENT_ENHANCE -> TessBaseAPI.PageSegMode.PSM_AUTO
                        OcrLayoutMode.POSTER -> TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK
                        OcrLayoutMode.SPARSE -> TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT
                    }
                )
                tess.setVariable("preserve_interword_spaces", "1")
                tess.setVariable("user_defined_dpi", "300")
                if (layoutMode == OcrLayoutMode.POSTER) {
                    tess.setVariable("thresholding_method", "2")
                }

                for ((tileIdx, tile) in tiles.withIndex()) {
                    if (cancelFlag.get() || !currentCoroutineContext().isActive) {
                        return@withLock Result.failure(CancellationException("OCR cancelled"))
                    }

                    val tileSource = if (tiles.size == 1) {
                        originalBitmap
                    } else {
                        Bitmap.createBitmap(originalBitmap, tile.left, tile.top, tile.width, tile.height)
                    }

                    val (targetW, targetH) = computeOcrTargetSize(tileSource.width, tileSource.height)
                    var workingBitmap: Bitmap = when {
                        targetW != tileSource.width || targetH != tileSource.height ->
                            Bitmap.createScaledBitmap(tileSource, targetW, targetH, true)
                        tileSource.config != Bitmap.Config.ARGB_8888 ->
                            tileSource.copy(Bitmap.Config.ARGB_8888, false)
                                ?: return@withLock Result.failure(IllegalStateException("无法转换图片格式用于 OCR"))
                        else -> tileSource
                    }

                    // Apply shadow normalization + red-stamp suppression only to the temporary OCR copy
                    var enhancedCopy: Bitmap? = null
                    if (layoutMode == OcrLayoutMode.DOCUMENT_ENHANCE) {
                        enhancedCopy = DocumentScanner.applyEnhancement(
                            workingBitmap,
                            ScanFilterMode.REMOVE_RED_STAMP
                        )
                    }
                    val feedBitmap = enhancedCopy ?: workingBitmap

                    val scaleX = tile.width.toFloat() / feedBitmap.width.toFloat()
                    val scaleY = tile.height.toFloat() / feedBitmap.height.toFloat()

                    try {
                        tess.setImage(feedBitmap)
                        tess.getUTF8Text()

                        if (cancelFlag.get() || !currentCoroutineContext().isActive) {
                            return@withLock Result.failure(CancellationException("OCR cancelled"))
                        }

                        // Always iterate RIL_WORD so LINE mode can perform column-aware table splitting
                        val rawWords = extractLevelDetections(
                            tess = tess,
                            level = TessBaseAPI.PageIteratorLevel.RIL_WORD,
                            cancelFlag = cancelFlag
                        )

                        val tileDetections = if (granularity == OcrGranularity.LINE) {
                            val grouped = OcrResultProcessor.groupWordsIntoColumnAwareLines(rawWords)
                            if (grouped.isNotEmpty()) grouped else extractLevelDetections(
                                tess = tess,
                                level = TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE,
                                cancelFlag = cancelFlag
                            )
                        } else {
                            rawWords
                        }

                        val mapped = OcrResultProcessor.processDetections(
                            rawDetections = tileDetections,
                            scaleXToOriginal = scaleX,
                            scaleYToOriginal = scaleY,
                            originalWidth = tile.width,
                            originalHeight = tile.height
                        ).map { det ->
                            det.copy(bounds = det.bounds.offset(tile.left.toFloat(), tile.top.toFloat()))
                        }
                        allDetections.addAll(mapped)
                        tess.clear()
                    } finally {
                        if (enhancedCopy != null && !enhancedCopy.isRecycled) enhancedCopy.recycle()
                        if (workingBitmap !== tileSource && !workingBitmap.isRecycled) workingBitmap.recycle()
                        if (tileSource !== originalBitmap && !tileSource.isRecycled) tileSource.recycle()
                    }

                    val overallPct = (((tileIdx + 1).toFloat() / tiles.size.toFloat()) * 95f).roundToInt()
                    onProgress(overallPct)
                }

                if (cancelFlag.get() || !currentCoroutineContext().isActive) {
                    return@withLock Result.failure(CancellationException("OCR cancelled"))
                }

                val finalDetections = if (tiles.size > 1) {
                    OcrResultProcessor.deduplicateTileDetections(allDetections)
                } else {
                    allDetections
                }

                val blocks = finalDetections.map { det ->
                    buildCalibratedBlock(originalBitmap, det.text, det.bounds, det.confidence)
                }

                onProgress(100)
                Result.success(blocks)
            } catch (e: CancellationException) {
                Result.failure(e)
            } catch (e: Exception) {
                Result.failure(e)
            } finally {
                activeApi.compareAndSet(tess, null)
                activeCancelFlag.compareAndSet(cancelFlag, null)
                try {
                    tess.recycle()
                } catch (_: Exception) {
                }
            }
        }
    }

    /**
     * Fast Region-of-Interest (ROI) local OCR for a user-drawn rectangle on complex posters/tables.
     * Even if Tesseract cannot read decorative/striped text, returns a fully calibrated block at
     * [regionBox] so the user can erase & type replacement text immediately.
     */
    suspend fun recognizeRegion(
        originalBitmap: Bitmap,
        regionBox: BoxRect,
        languages: List<String>
    ): Result<EditableTextBlock> = withContext(Dispatchers.Default) {
        if (originalBitmap.isRecycled || originalBitmap.width <= 0 || originalBitmap.height <= 0) {
            return@withContext Result.failure(IllegalArgumentException("图片无效或已释放"))
        }

        val clamped = regionBox.clampTo(originalBitmap.width.toFloat(), originalBitmap.height.toFloat())
        val cropL = clamped.left.roundToInt().coerceIn(0, originalBitmap.width - 1)
        val cropT = clamped.top.roundToInt().coerceIn(0, originalBitmap.height - 1)
        val cropW = clamped.width.roundToInt().coerceIn(1, originalBitmap.width - cropL)
        val cropH = clamped.height.roundToInt().coerceIn(1, originalBitmap.height - cropT)

        nativeMutex.withLock {
            val langString = languages.filter { languageManager.isInstalled(it) }
                .ifEmpty { listOf("eng") }
                .joinToString("+")

            val rawCrop = Bitmap.createBitmap(originalBitmap, cropL, cropT, cropW, cropH)
            // Upscale small ROI crops to >= 160px height for crisp single-region LSTM accuracy
            val upscaled = if (cropH < 160) {
                val scale = (160f / cropH.toFloat()).coerceAtMost(3.0f)
                Bitmap.createScaledBitmap(
                    rawCrop,
                    max(1, (cropW * scale).roundToInt()),
                    max(1, (cropH * scale).roundToInt()),
                    true
                )
            } else {
                rawCrop
            }

            val tess = TessBaseAPI()
            var detectedText = ""
            var confidence = 85f

            try {
                if (tess.init(languageManager.tessRootDir.absolutePath, langString, TessBaseAPI.OEM_LSTM_ONLY)) {
                    tess.setVariable("preserve_interword_spaces", "1")
                    tess.setVariable("user_defined_dpi", "300")
                    tess.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK)
                    tess.setImage(upscaled)
                    detectedText = OcrResultProcessor.cleanText(tess.getUTF8Text().orEmpty())
                    confidence = tess.meanConfidence().toFloat().coerceIn(0f, 100f)

                    if (detectedText.isBlank()) {
                        tess.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SINGLE_LINE)
                        tess.setImage(upscaled)
                        detectedText = OcrResultProcessor.cleanText(tess.getUTF8Text().orEmpty())
                        confidence = tess.meanConfidence().toFloat().coerceIn(0f, 100f)
                    }
                }
            } catch (_: Exception) {
                // Fall back gracefully to an empty-text editable block so user can still erase/type
            } finally {
                try { tess.recycle() } catch (_: Exception) {}
                if (upscaled !== rawCrop && !upscaled.isRecycled) upscaled.recycle()
                if (!rawCrop.isRecycled) rawCrop.recycle()
            }

            val block = buildCalibratedBlock(
                originalBitmap = originalBitmap,
                text = detectedText,
                bounds = clamped,
                confidence = if (detectedText.isBlank()) 0f else confidence
            )
            Result.success(block)
        }
    }

    private fun extractLevelDetections(
        tess: TessBaseAPI,
        level: Int,
        cancelFlag: AtomicBoolean
    ): List<RawOcrDetection> {
        val list = mutableListOf<RawOcrDetection>()
        val iterator = tess.resultIterator ?: return list
        try {
            iterator.begin()
            do {
                if (cancelFlag.get()) break
                val text = iterator.getUTF8Text(level)
                val rect = iterator.getBoundingRect(level)
                val conf = iterator.confidence(level)
                if (!text.isNullOrBlank() && rect != null) {
                    list.add(
                        RawOcrDetection(
                            text = text,
                            confidence = conf,
                            bounds = BoxRect(
                                left = rect.left.toFloat(),
                                top = rect.top.toFloat(),
                                right = rect.right.toFloat(),
                                bottom = rect.bottom.toFloat()
                            )
                        )
                    )
                }
            } while (iterator.next(level))
        } finally {
            iterator.delete()
        }
        return list
    }

    private fun buildCalibratedBlock(
        originalBitmap: Bitmap,
        text: String,
        bounds: BoxRect,
        confidence: Float
    ): EditableTextBlock {
        val sampled = ColorSampler.sampleBitmap(originalBitmap, bounds)
        val calibrated = ImageRenderer.calibrateTypographyToBox(
            sampleText = text.ifBlank { "国A" },
            targetBox = bounds,
            family = sampled.estimatedFontFamily,
            customFontPath = null,
            weight = sampled.estimatedFontWeight,
            isItalic = sampled.estimatedItalic
        )
        return EditableTextBlock(
            id = UUID.randomUUID().toString(),
            originalText = text,
            editedText = text,
            originalBounds = bounds,
            bounds = bounds,
            confidence = confidence,
            isCustom = false,
            isModified = false,
            backgroundColor = sampled.backgroundColor,
            edgeColors = sampled.edgeColors,
            backgroundNoiseStd = sampled.backgroundNoiseStd,
            textColor = sampled.textColor,
            fontSizePx = calibrated.exactFontSizePx,
            fontFamily = sampled.estimatedFontFamily,
            fontWeight = sampled.estimatedFontWeight,
            letterSpacingEm = calibrated.letterSpacingEm,
            textScaleX = calibrated.textScaleX,
            textSoftnessPx = sampled.estimatedSoftnessPx,
            isBold = sampled.estimatedFontWeight >= 650,
            isItalic = sampled.estimatedItalic
        )
    }
}
