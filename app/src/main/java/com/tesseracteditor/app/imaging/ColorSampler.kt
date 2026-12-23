package com.tesseracteditor.app.imaging

import android.graphics.Bitmap
import com.tesseracteditor.app.model.BoxRect
import com.tesseracteditor.app.model.EdgeColors
import com.tesseracteditor.app.model.FontFamilyStyle
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class SampledTextStyle(
    val edgeColors: EdgeColors,
    val backgroundColor: Int,
    val backgroundNoiseStd: Float,
    val textColor: Int,
    val estimatedFontSizePx: Float,
    val estimatedFontWeight: Int,
    val estimatedFontFamily: FontFamilyStyle,
    val estimatedItalic: Boolean,
    val estimatedSoftnessPx: Float
)

/**
 * Pixel-level background, foreground ink, and typography feature analyzer.
 * Estimates:
 * - 4-edge background colors & dominant background color
 * - Background luminance noise std-dev (for realistic texture grain matching on photos)
 * - Foreground ink color (robust against anti-aliased halos)
 * - Exact tight ink height -> accurate font size calibration
 * - Stroke run-length thickness -> continuous font weight (200..900)
 * - Vertical vs horizontal stroke thickness ratio -> Serif (宋体) vs Sans-Serif (黑体) heuristic
 * - Ink halo smoothness -> subtle blur softness matching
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
                backgroundNoiseStd = 0f,
                textColor = black,
                estimatedFontSizePx = max(14f, bounds.height * 1.05f),
                estimatedFontWeight = 400,
                estimatedFontFamily = FontFamilyStyle.SANS_SERIF,
                estimatedItalic = false,
                estimatedSoftnessPx = 0.35f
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
        val noiseStd = computeHighFrequencyNoiseStd(topSamples, bottomSamples)

        // Sample a dense interior grid for both ink color and stroke morphology analysis
        val grid = sampleInteriorGrid(left, top, right, bottom, getPixel)
        val textColor = detectForegroundColor(grid.pixels, dominantBg)
        val typography = analyzeTypography(grid, dominantBg, textColor, bounds.height)

        return SampledTextStyle(
            edgeColors = EdgeColors(
                top = topColor,
                bottom = bottomColor,
                left = leftColor,
                right = rightColor,
                dominant = dominantBg
            ),
            backgroundColor = dominantBg,
            backgroundNoiseStd = noiseStd,
            textColor = textColor,
            estimatedFontSizePx = typography.estimatedFontSizePx,
            estimatedFontWeight = typography.weight,
            estimatedFontFamily = typography.family,
            estimatedItalic = typography.isItalic,
            estimatedSoftnessPx = typography.softnessPx
        )
    }

    private data class PixelGrid(
        val cols: Int,
        val rows: Int,
        val stepX: Int,
        val stepY: Int,
        val pixels: List<Int>
    )

    private data class AnalyzedTypography(
        val estimatedFontSizePx: Float,
        val weight: Int,
        val family: FontFamilyStyle,
        val isItalic: Boolean,
        val softnessPx: Float
    )

    private fun sampleInteriorGrid(
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        getPixel: (Int, Int) -> Int
    ): PixelGrid {
        val w = max(1, right - left + 1)
        val h = max(1, bottom - top + 1)
        // Keep step small enough (1-2px) to resolve individual text strokes accurately
        val stepX = max(1, w / 96)
        val stepY = max(1, h / 48)

        val cols = ((right - left) / stepX) + 1
        val rows = ((bottom - top) / stepY) + 1
        val samples = ArrayList<Int>(cols * rows)

        var y = top
        while (y <= bottom) {
            var x = left
            while (x <= right) {
                samples.add(getPixel(x, y))
                x += stepX
            }
            y += stepY
        }
        return PixelGrid(cols, rows, stepX, stepY, samples)
    }

    /**
     * Measures adjacent-pixel luminance differences along border strips so smooth gradients
     * report ~0 noise while grainy/compressed photos report accurate high-frequency grain std-dev.
     */
    internal fun computeHighFrequencyNoiseStd(vararg strips: List<Int>): Float {
        var sumSq = 0.0
        var count = 0
        for (strip in strips) {
            if (strip.size < 2) continue
            for (i in 1 until strip.size) {
                val d = luminance(strip[i]) - luminance(strip[i - 1])
                // Ignore large step edges (e.g., border crossing into another graphic element)
                if (abs(d) < 35.0) {
                    sumSq += d * d
                    count++
                }
            }
        }
        if (count < 4) return 0f
        // For i.i.d. noise of std sigma, diff std is sqrt(2) * sigma
        val sigma = sqrt(sumSq / count) / sqrt(2.0)
        return sigma.toFloat().coerceIn(0f, 18f)
    }

    private fun analyzeTypography(
        grid: PixelGrid,
        bgColor: Int,
        inkColor: Int,
        rawBoxHeight: Float
    ): AnalyzedTypography {
        val inkContrast = colorDistance(inkColor, bgColor)
        val fallbackSize = (rawBoxHeight * 1.12f).coerceIn(12f, 320f)
        if (inkContrast < 35.0 || grid.cols < 4 || grid.rows < 4) {
            return AnalyzedTypography(
                estimatedFontSizePx = fallbackSize,
                weight = 400,
                family = FontFamilyStyle.SANS_SERIF,
                isItalic = false,
                softnessPx = 0.35f
            )
        }

        val threshold = inkContrast * 0.48
        val softLow = inkContrast * 0.22
        val softHigh = inkContrast * 0.78

        val mask = BooleanArray(grid.cols * grid.rows)
        var minInkRow = grid.rows
        var maxInkRow = -1
        var inkPixelCount = 0
        var transitionPixelCount = 0

        for (r in 0 until grid.rows) {
            for (c in 0 until grid.cols) {
                val idx = r * grid.cols + c
                val d = colorDistance(grid.pixels[idx], bgColor)
                if (d >= threshold) {
                    mask[idx] = true
                    inkPixelCount++
                    if (r < minInkRow) minInkRow = r
                    if (r > maxInkRow) maxInkRow = r
                }
                if (d > softLow && d < softHigh) {
                    transitionPixelCount++
                }
            }
        }

        if (inkPixelCount < 6 || maxInkRow < minInkRow) {
            return AnalyzedTypography(
                estimatedFontSizePx = fallbackSize,
                weight = 400,
                family = FontFamilyStyle.SANS_SERIF,
                isItalic = false,
                softnessPx = 0.35f
            )
        }

        // Measure actual tight ink height in pixels to calibrate fontSize accurately
        val tightInkHeightPx = max(8f, ((maxInkRow - minInkRow + 1) * grid.stepY).toFloat())
        // In Android Sans/Serif fonts, tight CJK/cap height is ~0.82-0.88 of Paint.textSize
        // Note: ImageRenderer also refines exact textSize via Paint.getTextBounds() to match 1:1
        val estimatedFontSize = (tightInkHeightPx / 0.84f).coerceIn(12f, 320f)

        // Collect horizontal run lengths (widths of vertical strokes)
        val hRunsPx = mutableListOf<Float>()
        for (r in minInkRow..maxInkRow) {
            var run = 0
            for (c in 0 until grid.cols) {
                if (mask[r * grid.cols + c]) {
                    run++
                } else if (run > 0) {
                    val runPx = run * grid.stepX.toFloat()
                    // Ignore very long solid horizontal bars when measuring vertical stroke width
                    if (runPx <= tightInkHeightPx * 0.38f) {
                        hRunsPx.add(runPx)
                    }
                    run = 0
                }
            }
            if (run > 0) {
                val runPx = run * grid.stepX.toFloat()
                if (runPx <= tightInkHeightPx * 0.38f) hRunsPx.add(runPx)
            }
        }

        // Collect vertical run lengths (thicknesses of horizontal strokes)
        val vRunsPx = mutableListOf<Float>()
        for (c in 0 until grid.cols) {
            var run = 0
            for (r in minInkRow..maxInkRow) {
                if (mask[r * grid.cols + c]) {
                    run++
                } else if (run > 0) {
                    val runPx = run * grid.stepY.toFloat()
                    if (runPx <= tightInkHeightPx * 0.38f) {
                        vRunsPx.add(runPx)
                    }
                    run = 0
                }
            }
            if (run > 0) {
                val runPx = run * grid.stepY.toFloat()
                if (runPx <= tightInkHeightPx * 0.38f) vRunsPx.add(runPx)
            }
        }

        val medianHStroke = percentile(hRunsPx, 0.50f) ?: (tightInkHeightPx * 0.10f)
        val medianVStroke = percentile(vRunsPx, 0.50f) ?: medianHStroke

        // Characteristic stroke thickness normalized by tight ink height
        val primaryStrokePx = max(medianHStroke, medianVStroke)
        val strokeRatio = primaryStrokePx / tightInkHeightPx
        val inkDensity = inkPixelCount.toFloat() / max(1, grid.cols * (maxInkRow - minInkRow + 1)).toFloat()

        val estimatedWeight = estimateWeightFromStroke(strokeRatio, inkDensity)

        // Serif (宋体/明体) typically has vertical strokes noticeably thicker than horizontal strokes
        // (horizontal run across vertical stem > vertical run across horizontal bar by >= 1.48x)
        val strokeAnisotropy = if (medianVStroke > 0.5f) medianHStroke / medianVStroke else 1f
        val estimatedFamily = if (
            hRunsPx.size >= 12 &&
            vRunsPx.size >= 12 &&
            tightInkHeightPx >= 24f &&
            strokeAnisotropy >= 1.48f
        ) {
            FontFamilyStyle.SERIF
        } else {
            FontFamilyStyle.SANS_SERIF
        }

        // Estimate edge softness from fraction of anti-aliased/blurry transition pixels relative to ink
        val transitionRatio = transitionPixelCount.toFloat() / max(1, inkPixelCount).toFloat()
        val softnessPx = when {
            transitionRatio < 0.35f -> 0.15f
            transitionRatio < 0.75f -> 0.40f
            transitionRatio < 1.30f -> 0.75f
            else -> 1.15f
        }

        return AnalyzedTypography(
            estimatedFontSizePx = estimatedFontSize,
            weight = estimatedWeight,
            family = estimatedFamily,
            isItalic = false,
            softnessPx = softnessPx
        )
    }

    internal fun estimateWeightFromStroke(strokeRatio: Float, inkDensity: Float): Int {
        // Combine stroke thickness ratio (dominant signal) with overall fill density
        val combined = strokeRatio * 0.80f + (inkDensity * 0.36f) * 0.20f
        return when {
            combined < 0.068f -> 300 // Light
            combined < 0.105f -> 400 // Regular
            combined < 0.132f -> 500 // Medium
            combined < 0.160f -> 600 // SemiBold
            combined < 0.195f -> 700 // Bold
            combined < 0.235f -> 800 // ExtraBold
            else -> 900              // Black / Heavy
        }
    }

    private fun percentile(values: List<Float>, p: Float): Float? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        val idx = ((sorted.size - 1) * p).roundToInt().coerceIn(0, sorted.lastIndex)
        return sorted[idx]
    }

    private fun sampleHorizontalLine(
        xStart: Int,
        xEnd: Int,
        y: Int,
        getPixel: (Int, Int) -> Int
    ): List<Int> {
        val span = max(1, xEnd - xStart)
        val step = max(1, span / 32)
        val result = ArrayList<Int>(34)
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
        val step = max(1, span / 20)
        val result = ArrayList<Int>(22)
        var y = yStart
        while (y <= yEnd) {
            result.add(getPixel(x, y))
            y += step
        }
        if (result.isEmpty()) result.add(getPixel(x, yStart))
        return result
    }

    internal fun detectForegroundColor(interiorPixels: List<Int>, backgroundColor: Int): Int {
        if (interiorPixels.isEmpty()) return contrastingFallback(backgroundColor)

        val scored = interiorPixels.map { px ->
            px to colorDistance(px, backgroundColor)
        }.sortedByDescending { it.second }

        val topDistance = scored.first().second
        if (topDistance < 38.0) {
            return contrastingFallback(backgroundColor)
        }

        val count = max(1, (scored.size * 0.14f).roundToInt())
        val inkCandidates = scored.take(count).filter { it.second >= topDistance * 0.60 }.map { it.first }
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

    internal fun luminance(color: Int): Double {
        val r = (color ushr 16) and 0xFF
        val g = (color ushr 8) and 0xFF
        val b = color and 0xFF
        return 0.299 * r + 0.587 * g + 0.114 * b
    }

    internal fun colorDistance(c1: Int, c2: Int): Double {
        val dr = ((c1 ushr 16) and 0xFF) - ((c2 ushr 16) and 0xFF)
        val dg = ((c1 ushr 8) and 0xFF) - ((c2 ushr 8) and 0xFF)
        val db = (c1 and 0xFF) - (c2 and 0xFF)
        return sqrt((dr * dr + dg * dg + db * db).toDouble())
    }

    internal fun contrastingFallback(backgroundColor: Int): Int {
        return if (luminance(backgroundColor) > 140.0) 0xFF111827.toInt() else 0xFFF8FAFC.toInt()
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
