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
