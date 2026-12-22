package com.tesseracteditor.app.ocr

import com.tesseracteditor.app.model.BoxRect

data class RawOcrDetection(
    val text: String,
    val confidence: Float,
    val bounds: BoxRect
)

/**
 * Pure Kotlin OCR post-processor:
 * - Scales bounding boxes from OCR-scaled coordinates back to original image coordinates
 * - Filters blank / noise / degenerate boxes
 * - Removes Tesseract's spurious spaces between adjacent CJK characters while preserving Latin word spacing
 */
object OcrResultProcessor {

    private val CJK_CHAR = "[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}]"
    private val CJK_PUNCT = "[，。！？：；、“”‘’（）【】《》]"
    private val CJK_TO_CJK_SPACE = Regex("($CJK_CHAR|$CJK_PUNCT)\\s+(?=$CJK_CHAR|$CJK_PUNCT)")
    private val PUNCT_AFTER_SPACE = Regex("($CJK_PUNCT)\\s+(?=[0-9A-Za-z])")
    private val DIGIT_CJK_SPACE = Regex("(\\d)\\s+(?=$CJK_CHAR)")
    private val CJK_DIGIT_SPACE = Regex("($CJK_CHAR)\\s+(?=\\d)")
    private val MULTI_SPACE_REGEX = Regex("[ \\t]{2,}")

    fun cleanText(raw: String): String {
        val trimmed = raw.trim().replace("\r\n", "\n").replace("\r", "\n")
        if (trimmed.isEmpty()) return ""
        return trimmed
            .lineSequence()
            .map { line ->
                var s = line.trim()
                s = CJK_TO_CJK_SPACE.replace(s, "$1")
                s = PUNCT_AFTER_SPACE.replace(s, "$1")
                s = DIGIT_CJK_SPACE.replace(s, "$1")
                s = CJK_DIGIT_SPACE.replace(s, "$1")
                MULTI_SPACE_REGEX.replace(s, " ")
            }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
    }

    fun processDetections(
        rawDetections: List<RawOcrDetection>,
        scaleXToOriginal: Float,
        scaleYToOriginal: Float,
        originalWidth: Int,
        originalHeight: Int,
        minConfidence: Float = 15f
    ): List<RawOcrDetection> {
        val maxArea = originalWidth.toFloat() * originalHeight.toFloat() * 0.85f
        val results = mutableListOf<RawOcrDetection>()

        for (det in rawDetections) {
            val cleaned = cleanText(det.text)
            if (cleaned.isEmpty()) continue
            if (det.confidence < minConfidence && cleaned.length <= 2) continue

            val scaled = det.bounds
                .scale(scaleXToOriginal, scaleYToOriginal)
                .clampTo(originalWidth.toFloat(), originalHeight.toFloat())

            if (scaled.width < 6f || scaled.height < 6f) continue
            if (scaled.width * scaled.height > maxArea) continue

            results.add(
                RawOcrDetection(
                    text = cleaned,
                    confidence = det.confidence.coerceIn(0f, 100f),
                    bounds = scaled
                )
            )
        }
        return results
    }
}
