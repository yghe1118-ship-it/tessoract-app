package com.tesseracteditor.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import androidx.test.core.app.ApplicationProvider
import com.tesseracteditor.app.imaging.ColorSampler
import com.tesseracteditor.app.imaging.FontManager
import com.tesseracteditor.app.imaging.ImageIO
import com.tesseracteditor.app.imaging.ImageRenderer
import com.tesseracteditor.app.model.BoxRect
import com.tesseracteditor.app.model.EditableTextBlock
import com.tesseracteditor.app.model.EraseMode
import com.tesseracteditor.app.model.FontFamilyStyle
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TypographyMatchingAndroidTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        FakeGalleryContentProvider.reset()
        Robolectric.buildContentProvider(FakeGalleryContentProvider::class.java)
            .create(FakeGalleryContentProvider.AUTHORITY)
        FontManager.fontsDir(context).deleteRecursively()
    }

    @Test
    fun calibrateTypographySolvesExactFontSizeFromTightInkBounds() {
        val trueSize = 64f
        val text = "HELLO 2026"
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = trueSize
            typeface = Typeface.SANS_SERIF
        }
        val tightRect = Rect()
        paint.getTextBounds(text, 0, text.length, tightRect)
        val measuredWidth = paint.measureText(text)
        val box = BoxRect(40f, 50f, 40f + measuredWidth, 50f + tightRect.height())

        val calibrated = ImageRenderer.calibrateTypographyToBox(
            sampleText = text,
            targetBox = box,
            family = FontFamilyStyle.SANS_SERIF,
            customFontPath = null,
            weight = 400,
            isItalic = false
        )

        val relativeError = abs(calibrated.exactFontSizePx - trueSize) / trueSize
        assertTrue(
            "Expected calibrated size near $trueSize, got ${calibrated.exactFontSizePx} (err=${relativeError * 100}%)",
            relativeError < 0.08f
        )
        assertTrue(
            "Expected natural textScaleX near 1.0, got ${calibrated.textScaleX}",
            abs(calibrated.textScaleX - 1.0f) < 0.06f
        )
    }

    @Test
    fun colorSamplerDistinguishesBoldFromLightAndSerifFromSans() {
        // 1. Weight classifier monotonicity
        assertTrue(ColorSampler.estimateWeightFromStroke(0.055f, 0.14f) <= 300)
        assertEquals(400, ColorSampler.estimateWeightFromStroke(0.090f, 0.20f))
        assertTrue(ColorSampler.estimateWeightFromStroke(0.180f, 0.34f) >= 700)
        assertEquals(900, ColorSampler.estimateWeightFromStroke(0.260f, 0.45f))

        // 2. Serif anisotropy: vertical stems (8px wide) much thicker than horizontal bars (3px tall)
        val w = 240
        val h = 100
        val box = BoxRect(20f, 20f, 220f, 80f)
        val serifSampled = ColorSampler.sample(w, h, box) { x, y ->
            val inBox = x in 24..216 && y in 24..76
            val verticalStem = inBox && ((x - 24) % 24) in 0..7
            val thinHorizBar = inBox && ((y - 24) % 24) in 0..2
            if (verticalStem || thinHorizBar) Color.BLACK else Color.WHITE
        }
        assertEquals(FontFamilyStyle.SERIF, serifSampled.estimatedFontFamily)

        // 3. Sans uniformity: equal horizontal & vertical strokes (5px each)
        val sansSampled = ColorSampler.sample(w, h, box) { x, y ->
            val inBox = x in 24..216 && y in 24..76
            val verticalStem = inBox && ((x - 24) % 24) in 0..4
            val equalHorizBar = inBox && ((y - 24) % 24) in 0..4
            if (verticalStem || equalHorizBar) Color.BLACK else Color.WHITE
        }
        assertEquals(FontFamilyStyle.SANS_SERIF, sansSampled.estimatedFontFamily)
    }

    @Test
    fun computeHighFrequencyNoiseStdSeparatesCleanGradientFromGrainyPhoto() {
        val smoothGradient = (0..30).map { i ->
            val v = 180 + i
            (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        val noisyStrip = (0..30).map { i ->
            val v = if (i % 2 == 0) 215 else 195
            (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }

        val smoothStd = ColorSampler.computeHighFrequencyNoiseStd(smoothGradient)
        val noisyStd = ColorSampler.computeHighFrequencyNoiseStd(noisyStrip)

        assertTrue("Smooth gradient should have near-zero noise, got $smoothStd", smoothStd < 1.5f)
        assertTrue("Grainy strip should have measurable noise, got $noisyStd", noisyStd > 6.0f)
    }

    @Test
    fun renderCropPreviewProducesLocalPaddedPreviewWithoutMutatingOriginal() {
        val sample = ImageIO.generateSampleBitmap()
        val box = BoxRect(110f, 780f, 650f, 845f)
        val sampled = ColorSampler.sampleBitmap(sample, box)
        val block = EditableTextBlock(
            id = "crop-test",
            originalText = "价格优惠：原价 299 元",
            editedText = "价格优惠：特价 99 元",
            originalBounds = box,
            bounds = box,
            confidence = 95f,
            isModified = true,
            eraseMode = EraseMode.SMART_INTERPOLATE,
            backgroundColor = sampled.backgroundColor,
            edgeColors = sampled.edgeColors,
            backgroundNoiseStd = 5.0f, // also exercises grain matching pass
            textColor = sampled.textColor,
            fontSizePx = sampled.estimatedFontSizePx,
            fontFamily = FontFamilyStyle.SERIF,
            fontWeight = 700,
            letterSpacingEm = 0.04f,
            textScaleX = 0.95f,
            textSoftnessPx = 0.45f,
            textOpacity = 0.96f
        )

        val preview = ImageRenderer.renderCropPreview(sample, block)
        assertFalse(sample.isRecycled)
        assertTrue("Crop should be smaller than full image", preview.width < sample.width && preview.height < sample.height)
        assertTrue("Crop should include context padding larger than box", preview.width > box.width && preview.height > box.height)
    }

    @Test
    fun customFontImportRejectsInvalidExtensionAndValidatesRealTtf() = runBlocking {
        // Reject unsupported file extension
        val txtFile = File(context.cacheDir, "fake.txt").apply { writeText("not a font") }
        val txtUri = FakeGalleryContentProvider.registerFile("fake.txt", txtFile)
        val badRes = FontManager.importFontFromUri(context, txtUri)
        assertTrue(badRes.isFailure)

        // Import a real system TTF if present on the test machine
        val systemTtf = File("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf")
        if (systemTtf.exists()) {
            val ttfUri = FakeGalleryContentProvider.registerFile("DejaVuSans.ttf", systemTtf)
            val goodRes = FontManager.importFontFromUri(context, ttfUri)
            assertTrue("Valid TTF import failed: ${goodRes.exceptionOrNull()}", goodRes.isSuccess)
            val info = goodRes.getOrThrow()
            assertEquals("DejaVuSans", info.name)
            assertTrue(FontManager.listCustomFonts(context).any { it.filePath == info.filePath })
            assertNotNull(FontManager.resolveTypeface(FontFamilyStyle.SANS_SERIF, info.filePath, 600, false))
            assertTrue(FontManager.deleteCustomFont(info.filePath))
            assertTrue(FontManager.listCustomFonts(context).isEmpty())
        }
    }
}
