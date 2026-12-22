package com.tesseracteditor.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.tesseracteditor.app.imaging.ColorSampler
import com.tesseracteditor.app.imaging.ImageRenderer
import com.tesseracteditor.app.model.BoxRect
import com.tesseracteditor.app.model.EdgeColors
import com.tesseracteditor.app.model.EditableTextBlock
import com.tesseracteditor.app.model.EraseMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ImageRendererAndroidTest {

    @Test
    fun renderFullBitmapErasesOriginalInkAndDrawsReplacementWithoutMutatingSource() {
        val original = Bitmap.createBitmap(400, 200, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(original)
        canvas.drawColor(Color.WHITE)

        // Draw original dark text stripe in (50, 60) -> (250, 120)
        val inkPaint = Paint().apply { color = Color.BLACK; style = Paint.Style.FILL }
        canvas.drawRect(60f, 80f, 240f, 100f, inkPaint)

        val bounds = BoxRect(50f, 60f, 250f, 120f)
        val sampled = ColorSampler.sampleBitmap(original, bounds)

        // Test 1: Pure erase (editedText = "")
        val eraseBlock = EditableTextBlock(
            id = "erase-1",
            originalText = "Old",
            editedText = "",
            originalBounds = bounds,
            bounds = bounds,
            confidence = 95f,
            isModified = true,
            eraseMode = EraseMode.SMART_INTERPOLATE,
            backgroundColor = sampled.backgroundColor,
            edgeColors = sampled.edgeColors,
            textColor = sampled.textColor,
            fontSizePx = sampled.estimatedFontSizePx
        )

        val erased = ImageRenderer.renderFullBitmap(original, listOf(eraseBlock))
        assertNotSame(original, erased)
        assertFalse(original.isRecycled)

        // Original bitmap must remain untouched (still black at center)
        assertEquals(Color.BLACK, original.getPixel(150, 90))
        // Erased bitmap must have white/near-white background at center where black ink used to be
        assertTrue(
            "Expected black ink to be erased to white, got 0x${Integer.toHexString(erased.getPixel(150, 90))}",
            ColorSampler.isNearColor(erased.getPixel(150, 90), Color.WHITE, tolerance = 8)
        )

        // Test 2: Solid fill with custom yellow background and blue replacement text
        val replacedBlock = eraseBlock.copy(
            editedText = "NEW TEXT",
            eraseMode = EraseMode.SOLID_FILL,
            backgroundColor = Color.YELLOW,
            textColor = Color.BLUE
        )
        val replaced = ImageRenderer.renderFullBitmap(original, listOf(replacedBlock))
        // Border pixel inside patch should be yellow
        assertTrue(ColorSampler.isNearColor(replaced.getPixel(55, 65), Color.YELLOW, tolerance = 10))
        // At least some interior pixels should now have blue ink from the rendered replacement text
        var blueInkPixels = 0
        for (y in 60..120 step 2) {
            for (x in 50..250 step 2) {
                if (ColorSampler.colorDistance(replaced.getPixel(x, y), Color.BLUE) < 90.0) {
                    blueInkPixels++
                }
            }
        }
        assertTrue("Expected rendered blue text pixels inside box, found $blueInkPixels", blueInkPixels > 10)
    }

    @Test
    fun movingBlockErasesOriginalLocationAndDrawsAtNewLocation() {
        val original = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888)
        val c = Canvas(original)
        c.drawColor(Color.WHITE)
        c.drawRect(40f, 40f, 140f, 80f, Paint().apply { color = Color.RED })

        val oldBounds = BoxRect(35f, 35f, 145f, 85f)
        val newBounds = BoxRect(200f, 180f, 350f, 230f)
        val white = Color.WHITE
        val block = EditableTextBlock(
            id = "moved",
            originalText = "A",
            editedText = "MOVED",
            originalBounds = oldBounds,
            bounds = newBounds,
            confidence = 90f,
            isModified = true,
            eraseMode = EraseMode.SOLID_FILL,
            backgroundColor = white,
            edgeColors = EdgeColors(white, white, white, white, white),
            textColor = Color.BLACK,
            fontSizePx = 36f
        )

        val out = ImageRenderer.renderFullBitmap(original, listOf(block))
        // Old location erased to white
        assertTrue(ColorSampler.isNearColor(out.getPixel(90, 60), Color.WHITE, tolerance = 5))
        // New location has dark ink pixels
        var darkPixels = 0
        for (y in 180..230 step 2) {
            for (x in 200..350 step 2) {
                if (ColorSampler.colorDistance(out.getPixel(x, y), Color.BLACK) < 120.0) {
                    darkPixels++
                }
            }
        }
        assertTrue("Expected drawn text at moved bounds, found $darkPixels dark pixels", darkPixels > 10)
    }

    @Test
    fun degenerateZeroSizeBoundsDoesNotCrashSmartInterpolate() {
        val original = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        val zero = BoxRect(50f, 50f, 50f, 50f)
        val white = Color.WHITE
        val block = EditableTextBlock(
            id = "zero",
            originalText = "",
            editedText = "hi",
            originalBounds = zero,
            bounds = zero,
            confidence = 90f,
            isModified = true,
            eraseMode = EraseMode.SMART_INTERPOLATE,
            backgroundColor = white,
            edgeColors = EdgeColors(white, white, white, white, white),
            textColor = Color.BLACK,
            fontSizePx = 14f
        )
        val rendered = ImageRenderer.renderFullBitmap(original, listOf(block))
        assertEquals(100, rendered.width)
    }
}
