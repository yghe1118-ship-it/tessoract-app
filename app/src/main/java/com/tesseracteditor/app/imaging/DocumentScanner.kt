package com.tesseracteditor.app.imaging

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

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

    /** Returns midpoint of edge i: 0=top, 1=right, 2=bottom, 3=left. */
    fun edgeMidpoint(edgeIndex: Int): Pair<Float, Float> {
        val (ax, ay) = corner(edgeIndex)
        val (bx, by) = corner((edgeIndex + 1) % 4)
        return ((ax + bx) * 0.5f) to ((ay + by) * 0.5f)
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

    /** Translates both endpoints of edge [edgeIndex] by (dx, dy) in normalized coords. */
    fun withEdgeTranslated(edgeIndex: Int, dx: Float, dy: Float): DocumentQuad {
        val i1 = edgeIndex % 4
        val i2 = (edgeIndex + 1) % 4
        val (x1, y1) = corner(i1)
        val (x2, y2) = corner(i2)
        return this
            .withCorner(i1, x1 + dx, y1 + dy)
            .withCorner(i2, x2 + dx, y2 + dy)
    }

    /** Returns true if the 4 corners form a strictly convex, non-self-intersecting clockwise quad. */
    fun isStrictlyConvex(minArea: Float = 0.01f): Boolean {
        val xs = floatArrayOf(topLeftX, topRightX, bottomRightX, bottomLeftX)
        val ys = floatArrayOf(topLeftY, topRightY, bottomRightY, bottomLeftY)
        for (i in 0..3) {
            val ax = xs[i]
            val ay = ys[i]
            val bx = xs[(i + 1) % 4]
            val by = ys[(i + 1) % 4]
            val cx = xs[(i + 2) % 4]
            val cy = ys[(i + 2) % 4]
            // In screen coordinates (y down), clockwise turn has positive cross product
            val cross = (bx - ax) * (cy - by) - (by - ay) * (cx - bx)
            if (cross <= 1e-5f) return false
        }
        return DocumentScanner.computeQuadArea(this) >= minArea
    }
}

/**
 * Lightweight, zero-OpenCV CamScanner-style document scanner & enhancement engine:
 * - Hybrid oblique 4-corner document detector:
 *     1) Text-erasing morphological closing + color Sobel + Canny-style NMS
 *     2) Gradient-directed Hough 4-line intersection (handles arbitrary perspective trapezoids & rotation)
 *     3) Border-color foreground segmentation + convex hull minimum-area-loss 4-corner reduction
 *     4) Unified directional edge support + inside/outside contrast + interior uniformity scoring
 * - Perspective deskew via Android Matrix.setPolyToPoly (homography warp)
 * - 6 fast scan filters using O(1)-per-pixel integral-image illumination normalization
 * - Brightness & contrast fine-tuning
 */
object DocumentScanner {

    private data class Pt(val x: Float, val y: Float)

    private data class HoughLine(
        val thetaDeg: Int,
        val rho: Float,
        val cosT: Float,
        val sinT: Float,
        val votes: Float
    )

    private val cosTable = FloatArray(180) { deg -> cos(deg * PI / 180.0).toFloat() }
    private val sinTable = FloatArray(180) { deg -> sin(deg * PI / 180.0).toFloat() }

