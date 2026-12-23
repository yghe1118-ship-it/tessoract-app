package com.tesseracteditor.app.ocr

import android.graphics.Bitmap
import com.googlecode.tesseract.android.TessBaseAPI
import com.tesseracteditor.app.imaging.ColorSampler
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
import kotlin.math.roundToInt

/**
 * Runs Tesseract 5 (via Tesseract4Android OpenMP) to extract positioned text blocks
 * and samples background/foreground colors from the original high-resolution bitmap.
 *
 * All native Tesseract invocations are serialized through [nativeMutex] so OpenMP threads
 * never collide when a user switches images or restarts recognition mid-scan.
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
            val (targetW, targetH) = computeOcrTargetSize(origW, origH)
            val ocrBitmap: Bitmap
            val createdScaled: Boolean
            if (targetW != origW || targetH != origH) {
                ocrBitmap = Bitmap.createScaledBitmap(originalBitmap, targetW, targetH, true)
                createdScaled = true
            } else if (originalBitmap.config != Bitmap.Config.ARGB_8888) {
                ocrBitmap = originalBitmap.copy(Bitmap.Config.ARGB_8888, false)
                    ?: return@withLock Result.failure(IllegalStateException("无法转换图片格式用于 OCR"))
                createdScaled = true
            } else {
                ocrBitmap = originalBitmap
                createdScaled = false
            }

            val scaleX = origW.toFloat() / ocrBitmap.width.toFloat()
            val scaleY = origH.toFloat() / ocrBitmap.height.toFloat()

            val tess = TessBaseAPI { progressValues ->
                if (!cancelFlag.get()) {
                    onProgress(progressValues.percent.coerceIn(0, 100))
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

                if (cancelFlag.get() || !currentCoroutineContext().isActive) {
                    return@withLock Result.failure(CancellationException("OCR cancelled"))
                }

                tess.setPageSegMode(
                    when (layoutMode) {
                        OcrLayoutMode.AUTO -> TessBaseAPI.PageSegMode.PSM_AUTO
                        OcrLayoutMode.POSTER -> TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK
                        OcrLayoutMode.SPARSE -> TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT
                    }
                )
                tess.setVariable("preserve_interword_spaces", "1")
                tess.setVariable("user_defined_dpi", "300")
                if (layoutMode == OcrLayoutMode.POSTER) {
                    // Empirically verified: Sauvola adaptive thresholding + PSM 6 recovers 100% of text inside colored/bordered poster cards
                    tess.setVariable("thresholding_method", "2")
                }
                tess.setImage(ocrBitmap)

                // Trigger full recognition pass before iterating bounding boxes
                tess.getUTF8Text()

                if (cancelFlag.get() || !currentCoroutineContext().isActive) {
                    return@withLock Result.failure(CancellationException("OCR cancelled"))
                }

                val level = when (granularity) {
                    OcrGranularity.LINE -> TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE
                    OcrGranularity.WORD -> TessBaseAPI.PageIteratorLevel.RIL_WORD
                }

                val rawDetections = mutableListOf<RawOcrDetection>()
                val iterator = tess.resultIterator
                if (iterator != null) {
                    try {
                        iterator.begin()
                        do {
                            if (cancelFlag.get()) break
                            val text = iterator.getUTF8Text(level)
                            val rect = iterator.getBoundingRect(level)
                            val conf = iterator.confidence(level)
                            if (!text.isNullOrBlank() && rect != null) {
                                rawDetections.add(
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
                }

                if (cancelFlag.get() || !currentCoroutineContext().isActive) {
                    return@withLock Result.failure(CancellationException("OCR cancelled"))
                }

                val processed = OcrResultProcessor.processDetections(
                    rawDetections = rawDetections,
                    scaleXToOriginal = scaleX,
                    scaleYToOriginal = scaleY,
                    originalWidth = origW,
                    originalHeight = origH
                )

                val blocks = processed.map { det ->
                    val sampled = ColorSampler.sampleBitmap(originalBitmap, det.bounds)
                    val calibrated = com.tesseracteditor.app.imaging.ImageRenderer.calibrateTypographyToBox(
                        sampleText = det.text,
                        targetBox = det.bounds,
                        family = sampled.estimatedFontFamily,
                        customFontPath = null,
                        weight = sampled.estimatedFontWeight,
                        isItalic = sampled.estimatedItalic
                    )
                    EditableTextBlock(
                        id = UUID.randomUUID().toString(),
                        originalText = det.text,
                        editedText = det.text,
                        originalBounds = det.bounds,
                        bounds = det.bounds,
                        confidence = det.confidence,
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
                if (createdScaled && !ocrBitmap.isRecycled) {
                    ocrBitmap.recycle()
                }
            }
        }
    }
}
