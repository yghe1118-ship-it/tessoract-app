package com.tesseracteditor.app.ocr

import android.graphics.Bitmap
import com.googlecode.tesseract.android.TessBaseAPI
import com.tesseracteditor.app.imaging.ColorSampler
import com.tesseracteditor.app.model.BoxRect
import com.tesseracteditor.app.model.EditableTextBlock
import com.tesseracteditor.app.model.OcrGranularity
import com.tesseracteditor.app.model.OcrLayoutMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Runs Tesseract 5 (via Tesseract4Android OpenMP) to extract positioned text blocks
 * and samples background/foreground colors from the original high-resolution bitmap.
 */
class OcrEngine(private val languageManager: LanguageManager) {

    private val activeApi = AtomicReference<TessBaseAPI?>(null)

    fun cancelCurrentRecognition() {
        activeApi.get()?.stop()
    }

    suspend fun recognizeTextBlocks(
        originalBitmap: Bitmap,
        languages: List<String>,
        granularity: OcrGranularity,
        layoutMode: OcrLayoutMode,
        onProgress: (Int) -> Unit
    ): Result<List<EditableTextBlock>> = withContext(Dispatchers.Default) {
        val langString = languages.filter { languageManager.isInstalled(it) }
            .ifEmpty { listOf("eng") }
            .joinToString("+")

        // Scale down very large images for faster OCR while preserving aspect ratio
        val maxOcrDimension = 2000
        val origW = originalBitmap.width
        val origH = originalBitmap.height
        val longest = max(origW, origH)
        val ocrBitmap: Bitmap
        val createdScaled: Boolean
        if (longest > maxOcrDimension) {
            val ratio = maxOcrDimension.toFloat() / longest.toFloat()
            val targetW = max(1, (origW * ratio).roundToInt())
            val targetH = max(1, (origH * ratio).roundToInt())
            ocrBitmap = Bitmap.createScaledBitmap(originalBitmap, targetW, targetH, true)
            createdScaled = true
        } else {
            ocrBitmap = originalBitmap
            createdScaled = false
        }

        val scaleX = origW.toFloat() / ocrBitmap.width.toFloat()
        val scaleY = origH.toFloat() / ocrBitmap.height.toFloat()

        val tess = TessBaseAPI { progressValues ->
            onProgress(progressValues.percent.coerceIn(0, 100))
        }
        activeApi.set(tess)

        try {
            val initialized = tess.init(
                languageManager.tessRootDir.absolutePath,
                langString,
                TessBaseAPI.OEM_LSTM_ONLY
            )
            if (!initialized) {
                return@withContext Result.failure(
                    IllegalStateException("Tesseract 初始化失败，请检查语言包：$langString")
                )
            }

            tess.setPageSegMode(
                when (layoutMode) {
                    OcrLayoutMode.AUTO -> TessBaseAPI.PageSegMode.PSM_AUTO
                    OcrLayoutMode.SPARSE -> TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT
                }
            )
            tess.setVariable("preserve_interword_spaces", "1")
            tess.setImage(ocrBitmap)

            // Trigger full recognition pass before iterating bounding boxes
            tess.getUTF8Text()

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

            val processed = OcrResultProcessor.processDetections(
                rawDetections = rawDetections,
                scaleXToOriginal = scaleX,
                scaleYToOriginal = scaleY,
                originalWidth = origW,
                originalHeight = origH
            )

            val blocks = processed.map { det ->
                val sampled = ColorSampler.sampleBitmap(originalBitmap, det.bounds)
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
                    textColor = sampled.textColor,
                    fontSizePx = sampled.estimatedFontSizePx
                )
            }

            onProgress(100)
            Result.success(blocks)
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            activeApi.compareAndSet(tess, null)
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