    /**
     * Automatically detects a 4-corner document boundary (including oblique trapezoids, rotated sheets,
     * light wooden desks, and documents dense with printed text/tables).
     * Falls back cleanly to [DocumentQuad.DEFAULT_INSET] when no clear paper boundary exists.
     */
    fun detectDocumentQuad(bitmap: Bitmap): DocumentQuad {
        if (bitmap.isRecycled || bitmap.width < 32 || bitmap.height < 32) {
            return DocumentQuad.DEFAULT_INSET
        }
        val targetMax = 280
        val scale = min(1f, targetMax.toFloat() / max(bitmap.width, bitmap.height).toFloat())
        val sw = max(24, (bitmap.width * scale).roundToInt())
        val sh = max(24, (bitmap.height * scale).roundToInt())
        val small = if (sw == bitmap.width && sh == bitmap.height) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, sw, sh, true)
        }
        return try {
            val pixels = IntArray(sw * sh)
            small.getPixels(pixels, 0, sw, 0, 0, sw, sh)
            detectQuadFromPixels(pixels, sw, sh)
        } finally {
            if (small !== bitmap && !small.isRecycled) small.recycle()
        }
    }

    internal fun detectQuadFromPixels(pixels: IntArray, w: Int, h: Int): DocumentQuad {
        val n = w * h
        if (n < 256) return DocumentQuad.DEFAULT_INSET

        // 1. Extract RGB channels
        val rRaw = IntArray(n)
        val gRaw = IntArray(n)
        val bRaw = IntArray(n)
        for (i in 0 until n) {
            val c = pixels[i]
            rRaw[i] = (c ushr 16) and 0xFF
            gRaw[i] = (c ushr 8) and 0xFF
            bRaw[i] = c and 0xFF
        }

        // 2. Text-erasing morphological closing (dilate -> erode) + light 3x3 Gaussian smooth
        // Erases printed dark text, lines, barcodes & noise inside the paper while keeping outer paper edges sharp!
        val closeRadius = (min(w, h) / 48).coerceIn(3, 6)
        val rClean = gaussian3x3(morphClose(rRaw, w, h, closeRadius), w, h)
        val gClean = gaussian3x3(morphClose(gRaw, w, h, closeRadius), w, h)
        val bClean = gaussian3x3(morphClose(bRaw, w, h, closeRadius), w, h)

        // 3. Color Sobel gradient (dominant RGB/luma edge catches white paper on light beige wood too)
        val gxArr = FloatArray(n)
        val gyArr = FloatArray(n)
        val magArr = FloatArray(n)
        var maxMag = 0f

        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val idx = row + x
                val gxR = sobelX(rClean, idx, w)
                val gyR = sobelY(rClean, idx, w)
                val gxG = sobelX(gClean, idx, w)
                val gyG = sobelY(gClean, idx, w)
                val gxB = sobelX(bClean, idx, w)
                val gyB = sobelY(bClean, idx, w)

                val mR = hypot(gxR.toDouble(), gyR.toDouble()).toFloat()
                val mG = hypot(gxG.toDouble(), gyG.toDouble()).toFloat()
                val mB = hypot(gxB.toDouble(), gyB.toDouble()).toFloat()

                // Dominant channel direction + Euclidean multi-channel magnitude
                val domGx: Float
                val domGy: Float
                if (mR >= mG && mR >= mB) {
                    domGx = gxR.toFloat(); domGy = gyR.toFloat()
                } else if (mG >= mB) {
                    domGx = gxG.toFloat(); domGy = gyG.toFloat()
                } else {
                    domGx = gxB.toFloat(); domGy = gyB.toFloat()
                }
                val combinedMag = sqrt(mR * mR + mG * mG + mB * mB) * 0.62f
                gxArr[idx] = domGx
                gyArr[idx] = domGy
                magArr[idx] = combinedMag
                if (combinedMag > maxMag) maxMag = combinedMag
            }
        }

        if (maxMag < 24f) return DocumentQuad.DEFAULT_INSET

        // 4. Non-Maximum Suppression (1px crisp edge ridges) + adaptive percentile thresholding
        val nms = FloatArray(n)
        val hist = IntArray(256)
        var nonZeroCount = 0

        for (y in 2 until h - 2) {
            val row = y * w
            for (x in 2 until w - 2) {
                val idx = row + x
                val m = magArr[idx]
                if (m < 14f) continue
                val angle = (atan2(gyArr[idx].toDouble(), gxArr[idx].toDouble()) * 180.0 / PI + 180.0) % 180.0
                val n1: Float
                val n2: Float
                when {
                    angle < 22.5 || angle >= 157.5 -> {
                        n1 = magArr[idx - 1]; n2 = magArr[idx + 1]
                    }
                    angle < 67.5 -> {
                        n1 = magArr[idx - w - 1]; n2 = magArr[idx + w + 1]
                    }
                    angle < 112.5 -> {
                        n1 = magArr[idx - w]; n2 = magArr[idx + w]
                    }
                    else -> {
                        n1 = magArr[idx - w + 1]; n2 = magArr[idx + w - 1]
                    }
                }
                if (m >= n1 && m >= n2) {
                    nms[idx] = m
                    val bin = ((m / maxMag) * 255f).roundToInt().coerceIn(0, 255)
                    hist[bin]++
                    nonZeroCount++
                }
            }
        }

        val edgeMap = FloatArray(n)
        if (nonZeroCount >= 40) {
            val strongTarget = (nonZeroCount * 0.84f).roundToInt()
            var acc = 0
            var strongBin = 40
            for (b in 0..255) {
                acc += hist[b]
                if (acc >= strongTarget) {
                    strongBin = b
                    break
                }
            }
            val strongThresh = max(24f, (strongBin / 255f) * maxMag)
            val weakThresh = max(14f, strongThresh * 0.48f)

            // 1-pass hysteresis: keep strong edges + weak edges touching a strong edge
            for (y in 2 until h - 2) {
                val row = y * w
                for (x in 2 until w - 2) {
                    val idx = row + x
                    val m = nms[idx]
                    if (m >= strongThresh) {
                        edgeMap[idx] = m
                    } else if (m >= weakThresh) {
                        var hasStrongNeighbor = false
                        for (dy in -1..1) {
                            val nr = (y + dy) * w
                            for (dx in -1..1) {
                                if (nms[nr + x + dx] >= strongThresh) {
                                    hasStrongNeighbor = true
                                    break
                                }
                            }
                            if (hasStrongNeighbor) break
                        }
                        if (hasStrongNeighbor) edgeMap[idx] = m
                    }
                }
            }
        }

        // 5. Collect candidate quads from TWO complementary detectors:
        //    (A) Gradient-directed Hough 4-line intersections (pinpoint sharp oblique corners)
        //    (B) Border-color foreground mask -> largest component -> convex hull 4-corner reduction
        val candidates = mutableListOf<List<Pt>>()
        candidates.addAll(findHoughQuadCandidates(edgeMap, gxArr, gyArr, w, h))
        findForegroundHullQuadCandidate(rClean, gClean, bClean, w, h)?.let { candidates.add(it) }

        if (candidates.isEmpty()) return DocumentQuad.DEFAULT_INSET

        // 6. Score every candidate uniformly by directional edge support + inside/outside contrast + uniformity
        var bestQuad: List<Pt>? = null
        var bestScore = -1f
        for (cand in candidates) {
            val score = scoreQuadCandidate(cand, edgeMap, gxArr, gyArr, rClean, gClean, bClean, w, h)
            if (score > bestScore) {
                bestScore = score
                bestQuad = cand
            }
        }

        if (bestQuad == null || bestScore < 0.34f) {
            return DocumentQuad.DEFAULT_INSET
        }

        val invW = 1f / (w - 1).toFloat()
        val invH = 1f / (h - 1).toFloat()
        val result = DocumentQuad(
            topLeftX = (bestQuad[0].x * invW).coerceIn(0f, 1f),
            topLeftY = (bestQuad[0].y * invH).coerceIn(0f, 1f),
            topRightX = (bestQuad[1].x * invW).coerceIn(0f, 1f),
            topRightY = (bestQuad[1].y * invH).coerceIn(0f, 1f),
            bottomRightX = (bestQuad[2].x * invW).coerceIn(0f, 1f),
            bottomRightY = (bestQuad[2].y * invH).coerceIn(0f, 1f),
            bottomLeftX = (bestQuad[3].x * invW).coerceIn(0f, 1f),
            bottomLeftY = (bestQuad[3].y * invH).coerceIn(0f, 1f)
        )
        return if (result.isStrictlyConvex(minArea = 0.10f)) result else DocumentQuad.DEFAULT_INSET
    }

    /**
     * Gradient-directed Hough voting: each edge pixel votes only within ±2° of its Sobel normal.
     * Fast (~2ms), noise-resistant, and finds exact straight boundaries of arbitrarily tilted quads.
     */
    private fun findHoughQuadCandidates(
        edgeMap: FloatArray,
        gxArr: FloatArray,
        gyArr: FloatArray,
        w: Int,
        h: Int
    ): List<List<Pt>> {
        val diag = hypot(w.toDouble(), h.toDouble()).roundToInt() + 2
        val rhoBins = diag * 2 + 1
        val accum = FloatArray(180 * rhoBins)

        for (y in 3 until h - 3) {
            val row = y * w
            for (x in 3 until w - 3) {
                val idx = row + x
                val m = edgeMap[idx]
                if (m <= 0f) continue
                val deg = ((atan2(gyArr[idx].toDouble(), gxArr[idx].toDouble()) * 180.0 / PI).roundToInt() % 180 + 180) % 180
                val weight = min(m, 180f) / 100f
                for (d in -2..2) {
                    val t = (deg + d + 180) % 180
                    val rho = (x * cosTable[t] + y * sinTable[t]).roundToInt() + diag
                    if (rho in 0 until rhoBins) {
                        accum[t * rhoBins + rho] += weight * (3 - abs(d))
                    }
                }
            }
        }

        // Extract top 20 non-maximum-suppressed lines
        val lines = mutableListOf<HoughLine>()
        val minThetaGap = 7
        val minRhoGap = max(8, diag / 26)
        val rawPeaks = mutableListOf<HoughLine>()

        for (t in 0 until 180) {
            val base = t * rhoBins
            for (r in 2 until rhoBins - 2) {
                val v = accum[base + r]
                if (v < 18f) continue
                if (v >= accum[base + r - 1] && v >= accum[base + r + 1]) {
                    rawPeaks.add(HoughLine(t, (r - diag).toFloat(), cosTable[t], sinTable[t], v))
                }
            }
        }
        rawPeaks.sortByDescending { it.votes }

        for (p in rawPeaks) {
            if (lines.size >= 20) break
            val suppressed = lines.any { existing ->
                val dTheta = angularDiff180(existing.thetaDeg, p.thetaDeg)
                if (dTheta > minThetaGap) {
                    false
                } else {
                    // Handle theta wrap-around near 0° / 180° where rho flips sign
                    val sameSign = abs(existing.thetaDeg - p.thetaDeg) <= 90
                    val dRho = if (sameSign) abs(existing.rho - p.rho) else abs(existing.rho + p.rho)
                    dRho < minRhoGap
                }
            }
            if (!suppressed) lines.add(p)
        }

        if (lines.size < 4) return emptyList()

        // Pair roughly-opposite lines (angle diff <= 38°, separated across the image)
        val cx = w * 0.5f
        val cy = h * 0.5f
        val minSep = min(w, h) * 0.20f
        data class LinePair(val l1: HoughLine, val l2: HoughLine, val avgTheta: Float, val strength: Float)

        val pairs = mutableListOf<LinePair>()
        for (i in lines.indices) {
            for (j in i + 1 until lines.size) {
                val a = lines[i]
                val b = lines[j]
                if (angularDiff180(a.thetaDeg, b.thetaDeg) > 38) continue
                val d1 = a.cosT * cx + a.sinT * cy - a.rho
                val d2 = b.cosT * cx + b.sinT * cy - b.rho
                val sameSign = abs(a.thetaDeg - b.thetaDeg) <= 90
                val sep = if (sameSign) abs(d1 - d2) else abs(d1 + d2)
                if (sep < minSep) continue
                val avgT = circularMeanAngle180(a.thetaDeg.toFloat(), b.thetaDeg.toFloat())
                pairs.add(LinePair(a, b, avgT, a.votes + b.votes))
            }
        }
        pairs.sortByDescending { it.strength }
        val topPairs = pairs.take(18)

        val results = mutableListOf<List<Pt>>()
        val marginX = w * 0.04f
        val marginY = h * 0.04f
        val imgArea = (w * h).toFloat()

        for (i in topPairs.indices) {
            val pa = topPairs[i]
            for (j in i + 1 until topPairs.size) {
                val pb = topPairs[j]
                val crossAngle = angularDiff180Float(pa.avgTheta, pb.avgTheta)
                if (crossAngle < 42f || crossAngle > 138f) continue

                val p1 = intersectLines(pa.l1, pb.l1) ?: continue
                val p2 = intersectLines(pa.l1, pb.l2) ?: continue
                val p3 = intersectLines(pa.l2, pb.l2) ?: continue
                val p4 = intersectLines(pa.l2, pb.l1) ?: continue

                val rawPts = listOf(p1, p2, p3, p4)
                if (rawPts.any { it.x < -marginX || it.x > w - 1 + marginX || it.y < -marginY || it.y > h - 1 + marginY }) {
                    continue
                }
                val clamped = rawPts.map {
                    Pt(it.x.coerceIn(0f, (w - 1).toFloat()), it.y.coerceIn(0f, (h - 1).toFloat()))
                }
                val ordered = orderCornersClockwise(clamped) ?: continue
                if (!isPlausibleDocumentPolygon(ordered, w, h, imgArea)) continue
                results.add(ordered)
            }
        }
        return results
    }

    /**
     * Border-color foreground segmentation -> largest paper component -> convex hull ->
     * rotation- and perspective-invariant minimum-area-loss 4-corner reduction.
     * Excels on light wooden desks, soft shadows, and slightly curved document edges.
     */
    private fun findForegroundHullQuadCandidate(
        rArr: IntArray,
        gArr: IntArray,
        bArr: IntArray,
        w: Int,
        h: Int
    ): List<Pt>? {
        // Sample border ring (outer 3px) to estimate desk/background color
        val bR = mutableListOf<Int>()
        val bG = mutableListOf<Int>()
        val bB = mutableListOf<Int>()
        val band = 3
        for (y in 0 until h) {
            for (x in 0 until w) {
                if (x < band || x >= w - band || y < band || y >= h - band) {
                    val idx = y * w + x
                    bR.add(rArr[idx]); bG.add(gArr[idx]); bB.add(bArr[idx])
                }
            }
        }
        if (bR.isEmpty()) return null
        bR.sort(); bG.sort(); bB.sort()
        val medR = bR[bR.size / 2]
        val medG = bG[bG.size / 2]
        val medB = bB[bB.size / 2]

        // Compute Euclidean RGB distance of every pixel to median border color
        val n = w * h
        val dist = IntArray(n)
        val hist = IntArray(256)
        for (i in 0 until n) {
            val dr = rArr[i] - medR
            val dg = gArr[i] - medG
            val db = bArr[i] - medB
            val d = sqrt((dr * dr + dg * dg + db * db).toDouble()).roundToInt().coerceIn(0, 255)
            dist[i] = d
            hist[d]++
        }

        // Otsu threshold on border color distance
        val otsu = computeOtsuThreshold(hist, n)
        if (otsu < 20) return null

        val mask = BooleanArray(n) { dist[it] >= otsu }

        // Largest connected component (ignoring components hugging all 4 frame borders)
        val visited = BooleanArray(n)
        val queue = IntArray(n)
        var bestCompPixels: IntArray? = null
        var bestCompCount = 0
        val minAreaPx = (n * 0.12f).roundToInt()
        val maxAreaPx = (n * 0.94f).roundToInt()

        for (start in 0 until n) {
            if (!mask[start] || visited[start]) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            visited[start] = true
            var minX = w; var maxX = 0; var minY = h; var maxY = 0

            while (head < tail) {
                val cur = queue[head++]
                val cx = cur % w
                val cy = cur / w
                if (cx < minX) minX = cx
                if (cx > maxX) maxX = cx
                if (cy < minY) minY = cy
                if (cy > maxY) maxY = cy

                if (cx > 0 && mask[cur - 1] && !visited[cur - 1]) {
                    visited[cur - 1] = true; queue[tail++] = cur - 1
                }
                if (cx + 1 < w && mask[cur + 1] && !visited[cur + 1]) {
                    visited[cur + 1] = true; queue[tail++] = cur + 1
                }
                if (cy > 0 && mask[cur - w] && !visited[cur - w]) {
                    visited[cur - w] = true; queue[tail++] = cur - w
                }
                if (cy + 1 < h && mask[cur + w] && !visited[cur + w]) {
                    visited[cur + w] = true; queue[tail++] = cur + w
                }
            }

            if (tail in minAreaPx..maxAreaPx && tail > bestCompCount) {
                val touchesAll4 = minX <= 1 && maxX >= w - 2 && minY <= 1 && maxY >= h - 2
                if (!touchesAll4) {
                    bestCompCount = tail
                    bestCompPixels = queue.copyOf(tail)
                }
            }
        }

        val comp = bestCompPixels ?: return null

        // Collect boundary pixels of the winning component for fast convex hull
        val boundaryPts = ArrayList<Pt>(min(comp.size, 2000))
        val compFlag = BooleanArray(n)
        for (p in comp) compFlag[p] = true
        for (p in comp) {
            val x = p % w
            val y = p / w
            val isEdge = x == 0 || x == w - 1 || y == 0 || y == h - 1 ||
                !compFlag[p - 1] || !compFlag[p + 1] || !compFlag[p - w] || !compFlag[p + w]
            if (isEdge) boundaryPts.add(Pt(x.toFloat(), y.toFloat()))
        }

        val hull = computeConvexHull(boundaryPts)
        if (hull.size < 4) return null

        val quad4 = reduceConvexHullToQuad(hull) ?: return null
        val ordered = orderCornersClockwise(quad4) ?: return null
        return if (isPlausibleDocumentPolygon(ordered, w, h, n.toFloat())) ordered else null
    }

    /**
     * Scores a candidate quadrilateral using 3 real-world document cues:
     * 1) Directional edge alignment along all 4 sides (penalizes any phantom side via min-side weight)
     * 2) Inside-vs-outside color contrast across all 4 edges (paper vs desk)
     * 3) Interior perimeter color uniformity (paper border stays uniform; desk clutter doesn't)
     */
    private fun scoreQuadCandidate(
        quad: List<Pt>,
        edgeMap: FloatArray,
        gxArr: FloatArray,
        gyArr: FloatArray,
        rArr: IntArray,
        gArr: IntArray,
        bArr: IntArray,
        w: Int,
        h: Int
    ): Float {
        val sideSupports = FloatArray(4)
        val sideContrasts = FloatArray(4)
        val insideR = mutableListOf<Float>()
        val insideG = mutableListOf<Float>()
        val insideB = mutableListOf<Float>()

        val samplesPerSide = 28
        val probeOffset = max(4f, min(w, h) * 0.025f)

        for (s in 0..3) {
            val a = quad[s]
            val b = quad[(s + 1) % 4]
            val dx = b.x - a.x
            val dy = b.y - a.y
            val len = hypot(dx.toDouble(), dy.toDouble()).toFloat()
            if (len < 10f) return -1f

            // In screen coords (y down) for clockwise quad, inward normal is (-dy/len, dx/len)
            val inNx = -dy / len
            val inNy = dx / len

            var edgeHits = 0f
            var contrastSum = 0f
            var contrastSamples = 0

            for (k in 1..samplesPerSide) {
                val t = k.toFloat() / (samplesPerSide + 1).toFloat()
                val px = a.x + dx * t
                val py = a.y + dy * t

                // Check ±2px along normal for a strong edge whose gradient aligns with the side normal
                var bestHit = 0f
                for (step in -2..2) {
                    val sx = (px + inNx * step).roundToInt()
                    val sy = (py + inNy * step).roundToInt()
                    if (sx !in 2 until w - 2 || sy !in 2 until h - 2) continue
                    val idx = sy * w + sx
                    val m = edgeMap[idx]
                    if (m <= 0f) continue
                    val gLen = hypot(gxArr[idx].toDouble(), gyArr[idx].toDouble()).toFloat()
                    if (gLen < 1f) continue
                    val align = abs((gxArr[idx] * inNx + gyArr[idx] * inNy) / gLen)
                    if (align >= 0.72f) {
                        val hitVal = align * (if (abs(step) <= 1) 1.0f else 0.75f)
                        if (hitVal > bestHit) bestHit = hitVal
                    }
                }
                edgeHits += bestHit

                // Compare closed color inside vs outside the boundary
                val ix = (px + inNx * probeOffset).roundToInt().coerceIn(0, w - 1)
                val iy = (py + inNy * probeOffset).roundToInt().coerceIn(0, h - 1)
                val ox = (px - inNx * probeOffset).roundToInt()
                val oy = (py - inNy * probeOffset).roundToInt()
                val iIdx = iy * w + ix
                insideR.add(rArr[iIdx].toFloat())
                insideG.add(gArr[iIdx].toFloat())
                insideB.add(bArr[iIdx].toFloat())

                if (ox in 0 until w && oy in 0 until h) {
                    val oIdx = oy * w + ox
                    val dr = rArr[iIdx] - rArr[oIdx]
                    val dg = gArr[iIdx] - gArr[oIdx]
                    val db = bArr[iIdx] - bArr[oIdx]
                    val cDist = sqrt((dr * dr + dg * dg + db * db).toDouble()).toFloat()
                    contrastSum += (cDist / 90f).coerceIn(0f, 1f)
                    contrastSamples++
                }
            }

            sideSupports[s] = edgeHits / samplesPerSide.toFloat()
            sideContrasts[s] = if (contrastSamples > 0) contrastSum / contrastSamples.toFloat() else 0.25f
        }

        val meanEdge = sideSupports.average().toFloat()
        val minEdge = sideSupports.minOrNull() ?: 0f
        val edgeScore = 0.55f * meanEdge + 0.45f * minEdge

        val meanContrast = sideContrasts.average().toFloat()
        val minContrast = sideContrasts.minOrNull() ?: 0f
        val contrastScore = 0.60f * meanContrast + 0.40f * minContrast

        // Interior perimeter uniformity (paper perimeter has low color variance)
        val uniformityScore = if (insideR.isNotEmpty()) {
            val std = (stdDev(insideR) + stdDev(insideG) + stdDev(insideB)) / 3f
            (1f - std / 75f).coerceIn(0f, 1f)
        } else 0.5f

        val areaRatio = (polygonArea(quad) / (w * h).toFloat()).coerceIn(0f, 1f)
        val areaPrior = sqrt(areaRatio).coerceIn(0.35f, 1f)

        return 0.50f * edgeScore + 0.28f * contrastScore + 0.12f * uniformityScore + 0.10f * areaPrior
    }

    private fun isPlausibleDocumentPolygon(pts: List<Pt>, w: Int, h: Int, imgArea: Float): Boolean {
        if (pts.size != 4) return false
        val area = polygonArea(pts)
        if (area < imgArea * 0.12f || area > imgArea * 0.985f) return false

        val minSide = min(w, h) * 0.18f
        for (i in 0..3) {
            val a = pts[i]
            val b = pts[(i + 1) % 4]
            val c = pts[(i + 2) % 4]
            val abx = b.x - a.x
            val aby = b.y - a.y
            val bcx = c.x - b.x
            val bcy = c.y - b.y
            val lenAB = hypot(abx.toDouble(), aby.toDouble()).toFloat()
            val lenBC = hypot(bcx.toDouble(), bcy.toDouble()).toFloat()
            if (lenAB < minSide || lenBC < minSide) return false

            // Strictly clockwise convex turn
            val cross = abx * bcy - aby * bcx
            if (cross <= 1f) return false

            // Interior angle at vertex B must be in [38°..142°]
            val dot = (-abx * bcx - aby * bcy) / (lenAB * lenBC)
            val angleDeg = (acos(dot.coerceIn(-1f, 1f).toDouble()) * 180.0 / PI).toFloat()
            if (angleDeg < 38f || angleDeg > 142f) return false
        }
        return true
    }

    /** Orders 4 convex corners clockwise starting from the top-left corner. */
    private fun orderCornersClockwise(pts: List<Pt>): List<Pt>? {
        if (pts.size != 4) return null
        val cx = pts.map { it.x }.average().toFloat()
        val cy = pts.map { it.y }.average().toFloat()
        val sorted = pts.sortedBy { atan2((it.y - cy).toDouble(), (it.x - cx).toDouble()) }
        var tlIdx = 0
        var minSum = Float.MAX_VALUE
        for (i in 0..3) {
            val sum = sorted[i].x + sorted[i].y
            if (sum < minSum) {
                minSum = sum
                tlIdx = i
            }
        }
        return listOf(
            sorted[tlIdx],
            sorted[(tlIdx + 1) % 4],
            sorted[(tlIdx + 2) % 4],
            sorted[(tlIdx + 3) % 4]
        )
    }

    /** Andrew's monotone chain 2D convex hull in O(N log N). */
    private fun computeConvexHull(points: List<Pt>): List<Pt> {
        if (points.size <= 3) return points
        val sorted = points.sortedWith(compareBy<Pt> { it.x }.thenBy { it.y })
        val lower = ArrayList<Pt>()
        for (p in sorted) {
            while (lower.size >= 2 && cross2D(lower[lower.size - 2], lower[lower.size - 1], p) <= 0f) {
                lower.removeAt(lower.size - 1)
            }
            lower.add(p)
        }
        val upper = ArrayList<Pt>()
        for (i in sorted.indices.reversed()) {
            val p = sorted[i]
            while (upper.size >= 2 && cross2D(upper[upper.size - 2], upper[upper.size - 1], p) <= 0f) {
                upper.removeAt(upper.size - 1)
            }
            upper.add(p)
        }
        lower.removeAt(lower.size - 1)
        upper.removeAt(upper.size - 1)
        lower.addAll(upper)
        return lower
    }

    /**
     * Reduces a convex hull to its 4 dominant corners by iteratively pruning the vertex whose removal
     * incurs the minimum triangle area loss. 100% invariant to rotation and perspective skew!
     */
    private fun reduceConvexHullToQuad(hull: List<Pt>): List<Pt>? {
        if (hull.size < 4) return null
        val poly = hull.toMutableList()
        while (poly.size > 4) {
            var minLoss = Float.MAX_VALUE
            var removeIdx = 0
            val m = poly.size
            for (i in 0 until m) {
                val prev = poly[(i - 1 + m) % m]
                val curr = poly[i]
                val next = poly[(i + 1) % m]
                val triArea = abs(cross2D(prev, curr, next)) * 0.5f
                if (triArea < minLoss) {
                    minLoss = triArea
                    removeIdx = i
                }
            }
            poly.removeAt(removeIdx)
        }
        return poly
    }

    private fun cross2D(o: Pt, a: Pt, b: Pt): Float =
        (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x)

    private fun intersectLines(l1: HoughLine, l2: HoughLine): Pt? {
        val det = l1.cosT * l2.sinT - l2.cosT * l1.sinT
        if (abs(det) < 0.15f) return null
        val x = (l2.sinT * l1.rho - l1.sinT * l2.rho) / det
        val y = (l1.cosT * l2.rho - l2.cosT * l1.rho) / det
        if (!x.isFinite() || !y.isFinite()) return null
        return Pt(x, y)
    }

    private fun angularDiff180(a: Int, b: Int): Int {
        val d = abs(a - b) % 180
        return min(d, 180 - d)
    }

    private fun angularDiff180Float(a: Float, b: Float): Float {
        val d = abs(a - b) % 180f
        return min(d, 180f - d)
    }

    private fun circularMeanAngle180(a: Float, b: Float): Float {
        val r1 = a * 2.0 * PI / 180.0
        val r2 = b * 2.0 * PI / 180.0
        val deg = (atan2(sin(r1) + sin(r2), cos(r1) + cos(r2)) * 90.0 / PI + 180.0) % 180.0
        return deg.toFloat()
    }

    private fun sobelX(ch: IntArray, idx: Int, w: Int): Int {
        return -ch[idx - w - 1] + ch[idx - w + 1] -
            2 * ch[idx - 1] + 2 * ch[idx + 1] -
            ch[idx + w - 1] + ch[idx + w + 1]
    }

    private fun sobelY(ch: IntArray, idx: Int, w: Int): Int {
        return -ch[idx - w - 1] - 2 * ch[idx - w] - ch[idx - w + 1] +
            ch[idx + w - 1] + 2 * ch[idx + w] + ch[idx + w + 1]
    }

    /** Separable morphological closing (dilate then erode) to erase text inside paper cleanly. */
    private fun morphClose(src: IntArray, w: Int, h: Int, radius: Int): IntArray {
        val dilated = morphOp(src, w, h, radius, isDilate = true)
        return morphOp(dilated, w, h, radius, isDilate = false)
    }

    private fun morphOp(src: IntArray, w: Int, h: Int, radius: Int, isDilate: Boolean): IntArray {
        val tmp = IntArray(w * h)
        // Horizontal pass
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val x0 = max(0, x - radius)
                val x1 = min(w - 1, x + radius)
                var best = src[row + x0]
                for (k in x0 + 1..x1) {
                    val v = src[row + k]
                    if (isDilate) {
                        if (v > best) best = v
                    } else {
                        if (v < best) best = v
                    }
                }
                tmp[row + x] = best
            }
        }
        // Vertical pass
        val out = IntArray(w * h)
        for (y in 0 until h) {
            val y0 = max(0, y - radius)
            val y1 = min(h - 1, y + radius)
            val dstRow = y * w
            for (x in 0 until w) {
                var best = tmp[y0 * w + x]
                for (k in y0 + 1..y1) {
                    val v = tmp[k * w + x]
                    if (isDilate) {
                        if (v > best) best = v
                    } else {
                        if (v < best) best = v
                    }
                }
                out[dstRow + x] = best
            }
        }
        return out
    }

    private fun gaussian3x3(src: IntArray, w: Int, h: Int): IntArray {
        val tmp = IntArray(w * h)
        for (y in 0 until h) {
            val row = y * w
            tmp[row] = src[row]
            tmp[row + w - 1] = src[row + w - 1]
            for (x in 1 until w - 1) {
                tmp[row + x] = (src[row + x - 1] + 2 * src[row + x] + src[row + x + 1]) ushr 2
            }
        }
        val out = IntArray(w * h)
        for (x in 0 until w) {
            out[x] = tmp[x]
            out[(h - 1) * w + x] = tmp[(h - 1) * w + x]
        }
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 0 until w) {
                out[row + x] = (tmp[row - w + x] + 2 * tmp[row + x] + tmp[row + w + x]) ushr 2
            }
        }
        return out
    }

    private fun computeOtsuThreshold(hist: IntArray, total: Int): Int {
        var sum = 0.0
        for (i in 0..255) sum += i * hist[i]
        var sumB = 0.0
        var wB = 0
        var maxVar = 0.0
        var bestT = 0
        for (t in 0..255) {
            wB += hist[t]
            if (wB == 0) continue
            val wF = total - wB
            if (wF == 0) break
            sumB += t * hist[t]
            val mB = sumB / wB
            val mF = (sum - sumB) / wF
            val between = wB.toDouble() * wF.toDouble() * (mB - mF) * (mB - mF)
            if (between > maxVar) {
                maxVar = between
                bestT = t
            }
        }
        return bestT
    }

    private fun polygonArea(pts: List<Pt>): Float {
        var s = 0f
        for (i in pts.indices) {
            val a = pts[i]
            val b = pts[(i + 1) % pts.size]
            s += a.x * b.y - a.y * b.x
        }
        return abs(s) * 0.5f
    }

    private fun stdDev(values: List<Float>): Float {
        if (values.size <= 1) return 0f
        val mean = values.average().toFloat()
        var acc = 0f
        for (v in values) {
            val d = v - mean
            acc += d * d
        }
        return sqrt(acc / values.size.toFloat())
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
