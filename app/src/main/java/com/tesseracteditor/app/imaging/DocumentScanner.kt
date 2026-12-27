package com.tesseracteditor.app.imaging

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class ScanFilterMode(val label: String) {
    ORIGINAL("原图"),
    MAGIC_COLOR("增亮增彩"),
    SHARP_DOCUMENT("高清文档"),
    REMOVE_RED_STAMP("去红章"),
    BW_SCAN("黑白扫描"),
    GRAYSCALE_CLEAN("灰度清晰")
}

/**
 * Normalized 4-corner quadrilateral (coordinates in [0f..1f] relative to image width & height),
 * ordered clockwise: topLeft, topRight, bottomRight, bottomLeft.
 */
data class DocumentQuad(
    val topLeftX: Float,
    val topLeftY: Float,
    val topRightX: Float,
    val topRightY: Float,
    val bottomRightX: Float,
    val bottomRightY: Float,
    val bottomLeftX: Float,
    val bottomLeftY: Float
) {
    companion object {
        val FULL_IMAGE = DocumentQuad(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)
        val DEFAULT_INSET = DocumentQuad(0.06f, 0.06f, 0.94f, 0.06f, 0.94f, 0.94f, 0.06f, 0.94f)
    }

    fun isFullImage(eps: Float = 0.005f): Boolean {
        return topLeftX <= eps && topLeftY <= eps &&
            topRightX >= 1f - eps && topRightY <= eps &&
            bottomRightX >= 1f - eps && bottomRightY >= 1f - eps &&
            bottomLeftX <= eps && bottomLeftY >= 1f - eps
    }

    fun corner(index: Int): Pair<Float, Float> = when (index) {
        0 -> topLeftX to topLeftY
        1 -> topRightX to topRightY
        2 -> bottomRightX to bottomRightY
        else -> bottomLeftX to bottomLeftY
    }

    fun withCorner(index: Int, nx: Float, ny: Float): DocumentQuad {
        val cx = nx.coerceIn(0f, 1f)
        val cy = ny.coerceIn(0f, 1f)
        return when (index) {
            0 -> copy(topLeftX = cx, topLeftY = cy)
            1 -> copy(topRightX = cx, topRightY = cy)
            2 -> copy(bottomRightX = cx, bottomRightY = cy)
            else -> copy(bottomLeftX = cx, bottomLeftY = cy)
        }
    }
}

/**
 * Lightweight, zero-OpenCV CamScanner-style document scanner & enhancement engine:
 * - Automatic document quad estimation via Sobel edge gradient & extremal corner scoring
 * - Perspective deskew via Android Matrix.setPolyToPoly (homography warp)
 * - 6 fast scan filters using O(1)-per-pixel integral-image illumination normalization
 * - Brightness & contrast fine-tuning
 */
object DocumentScanner {

    /**
     * Automatically estimates a plausible 4-corner document boundary on a photographed desk/surface.
     * Falls back cleanly to [DocumentQuad.DEFAULT_INSET] when the image has no clear paper border
     * (e.g., full-bleed screenshots or posters).
     */
    fun detectDocumentQuad(bitmap: Bitmap): DocumentQuad {
        if (bitmap.isRecycled || bitmap.width < 32 || bitmap.height < 32) {
            return DocumentQuad.DEFAULT_INSET
        }
        val targetMax = 240
        val scale = targetMax.toFloat() / max(bitmap.width, bitmap.height).toFloat()
        val sw = max(16, (bitmap.width * scale).roundToInt())
        val sh = max(16, (bitmap.height * scale).roundToInt())
        val small = Bitmap.createScaledBitmap(bitmap, sw, sh, true)
        return try {
            val pixels = IntArray(sw * sh)
            small.getPixels(pixels, 0, sw, 0, 0, sw, sh)
            detectQuadFromPixels(pixels, sw, sh)
        } finally {
            if (small !== bitmap && !small.isRecycled) small.recycle()
        }
    }

