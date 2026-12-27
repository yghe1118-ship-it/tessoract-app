package com.tesseracteditor.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.core.app.ApplicationProvider
import com.tesseracteditor.app.imaging.ColorSampler
import com.tesseracteditor.app.imaging.DocumentQuad
import com.tesseracteditor.app.imaging.DocumentScanner
import com.tesseracteditor.app.imaging.ExportFormat
import com.tesseracteditor.app.imaging.ImageIO
import com.tesseracteditor.app.imaging.ImageRenderer
import com.tesseracteditor.app.imaging.ScanFilterMode
import com.tesseracteditor.app.model.BoxRect
import com.tesseracteditor.app.model.EdgeColors
import com.tesseracteditor.app.model.EditableTextBlock
import com.tesseracteditor.app.model.EraseMode
import com.tesseracteditor.app.ocr.OcrResultProcessor
import com.tesseracteditor.app.ocr.RawOcrDetection
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DocumentScannerAndV13Test {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        runCatching {
            val cacheField = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache")
            cacheField.isAccessible = true
            (cacheField.get(null) as? MutableMap<*, *>)?.clear()
        }
    }

    @Test
    fun detectDocumentQuadFindsPaperOnDarkDeskAndWarpPerspectiveRectifiesIt() {
        val bmp = Bitmap.createBitmap(400, 500, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.rgb(30, 34, 42)) // dark desk
        // Draw crisp white paper sheet from (60, 70) to (340, 430)
        c.drawRect(60f, 70f, 340f, 430f, Paint().apply { color = Color.WHITE })

        val detected = DocumentScanner.detectDocumentQuad(bmp)
        assertTrue("Expected TL near 0.15, got ${detected.topLeftX}", detected.topLeftX in 0.08f..0.24f)
        assertTrue("Expected BR near 0.85, got ${detected.bottomRightX}", detected.bottomRightX in 0.76f..0.92f)

        val warped = DocumentScanner.warpPerspective(bmp, detected)
        assertTrue(warped.width in 200..350)
        assertTrue(warped.height in 280..420)
        // Center of rectified document must be white paper
        val centerPx = warped.getPixel(warped.width / 2, warped.height / 2)
        assertTrue(ColorSampler.isNearColor(centerPx, Color.WHITE, tolerance = 12))
    }

    @Test
    fun detectDocumentQuadAccuratelyFindsObliqueTrapezoidWithDenseTextAndDeskClutter() {
        val w = 480
        val h = 560
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        // Textured dark-brown wooden desk with streaks
        c.drawColor(Color.rgb(68, 52, 42))
        val streakPaint = Paint().apply { color = Color.rgb(82, 64, 52); strokeWidth = 3f }
        for (y in 0 until h step 14) {
            c.drawLine(0f, y.toFloat(), w.toFloat(), (y + 6).toFloat(), streakPaint)
        }
        // Bright desk clutter near top-left & bottom-right corners (used to hijack naive x+y detector!)
        c.drawRect(14f, 16f, 52f, 44f, Paint().apply { color = Color.rgb(210, 210, 215) })
        c.drawRect(435f, 515f, 466f, 544f, Paint().apply { color = Color.rgb(195, 195, 200) })

        // True oblique perspective trapezoid paper sheet
        val tl = 120f to 75f
        val tr = 365f to 105f
        val br = 415f to 475f
        val bl = 55f to 440f
        val paperPath = android.graphics.Path().apply {
            moveTo(tl.first, tl.second)
            lineTo(tr.first, tr.second)
            lineTo(br.first, br.second)
            lineTo(bl.first, bl.second)
            close()
        }
        c.drawPath(paperPath, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(248, 247, 244) })

        // Draw dense dark printed text lines & red stamp inside the paper
        val inkPaint = Paint().apply { color = Color.rgb(25, 25, 25); strokeWidth = 4f }
        for (row in 0 until 9) {
            val f = 0.18f + row * 0.08f
            val lx = tl.first + (bl.first - tl.first) * f + 24f
            val ly = tl.second + (bl.second - tl.second) * f
            val rx = tr.first + (br.first - tr.first) * f - 24f
            val ry = tr.second + (br.second - tr.second) * f
            c.drawLine(lx, ly, rx, ry, inkPaint)
        }
        c.drawCircle(300f, 340f, 24f, Paint().apply {
            color = Color.rgb(215, 42, 42)
            style = Paint.Style.STROKE
            strokeWidth = 4f
        })

        val detected = DocumentScanner.detectDocumentQuad(bmp)
        fun assertCornerNear(name: String, actualX: Float, actualY: Float, expX: Float, expY: Float) {
            val dx = kotlin.math.abs(actualX - expX / (w - 1f))
            val dy = kotlin.math.abs(actualY - expY / (h - 1f))
            assertTrue(
                "$name mismatch: got ($actualX, $actualY), expected (${expX / (w - 1f)}, ${expY / (h - 1f)}), err=($dx, $dy)",
                dx <= 0.045f && dy <= 0.045f
            )
        }
        assertCornerNear("TL", detected.topLeftX, detected.topLeftY, tl.first, tl.second)
        assertCornerNear("TR", detected.topRightX, detected.topRightY, tr.first, tr.second)
        assertCornerNear("BR", detected.bottomRightX, detected.bottomRightY, br.first, br.second)
        assertCornerNear("BL", detected.bottomLeftX, detected.bottomLeftY, bl.first, bl.second)
        assertTrue(detected.isStrictlyConvex())
    }

    @Test
    fun detectDocumentQuadFindsRotatedSheetOnLightBeigeDeskAndConvexityGuardsHold() {
        val w = 480
        val h = 560
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        // Light warm beige wooden desk (low luminance contrast vs paper, distinct chroma)
        c.drawColor(Color.rgb(198, 166, 130))

        // Rotated ~18° white sheet centered in frame
        val cx = 240f
        val cy = 280f
        val hw = 130f
        val hh = 175f
        val rad = Math.toRadians(18.0)
        val cosA = kotlin.math.cos(rad).toFloat()
        val sinA = kotlin.math.sin(rad).toFloat()
        fun rot(lx: Float, ly: Float) = (cx + lx * cosA - ly * sinA) to (cy + lx * sinA + ly * cosA)
        val tl = rot(-hw, -hh)
        val tr = rot(hw, -hh)
        val br = rot(hw, hh)
        val bl = rot(-hw, hh)

        val sheetPath = android.graphics.Path().apply {
            moveTo(tl.first, tl.second)
            lineTo(tr.first, tr.second)
            lineTo(br.first, br.second)
            lineTo(bl.first, bl.second)
            close()
        }
        c.drawPath(sheetPath, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(246, 248, 250) })

        // Dense text lines inside rotated sheet
        val txtPaint = Paint().apply { color = Color.rgb(30, 30, 30); strokeWidth = 3f }
        for (i in -5..5) {
            val a = rot(-hw + 22f, i * 24f)
            val b = rot(hw - 22f, i * 24f)
            c.drawLine(a.first, a.second, b.first, b.second, txtPaint)
        }

        val detected = DocumentScanner.detectDocumentQuad(bmp)
        fun assertNear(name: String, ax: Float, ay: Float, exp: Pair<Float, Float>) {
            val dx = kotlin.math.abs(ax - exp.first / (w - 1f))
            val dy = kotlin.math.abs(ay - exp.second / (h - 1f))
            assertTrue(
                "$name mismatch on light beige desk: got ($ax,$ay), expected (${exp.first / (w - 1f)},${exp.second / (h - 1f)})",
                dx <= 0.05f && dy <= 0.05f
            )
        }
        assertNear("TL", detected.topLeftX, detected.topLeftY, tl)
        assertNear("TR", detected.topRightX, detected.topRightY, tr)
        assertNear("BR", detected.bottomRightX, detected.bottomRightY, br)
        assertNear("BL", detected.bottomLeftX, detected.bottomLeftY, bl)

        // Verify convexity & edge translation guards
        assertTrue(DocumentQuad.DEFAULT_INSET.isStrictlyConvex())
        val bowtie = DocumentQuad(0.1f, 0.1f, 0.9f, 0.9f, 0.9f, 0.1f, 0.1f, 0.9f)
        assertTrue("Bowtie self-intersecting quad must be rejected", !bowtie.isStrictlyConvex())
        val shiftedTop = DocumentQuad.DEFAULT_INSET.withEdgeTranslated(0, 0f, 0.05f)
        assertEquals(0.11f, shiftedTop.topLeftY, 0.001f)
        assertEquals(0.11f, shiftedTop.topRightY, 0.001f)
    }

    @Test
    fun scanFiltersRemoveRedStampAndFlattenShadowCleanly() {
        val w = 160
        val h = 120
        val pixels = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                // Left bright paper (240), right shadowed paper (140)
                val paper = if (x < w / 2) 240 else 140
                val isBlackInk = x in 20..40 && y in 40..60
                val isShadowBlackInk = x in 105..125 && y in 40..60
                val isRedStamp = x in 60..90 && y in 40..60
                pixels[y * w + x] = when {
                    isBlackInk || isShadowBlackInk -> Color.rgb(18, 18, 18)
                    isRedStamp -> Color.rgb(225, 30, 30)
                    else -> Color.rgb(paper, paper, paper)
                }
            }
        }

        // 1. REMOVE_RED_STAMP must bleach red stamp near white while keeping black ink dark
        val noRed = DocumentScanner.processPixels(pixels, w, h, ScanFilterMode.REMOVE_RED_STAMP)
        val stampPx = noRed[50 * w + 75] and 0xFF
        val inkPx = noRed[50 * w + 30] and 0xFF
        assertTrue("Red stamp should be suppressed near white (>=200), got $stampPx", stampPx >= 200)
        assertTrue("Black ink should remain dark (<=80), got $inkPx", inkPx <= 80)

        // 2. SHARP_DOCUMENT must lift shadowed paper (140) to crisp bright white (>=220)
        val sharp = DocumentScanner.processPixels(pixels, w, h, ScanFilterMode.SHARP_DOCUMENT)
        val shadowedPaperOut = sharp[20 * w + 130] and 0xFF
        assertTrue("Shadowed paper should be bleached bright (>=220), got $shadowedPaperOut", shadowedPaperOut >= 220)

        // 3. BW_SCAN must produce clean binary black/white values
        val bw = DocumentScanner.processPixels(pixels, w, h, ScanFilterMode.BW_SCAN)
        val bwPaper = bw[20 * w + 130] and 0xFF
        val bwInk = bw[50 * w + 115] and 0xFF
        assertEquals(255, bwPaper)
        assertEquals(18, bwInk)

        // 4. MAGIC_COLOR & GRAYSCALE_CLEAN run cleanly
        val magic = DocumentScanner.processPixels(pixels, w, h, ScanFilterMode.MAGIC_COLOR, 5f, 1.1f)
        val gray = DocumentScanner.processPixels(pixels, w, h, ScanFilterMode.GRAYSCALE_CLEAN)
        assertEquals(w * h, magic.size)
        assertEquals(w * h, gray.size)
    }

    @Test
    fun longScreenshotPreservesFullNativeWidthAndSplitsIntoVerticalTiles() {
        // 1080x4800 scrolling screenshot (5.18 MP) must NOT be shrunk by ImageIO
        assertEquals(1080 to 4800, ImageIO.computeTargetSize(1080, 4800))

        // Vertical tiling produces multiple full-width overlapping tiles
        val tiles = OcrResultProcessor.computeVerticalTiles(1080, 4800)
        assertTrue("Expected >= 3 vertical tiles for 1080x4800, got ${tiles.size}", tiles.size >= 3)
        assertTrue(tiles.all { it.width == 1080 })
        assertEquals(0, tiles.first().top)
        assertEquals(4800, tiles.last().top + tiles.last().height)

        // Deduplication suppresses duplicate box in tile overlap band
        val dupA = RawOcrDetection("订单 #2", 92f, BoxRect(70f, 1420f, 320f, 1460f))
        val dupB = RawOcrDetection("订单 #2", 85f, BoxRect(72f, 1422f, 318f, 1458f))
        val distinct = RawOcrDetection("实付金额", 90f, BoxRect(70f, 1520f, 320f, 1560f))
        val deduped = OcrResultProcessor.deduplicateTileDetections(listOf(dupA, dupB, distinct))
        assertEquals(2, deduped.size)
    }

    @Test
    fun columnAwareLineGroupingSplitsTableCellsAndMixedSizePrices() {
        // Row 1: 3-column table row with wide gaps
        val words = listOf(
            RawOcrDetection("差旅", 90f, BoxRect(120f, 400f, 200f, 440f)),
            RawOcrDetection("交通费", 92f, BoxRect(206f, 400f, 320f, 440f)),
            RawOcrDetection("2026-12-18", 95f, BoxRect(520f, 402f, 700f, 438f)),
            RawOcrDetection("1,280.00", 96f, BoxRect(960f, 400f, 1120f, 440f)),
            // Row 2: Mixed font size price (giant 299 next to small .90)
            RawOcrDetection("299", 94f, BoxRect(160f, 520f, 380f, 640f)),
            RawOcrDetection(".90", 90f, BoxRect(390f, 580f, 460f, 628f))
        )

        val grouped = OcrResultProcessor.groupWordsIntoColumnAwareLines(words)
        assertEquals(5, grouped.size)
        assertEquals("差旅交通费", grouped[0].text)
        assertEquals("2026-12-18", grouped[1].text)
        assertEquals("1,280.00", grouped[2].text)
        assertEquals("299", grouped[3].text)
        assertEquals(".90", grouped[4].text)
    }

    @Test
    fun pdfExportProducesValidPdfMagicBytesAndRotatedBlockRendersCleanly() = runBlocking {
        val bmp = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        val rotatedBlock = EditableTextBlock(
            id = "tilt-1",
            originalText = "满300减50",
            editedText = "满200减80",
            originalBounds = BoxRect(80f, 100f, 300f, 160f),
            bounds = BoxRect(80f, 100f, 300f, 160f),
            confidence = 92f,
            isModified = true,
            eraseMode = EraseMode.SMART_INTERPOLATE,
            backgroundColor = Color.YELLOW,
            edgeColors = EdgeColors(Color.YELLOW, Color.YELLOW, Color.YELLOW, Color.YELLOW, Color.YELLOW),
            textColor = Color.BLACK,
            fontSizePx = 42f,
            rotationDeg = -8.5f
        )

        val rendered = ImageRenderer.renderFullBitmap(bmp, listOf(rotatedBlock))
        val pdfRes = ImageIO.exportForShare(context, rendered, ExportFormat.PDF)
        assertTrue("PDF export failed: ${pdfRes.exceptionOrNull()}", pdfRes.isSuccess)
        val pdfUri = pdfRes.getOrThrow()
        val bytes = context.contentResolver.openInputStream(pdfUri)?.use { it.readBytes() }
        assertTrue("PDF should not be empty", bytes != null && bytes.size > 100)
        val header = String(bytes!!.copyOfRange(0, 5), Charsets.US_ASCII)
        assertEquals("%PDF-", header)
    }
}
