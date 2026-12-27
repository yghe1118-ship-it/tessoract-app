package com.tesseracteditor.app.ocr

import com.tesseracteditor.app.model.BoxRect
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class RawOcrDetection(
    val text: String,
    val confidence: Float,
    val bounds: BoxRect
)

data class ImageTile(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int
)

/**
 * Pure Kotlin OCR post-processor:
 * - Cleans Tesseract's spurious spaces between CJK chars, punctuation, and adjacent digits
 * - Groups RIL_WORD boxes into column-aware lines so multi-column tables & mixed-size prices
 *   never merge into one destructive full-row box
 * - Computes overlapping vertical tiles for long scrolling screenshots and deduplicates overlap detections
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

    /**
     * Computes vertical sliding-window tiles for tall scrolling screenshots (aspect ratio >= 2.0
     * and height > 2200px) so width stays at full crisp resolution during OCR.
     */
    fun computeVerticalTiles(imageWidth: Int, imageHeight: Int): List<ImageTile> {
        if (imageWidth <= 0 || imageHeight <= 0) return emptyList()
        val aspect = imageHeight.toFloat() / imageWidth.toFloat()
        if (aspect < 2.0f || imageHeight <= 2200) {
            return listOf(ImageTile(0, 0, imageWidth, imageHeight))
        }

        val tileHeight = (imageWidth * 1.45f).roundToInt().coerceIn(1200, 2000)
        val overlap = (tileHeight * 0.14f).roundToInt().coerceAtLeast(120)
        val step = max(200, tileHeight - overlap)

        val tiles = mutableListOf<ImageTile>()
        var y = 0
        while (y < imageHeight) {
            val h = min(tileHeight, imageHeight - y)
            tiles.add(ImageTile(0, y, imageWidth, h))
            if (y + h >= imageHeight) break
            y += step
        }
        return tiles
    }

    /**
     * Groups word-level OCR detections into logical segments while splitting at:
     * - Large horizontal column gaps (> 1.35 * lineHeight), protecting table vertical borders
     * - Large font-size jumps (> 1.65x height ratio), separating hero price digits from small subtitles
     */
    fun groupWordsIntoColumnAwareLines(words: List<RawOcrDetection>): List<RawOcrDetection> {
        val valid = words.filter { it.text.isNotBlank() && it.bounds.width > 1f && it.bounds.height > 1f }
        if (valid.isEmpty()) return emptyList()

        // Step 1: Cluster words into rough horizontal rows by vertical overlap
        val sortedByY = valid.sortedBy { it.bounds.centerY }
        val rows = mutableListOf<MutableList<RawOcrDetection>>()

        for (word in sortedByY) {
            var placed = false
            for (row in rows) {
                val refTop = row.minOf { it.bounds.top }
                val refBottom = row.maxOf { it.bounds.bottom }
                val overlap = min(refBottom, word.bounds.bottom) - max(refTop, word.bounds.top)
                val minH = min(refBottom - refTop, word.bounds.height).coerceAtLeast(1f)
                if (overlap >= minH * 0.42f) {
                    row.add(word)
                    placed = true
                    break
                }
            }
            if (!placed) {
                rows.add(mutableListOf(word))
            }
        }

        // Step 2: Within each row (sorted left-to-right), split whenever column gap or size jump occurs
        val segments = mutableListOf<RawOcrDetection>()
        for (row in rows) {
            row.sortBy { it.bounds.left }
            var currentGroup = mutableListOf(row.first())

            for (i in 1 until row.size) {
                val prev = currentGroup.last()
                val next = row[i]

                val avgHeight = (prev.bounds.height + next.bounds.height) * 0.5f
                val gapX = next.bounds.left - prev.bounds.right
                val heightRatio = max(prev.bounds.height, next.bounds.height) /
                    min(prev.bounds.height, next.bounds.height).coerceAtLeast(1f)

                val isSameColumnSegment = gapX <= max(avgHeight * 1.35f, 18f) &&
                    gapX >= -avgHeight * 0.5f &&
                    heightRatio <= 1.65f

                if (isSameColumnSegment) {
                    currentGroup.add(next)
                } else {
                    segments.add(mergeGroup(currentGroup))
                    currentGroup = mutableListOf(next)
                }
            }
            segments.add(mergeGroup(currentGroup))
        }

        return segments
    }

    private fun mergeGroup(group: List<RawOcrDetection>): RawOcrDetection {
        val rawJoined = group.joinToString(" ") { it.text.trim() }
        val cleaned = cleanText(rawJoined)
        val left = group.minOf { it.bounds.left }
        val top = group.minOf { it.bounds.top }
        val right = group.maxOf { it.bounds.right }
        val bottom = group.maxOf { it.bounds.bottom }
        val avgConf = group.map { it.confidence }.average().toFloat()
        return RawOcrDetection(
            text = cleaned,
            confidence = avgConf.coerceIn(0f, 100f),
            bounds = BoxRect(left, top, right, bottom)
        )
    }

    /**
     * Suppresses duplicate boxes produced in overlap regions between adjacent vertical tiles.
     */
    fun deduplicateTileDetections(detections: List<RawOcrDetection>): List<RawOcrDetection> {
        if (detections.size <= 1) return detections
        val sorted = detections.sortedByDescending { it.confidence * max(1, it.text.length) }
        val kept = mutableListOf<RawOcrDetection>()

        for (candidate in sorted) {
            val isDuplicate = kept.any { existing ->
                val iou = computeIoU(existing.bounds, candidate.bounds)
                iou >= 0.42f || isMostlyContained(candidate.bounds, existing.bounds, 0.75f)
            }
            if (!isDuplicate) {
                kept.add(candidate)
            }
        }
        return kept.sortedWith(compareBy<RawOcrDetection> { it.bounds.top }.thenBy { it.bounds.left })
    }

    internal fun computeIoU(a: BoxRect, b: BoxRect): Float {
        val interL = max(a.left, b.left)
        val interT = max(a.top, b.top)
        val interR = min(a.right, b.right)
        val interB = min(a.bottom, b.bottom)
        val interW = max(0f, interR - interL)
        val interH = max(0f, interB - interT)
        val interArea = interW * interH
        if (interArea <= 0f) return 0f
        val unionArea = a.width * a.height + b.width * b.height - interArea
        return if (unionArea > 0f) interArea / unionArea else 0f
    }

    private fun isMostlyContained(inner: BoxRect, outer: BoxRect, threshold: Float): Boolean {
        val innerArea = inner.width * inner.height
        if (innerArea <= 0f) return true
        val interW = max(0f, min(inner.right, outer.right) - max(inner.left, outer.left))
        val interH = max(0f, min(inner.bottom, outer.bottom) - max(inner.top, outer.top))
        return (interW * interH) / innerArea >= threshold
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
