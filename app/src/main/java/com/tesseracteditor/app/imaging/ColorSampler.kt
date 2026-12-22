package com.tesseracteditor.app.imaging

import android.graphics.Bitmap
import com.tesseracteditor.app.model.BoxRect
import com.tesseracteditor.app.model.EdgeColors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class SampledTextStyle(
    val edgeColors: EdgeColors,
    val backgroundColor: Int,
    val textColor: Int,
    val estimatedFontSizePx: Float
)

/**
 * Pixel-level background and foreground ink color sampler.
 * Pure Kotlin pixel-reader interface allows full JVM unit testing without Android Bitmap mocks.
 */
object ColorSampler {

    fun sampleBitmap(bitmap: Bitmap, bounds: BoxRect): SampledTextStyle {
        val w = bitmap.width
        val h = bitmap.height
        return sample(w, h, bounds) { x, y ->
            bitmap.getPixel(x, y)
        }
    }

    fun sample(
        imageWidth: Int,
        imageHeight: Int,
        bounds: BoxRect,
        getPixel: (x: Int, y: Int) -> Int
    ): SampledTextStyle {
        if (imageWidth <= 0 || imageHeight <= 0) {
            val white = 0xFFFFFFFF.toInt()
            val black = 0xFF111827.toInt()
            return SampledTextStyle(
                edgeColors = EdgeColors(white, white, white, white, white),
                backgroundColor = white,
                textColor = black,
                estimatedFontSizePx = max(14f, bounds.height * 0.78f)
            )
        }

        val left = bounds.left.roundToInt().coerceIn(0, imageWidth - 1)
        val top = bounds.top.roundToInt().coerceIn(0, imageHeight - 1)
        val right = bounds.right.roundToInt().coerceIn(left, imageWidth - 1)
        val bottom = bounds.bottom.roundToInt().coerceIn(top, imageHeight - 1)

        val margin = max(2, min(6, (bounds.height * 0.14f).roundToInt()))

        val topRow = (top - margin).coerceIn(0, imageHeight - 1)
        val bottomRow = (bottom + margin).coerceIn(0, imageHeight - 1)
        val leftCol = (left - margin).coerceIn(0, imageWidth - 1)
        val rightCol = (right + margin).coerceIn(0, imageWidth - 1)

        val topSamples = sampleHorizontalLine(leftCol, rightCol, topRow, getPixel)
        val bottomSamples = sampleHorizontalLine(leftCol, rightCol, bottomRow, getPixel)
        val leftSamples = sampleVerticalLine(topRow, bottomRow, leftCol, getPixel)
        val rightSamples = sampleVerticalLine(topRow, bottomRow, rightCol, getPixel)

        val topColor = medianColor(topSamples)
        val bottomColor = medianColor(bottomSamples)
        val leftColor = medianColor(leftSamples)
        val rightColor = medianColor(rightSamples)

        val allBorder = ArrayList<Int>(
            topSamples.size + bottomSamples.size + leftSamples.size + rightSamples.size
        ).apply {
            addAll(topSamples)
            addAll(bottomSamples)
            addAll(leftSamples)
            addAll(rightSamples)
        }
        val dominantBg = medianColor(allBorder)

        // Sample interior pixels to discover foreground ink color (pixels farthest from background)
        val interior = sampleInterior(left, top, right, bottom, getPixel)
        val textColor = detectForegroundColor(interior, dominantBg)

        val estimatedFont = (bounds.height * 0.80f).coerceIn(12f, 240f)

        return SampledTextStyle(
            edgeColors = EdgeColors(
                top = topColor,
                bottom = bottomColor,
                left = leftColor,
                right = rightColor,
                dominant = dominantBg
            ),
            backgroundColor = dominantBg,
            textColor = textColor,
            estimatedFontSizePx = estimatedFont
        )
    }

    private fun sampleHorizontalLine(
        xStart: Int,
        xEnd: Int,
        y: Int,
        getPixel: (Int, Int) -> Int
    ): List<Int> {
        val span = max(1, xEnd - xStart)
        val step = max(1, span / 24)
        val result = ArrayList<Int>(26)
        var x = xStart
        while (x <= xEnd) {
            result.add(getPixel(x, y))
            x += step
        }
        if (result.isEmpty()) result.add(getPixel(xStart, y))
        return result
    }