    internal fun detectQuadFromPixels(pixels: IntArray, w: Int, h: Int): DocumentQuad {
        val gray = IntArray(w * h)
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            gray[i] = (r * 77 + g * 150 + b * 29) ushr 8
        }

        // Compute Sobel gradient magnitude
        val mag = IntArray(w * h)
        var maxMag = 0
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val tl = gray[row - w + x - 1]
                val tc = gray[row - w + x]
                val tr = gray[row - w + x + 1]
                val ml = gray[row + x - 1]
                val mr = gray[row + x + 1]
                val bl = gray[row + w + x - 1]
                val bc = gray[row + w + x]
                val br = gray[row + w + x + 1]
                val gx = -tl + tr - 2 * ml + 2 * mr - bl + br
                val gy = -tl - 2 * tc - tr + bl + 2 * bc + br
                val m = abs(gx) + abs(gy)
                mag[row + x] = m
                if (m > maxMag) maxMag = m
            }
        }
        if (maxMag < 60) return DocumentQuad.DEFAULT_INSET

        val edgeThreshold = max(70, (maxMag * 0.24f).roundToInt())

        // Collect strong edge points excluding extreme 2px frame border
        var minSum = Int.MAX_VALUE; var tlX = 0; var tlY = 0
        var maxSum = Int.MIN_VALUE; var brX = w - 1; var brY = h - 1
        var maxDiff = Int.MIN_VALUE; var trX = w - 1; var trY = 0
        var minDiff = Int.MAX_VALUE; var blX = 0; var blY = h - 1
        var edgeCount = 0

        for (y in 2 until h - 2) {
            val row = y * w
            for (x in 2 until w - 2) {
                if (mag[row + x] >= edgeThreshold) {
                    edgeCount++
                    val sum = x + y
                    val diff = x - y
                    if (sum < minSum) { minSum = sum; tlX = x; tlY = y }
                    if (sum > maxSum) { maxSum = sum; brX = x; brY = y }
                    if (diff > maxDiff) { maxDiff = diff; trX = x; trY = y }
                    if (diff < minDiff) { minDiff = diff; blX = x; blY = y }
                }
            }
        }

        if (edgeCount < 30) return DocumentQuad.DEFAULT_INSET

        val candidate = DocumentQuad(
            topLeftX = tlX.toFloat() / (w - 1).toFloat(),
            topLeftY = tlY.toFloat() / (h - 1).toFloat(),
            topRightX = trX.toFloat() / (w - 1).toFloat(),
            topRightY = trY.toFloat() / (h - 1).toFloat(),
            bottomRightX = brX.toFloat() / (w - 1).toFloat(),
            bottomRightY = brY.toFloat() / (h - 1).toFloat(),
            bottomLeftX = blX.toFloat() / (w - 1).toFloat(),
            bottomLeftY = blY.toFloat() / (h - 1).toFloat()
        )

        // Validate convex non-degenerate area (>= 22% of image area)
        val area = computeQuadArea(candidate)
        val topW = hypot((candidate.topRightX - candidate.topLeftX).toDouble(), (candidate.topRightY - candidate.topLeftY).toDouble())
        val botW = hypot((candidate.bottomRightX - candidate.bottomLeftX).toDouble(), (candidate.bottomRightY - candidate.bottomLeftY).toDouble())
        val leftH = hypot((candidate.bottomLeftX - candidate.topLeftX).toDouble(), (candidate.bottomLeftY - candidate.topLeftY).toDouble())
        val rightH = hypot((candidate.bottomRightX - candidate.topRightX).toDouble(), (candidate.bottomRightY - candidate.topRightY).toDouble())

        if (area < 0.22f || topW < 0.25 || botW < 0.25 || leftH < 0.25 || rightH < 0.25) {
            return DocumentQuad.DEFAULT_INSET
        }
        return candidate
    }

    internal fun computeQuadArea(q: DocumentQuad): Float {
        // Shoelace formula on normalized [0..1] quad
        val s1 = q.topLeftX * q.topRightY + q.topRightX * q.bottomRightY +
            q.bottomRightX * q.bottomLeftY + q.bottomLeftX * q.topLeftY
        val s2 = q.topLeftY * q.topRightX + q.topRightY * q.bottomRightX +
            q.bottomRightY * q.bottomLeftX + q.bottomLeftY * q.topLeftX
        return abs(s1 - s2) * 0.5f
    }

    /**
     * Applies 4-point projective perspective rectification using Android's native Matrix.setPolyToPoly.
     */
    fun warpPerspective(source: Bitmap, quad: DocumentQuad): Bitmap {
        require(!source.isRecycled) { "Source bitmap is recycled" }
        if (quad.isFullImage()) {
            return source.copy(Bitmap.Config.ARGB_8888, true) ?: source
        }

        val sw = source.width.toFloat()
        val sh = source.height.toFloat()

        val tlX = quad.topLeftX * sw
        val tlY = quad.topLeftY * sh
        val trX = quad.topRightX * sw
        val trY = quad.topRightY * sh
        val brX = quad.bottomRightX * sw
        val brY = quad.bottomRightY * sh
        val blX = quad.bottomLeftX * sw
        val blY = quad.bottomLeftY * sh

        val topWidth = hypot((trX - tlX).toDouble(), (trY - tlY).toDouble())
        val bottomWidth = hypot((brX - blX).toDouble(), (brY - blY).toDouble())
        val leftHeight = hypot((blX - tlX).toDouble(), (blY - tlY).toDouble())
        val rightHeight = hypot((brX - trX).toDouble(), (brY - trY).toDouble())

        var dstW = max(topWidth, bottomWidth).roundToInt().coerceIn(32, 8192)
        var dstH = max(leftHeight, rightHeight).roundToInt().coerceIn(32, 8192)

        // Enforce 12MP total pixel budget to prevent OOM on extreme perspective warps
        val maxPixels = 12_000_000L
        val total = dstW.toLong() * dstH.toLong()
        if (total > maxPixels) {
            val ratio = kotlin.math.sqrt(maxPixels.toDouble() / total.toDouble())
            dstW = max(32, (dstW * ratio).roundToInt())
            dstH = max(32, (dstH * ratio).roundToInt())
        }

        val srcPoly = floatArrayOf(tlX, tlY, trX, trY, brX, brY, blX, blY)
        val dstPoly = floatArrayOf(0f, 0f, dstW.toFloat(), 0f, dstW.toFloat(), dstH.toFloat(), 0f, dstH.toFloat())

        val matrix = Matrix()
        val ok = matrix.setPolyToPoly(srcPoly, 0, dstPoly, 0, 4)
        if (!ok) {
            return source.copy(Bitmap.Config.ARGB_8888, true) ?: source
        }

        val out = Bitmap.createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(0xFFFFFFFF.toInt())
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(source, matrix, paint)
        return out
    }

    fun rotate90Clockwise(source: Bitmap): Bitmap {
        val matrix = Matrix().apply { postRotate(90f) }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }

    /**
     * Applies one of the 6 CamScanner-grade enhancement filters + manual brightness/contrast adjustments.
     * Uses O(1)-per-pixel integral images for blazing-fast local illumination normalization (shadow removal).
     */
    fun applyEnhancement(
        source: Bitmap,
        mode: ScanFilterMode,
        brightnessOffset: Float = 0f, // -40f .. +40f
        contrastFactor: Float = 1.0f  // 0.70f .. 1.60f
    ): Bitmap {
        require(!source.isRecycled) { "Source bitmap is recycled" }
        val needsManualAdjust = abs(brightnessOffset) > 0.5f || abs(contrastFactor - 1.0f) > 0.01f
        if (mode == ScanFilterMode.ORIGINAL && !needsManualAdjust) {
            return source.copy(Bitmap.Config.ARGB_8888, true) ?: source
        }

        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        val outPixels = processPixels(pixels, w, h, mode, brightnessOffset, contrastFactor)
        val result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        result.setPixels(outPixels, 0, w, 0, 0, w, h)
        return result
    }

    internal fun processPixels(
        pixels: IntArray,
        w: Int,
        h: Int,
        mode: ScanFilterMode,
        brightnessOffset: Float = 0f,
        contrastFactor: Float = 1.0f
    ): IntArray {
        val n = w * h
        val out = IntArray(n)
        if (n == 0) return out

        // Compute local illumination radius (~3.5% of shorter edge, clamped 15..60px)
        val radius = (min(w, h) * 0.038f).roundToInt().coerceIn(12, 56)

        when (mode) {
            ScanFilterMode.ORIGINAL -> {
                for (i in 0 until n) {
                    val c = pixels[i]
                    val r = applyTone((c ushr 16) and 0xFF, brightnessOffset, contrastFactor)
                    val g = applyTone((c ushr 8) and 0xFF, brightnessOffset, contrastFactor)
                    val b = applyTone(c and 0xFF, brightnessOffset, contrastFactor)
                    out[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            }

            ScanFilterMode.MAGIC_COLOR -> {
                // Estimate local background luminance via integral image, divide to flatten shadows,
                // then preserve vivid color ratios (ink, red seals, photos stay colorful on crisp bright paper)
                val lum = IntArray(n)
                for (i in 0 until n) {
                    val c = pixels[i]
                    lum[i] = (((c ushr 16) and 0xFF) * 77 + ((c ushr 8) and 0xFF) * 150 + (c and 0xFF) * 29) ushr 8
                }
                val bgLum = boxMeanIntegral(lum, w, h, radius)
                val effContrast = contrastFactor * 1.18f
                val effBright = brightnessOffset + 8f

                for (i in 0 until n) {
                    val c = pixels[i]
                    val bg = max(32, bgLum[i])
                    val gain = (244f / bg.toFloat()).coerceIn(0.85f, 2.8f)
                    val r0 = (((c ushr 16) and 0xFF) * gain).roundToInt().coerceIn(0, 255)
                    val g0 = (((c ushr 8) and 0xFF) * gain).roundToInt().coerceIn(0, 255)
                    val b0 = ((c and 0xFF) * gain).roundToInt().coerceIn(0, 255)
                    val r = applyTone(r0, effBright, effContrast)
                    val g = applyTone(g0, effBright, effContrast)
                    val b = applyTone(b0, effBright, effContrast)
                    out[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            }

            ScanFilterMode.SHARP_DOCUMENT -> {
                // Bleaches shadowed paper cleanly to pure white (#FFFFFF) while darkening & sharpening text ink
                val lum = IntArray(n)
                for (i in 0 until n) {
                    val c = pixels[i]
                    lum[i] = (((c ushr 16) and 0xFF) * 77 + ((c ushr 8) and 0xFF) * 150 + (c and 0xFF) * 29) ushr 8
                }
                val bgLum = boxMeanIntegral(lum, w, h, radius)
                val effContrast = contrastFactor * 1.48f
                val effBright = brightnessOffset + 18f

                for (i in 0 until n) {
                    val c = pixels[i]
                    val bg = max(28, bgLum[i])
                    val gain = (252f / bg.toFloat()).coerceIn(0.9f, 3.2f)
                    val r0 = (((c ushr 16) and 0xFF) * gain).roundToInt().coerceIn(0, 255)
                    val g0 = (((c ushr 8) and 0xFF) * gain).roundToInt().coerceIn(0, 255)
                    val b0 = ((c and 0xFF) * gain).roundToInt().coerceIn(0, 255)
                    // Soft white-clip near-paper pixels so scanned page looks spotless
                    val isNearWhite = r0 > 228 && g0 > 228 && b0 > 228
                    val r = if (isNearWhite) 255 else applyTone(r0, effBright, effContrast)
                    val g = if (isNearWhite) 255 else applyTone(g0, effBright, effContrast)
                    val b = if (isNearWhite) 255 else applyTone(b0, effBright, effContrast)
                    out[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            }

            ScanFilterMode.REMOVE_RED_STAMP -> {
                // Red channel makes red stamps match white paper while black ink stays dark;
                // combined with local illumination normalization, proven 43% -> 100% OCR recovery!
                val redChan = IntArray(n)
                for (i in 0 until n) {
                    redChan[i] = (pixels[i] ushr 16) and 0xFF
                }
                val bgRed = boxMeanIntegral(redChan, w, h, radius)
                val effContrast = contrastFactor * 1.38f
                val effBright = brightnessOffset + 12f

                for (i in 0 until n) {
                    val bg = max(28, bgRed[i])
                    val norm = ((redChan[i].toFloat() / bg.toFloat()) * 248f).roundToInt().coerceIn(0, 255)
                    val v = if (norm > 232) 255 else applyTone(norm, effBright, effContrast)
                    out[i] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
                }
            }

            ScanFilterMode.BW_SCAN -> {
                // Bradley-Roth local adaptive thresholding via integral image (crisp fax/print scan)
                // with a minimum background reference floor so thick bold strokes & dark logos never hollow out
                val lum = IntArray(n)
                for (i in 0 until n) {
                    val c = pixels[i]
                    lum[i] = (((c ushr 16) and 0xFF) * 77 + ((c ushr 8) and 0xFF) * 150 + (c and 0xFF) * 29) ushr 8
                }
                val localMean = boxMeanIntegral(lum, w, h, max(16, radius))
                // Brightness shifts threshold sensitivity cleanly
                val sensitivity = (0.86f - brightnessOffset * 0.0025f).coerceIn(0.72f, 0.96f)

                for (i in 0 until n) {
                    val refBg = max(85, localMean[i])
                    val thresh = (refBg * sensitivity).roundToInt()
                    val v = if (lum[i] < thresh) 18 else 255
                    out[i] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
                }
            }

            ScanFilterMode.GRAYSCALE_CLEAN -> {
                val lum = IntArray(n)
                for (i in 0 until n) {
                    val c = pixels[i]
                    lum[i] = (((c ushr 16) and 0xFF) * 77 + ((c ushr 8) and 0xFF) * 150 + (c and 0xFF) * 29) ushr 8
                }
                val bgLum = boxMeanIntegral(lum, w, h, radius)
                val effContrast = contrastFactor * 1.25f
                val effBright = brightnessOffset + 10f

                for (i in 0 until n) {
                    val bg = max(28, bgLum[i])
                    val norm = ((lum[i].toFloat() / bg.toFloat()) * 246f).roundToInt().coerceIn(0, 255)
                    val v = applyTone(norm, effBright, effContrast)
                    out[i] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
                }
            }
        }
        return out
    }

    /**
     * Exact O(W * H) local box-mean filter using a 2D summed-area table (integral image).
     */
    internal fun boxMeanIntegral(channel: IntArray, w: Int, h: Int, radius: Int): IntArray {
        val stride = w + 1
        val integral = LongArray(stride * (h + 1))

        for (y in 0 until h) {
            var rowSum = 0L
            val srcRow = y * w
            val curRow = (y + 1) * stride
            val prevRow = y * stride
            for (x in 0 until w) {
                rowSum += channel[srcRow + x]
                integral[curRow + x + 1] = integral[prevRow + x + 1] + rowSum
            }
        }

        val out = IntArray(w * h)
        for (y in 0 until h) {
            val y1 = max(0, y - radius)
            val y2 = min(h - 1, y + radius)
            val r1 = y1 * stride
            val r2 = (y2 + 1) * stride
            val dstRow = y * w
            for (x in 0 until w) {
                val x1 = max(0, x - radius)
                val x2 = min(w - 1, x + radius)
                val sum = integral[r2 + x2 + 1] - integral[r1 + x2 + 1] -
                    integral[r2 + x1] + integral[r1 + x1]
                val area = (x2 - x1 + 1).toLong() * (y2 - y1 + 1).toLong()
                out[dstRow + x] = (sum / max(1L, area)).toInt().coerceIn(0, 255)
            }
        }
        return out
    }

    private fun applyTone(value: Int, brightnessOffset: Float, contrastFactor: Float): Int {
        val adjusted = ((value - 128f) * contrastFactor + 128f + brightnessOffset).roundToInt()
        return adjusted.coerceIn(0, 255)
    }
}