    private fun sampleVerticalLine(
        yStart: Int,
        yEnd: Int,
        x: Int,
        getPixel: (Int, Int) -> Int
    ): List<Int> {
        val span = max(1, yEnd - yStart)
        val step = max(1, span / 16)
        val result = ArrayList<Int>(18)
        var y = yStart
        while (y <= yEnd) {
            result.add(getPixel(x, y))
            y += step
        }
        if (result.isEmpty()) result.add(getPixel(x, yStart))
        return result
    }

    private fun sampleInterior(
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        getPixel: (Int, Int) -> Int
    ): List<Int> {
        val w = max(1, right - left)
        val h = max(1, bottom - top)
        val stepX = max(1, w / 24)
        val stepY = max(1, h / 12)
        val samples = ArrayList<Int>(300)
        var y = top
        while (y <= bottom) {
            var x = left
            while (x <= right) {
                samples.add(getPixel(x, y))
                x += stepX
            }
            y += stepY
        }
        return samples
    }

    internal fun detectForegroundColor(interiorPixels: List<Int>, backgroundColor: Int): Int {
        if (interiorPixels.isEmpty()) return contrastingFallback(backgroundColor)

        val scored = interiorPixels.map { px ->
            px to colorDistance(px, backgroundColor)
        }.sortedByDescending { it.second }

        val topDistance = scored.first().second
        // If region has almost no contrast with background, pick high-contrast black or white
        if (topDistance < 38.0) {
            return contrastingFallback(backgroundColor)
        }

        // Take top 18% most contrasting pixels (representing ink strokes rather than anti-aliased halos)
        val count = max(1, (scored.size * 0.18f).roundToInt())
        val inkCandidates = scored.take(count).filter { it.second >= topDistance * 0.55 }.map { it.first }
        return if (inkCandidates.isNotEmpty()) {
            medianColor(inkCandidates)
        } else {
            scored.first().first
        }
    }

    internal fun medianColor(colors: List<Int>): Int {
        if (colors.isEmpty()) return 0xFFFFFFFF.toInt()
        val rs = IntArray(colors.size)
        val gs = IntArray(colors.size)
        val bs = IntArray(colors.size)
        for (i in colors.indices) {
            val c = colors[i]
            rs[i] = (c ushr 16) and 0xFF
            gs[i] = (c ushr 8) and 0xFF
            bs[i] = c and 0xFF
        }
        rs.sort()
        gs.sort()
        bs.sort()
        val mid = colors.size / 2
        return (0xFF shl 24) or (rs[mid] shl 16) or (gs[mid] shl 8) or bs[mid]
    }

    internal fun colorDistance(c1: Int, c2: Int): Double {
        val dr = ((c1 ushr 16) and 0xFF) - ((c2 ushr 16) and 0xFF)
        val dg = ((c1 ushr 8) and 0xFF) - ((c2 ushr 8) and 0xFF)
        val db = (c1 and 0xFF) - (c2 and 0xFF)
        return sqrt((dr * dr + dg * dg + db * db).toDouble())
    }

    internal fun contrastingFallback(backgroundColor: Int): Int {
        val r = (backgroundColor ushr 16) and 0xFF
        val g = (backgroundColor ushr 8) and 0xFF
        val b = backgroundColor and 0xFF
        val luminance = 0.299 * r + 0.587 * g + 0.114 * b
        return if (luminance > 140.0) 0xFF111827.toInt() else 0xFFF8FAFC.toInt()
    }

    fun blendColors(c1: Int, c2: Int, ratio: Float): Int {
        val t = ratio.coerceIn(0f, 1f)
        val r1 = (c1 ushr 16) and 0xFF
        val g1 = (c1 ushr 8) and 0xFF
        val b1 = c1 and 0xFF
        val r2 = (c2 ushr 16) and 0xFF
        val g2 = (c2 ushr 8) and 0xFF
        val b2 = c2 and 0xFF
        val r = (r1 + (r2 - r1) * t).roundToInt().coerceIn(0, 255)
        val g = (g1 + (g2 - g1) * t).roundToInt().coerceIn(0, 255)
        val b = (b1 + (b2 - b1) * t).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun isNearColor(c1: Int, c2: Int, tolerance: Int = 20): Boolean {
        val dr = abs(((c1 ushr 16) and 0xFF) - ((c2 ushr 16) and 0xFF))
        val dg = abs(((c1 ushr 8) and 0xFF) - ((c2 ushr 8) and 0xFF))
        val db = abs((c1 and 0xFF) - (c2 and 0xFF))
        return dr <= tolerance && dg <= tolerance && db <= tolerance
    }
}
