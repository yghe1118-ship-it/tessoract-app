package com.tesseracteditor.app

import com.tesseracteditor.app.imaging.ColorSampler
import com.tesseracteditor.app.model.BoxRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ColorSamplerTest {

    @Test
    fun samplesWhiteBackgroundAndRedInkAccurately() {
        val w = 200
        val h = 100
        val white = 0xFFFFFFFF.toInt()
        val redInk = 0xFFDC2626.toInt()
        val box = BoxRect(40f, 30f, 160f, 70f)

        val sampled = ColorSampler.sample(w, h, box) { x, y ->
            // Simulate red text strokes inside the center strip of the box
            val inStroke = x in 50..150 && y in 44..56 && (x % 3 != 0)
            if (inStroke) redInk else white
        }

        assertEquals(white, sampled.backgroundColor)
        assertEquals(white, sampled.edgeColors.top)
        assertEquals(white, sampled.edgeColors.bottom)
        assertTrue(
            "Expected red ink sampled, got 0x${Integer.toHexString(sampled.textColor)}",
            ColorSampler.isNearColor(sampled.textColor, redInk, tolerance = 5)
        )
    }

    @Test
    fun samplesDarkBannerBackgroundAndWhiteTextAccurately() {
        val w = 200
        val h = 100
        val navy = 0xFF0F172A.toInt()
        val whiteInk = 0xFFF8FAFC.toInt()
        val box = BoxRect(30f, 25f, 170f, 75f)

        val sampled = ColorSampler.sample(w, h, box) { x, y ->
            val inStroke = x in 45..155 && y in 42..58 && (x % 2 == 0)
            if (inStroke) whiteInk else navy
        }

        assertEquals(navy, sampled.backgroundColor)
        assertTrue(
            "Expected light ink on dark background, got 0x${Integer.toHexString(sampled.textColor)}",
            ColorSampler.isNearColor(sampled.textColor, whiteInk, tolerance = 5)
        )
    }

    @Test
    fun samplesDistinctTopAndBottomGradientEdges() {
        val w = 120
        val h = 120
        val topBlue = 0xFF1E3A8A.toInt()
        val bottomSky = 0xFF38BDF8.toInt()
        val box = BoxRect(20f, 40f, 100f, 80f)

        val sampled = ColorSampler.sample(w, h, box) { _, y ->
            if (y < 60) topBlue else bottomSky
        }

        assertEquals(topBlue, sampled.edgeColors.top)
        assertEquals(bottomSky, sampled.edgeColors.bottom)
    }

    @Test
    fun fallsBackToHighContrastWhenRegionIsUniform() {
        val darkBg = 0xFF111111.toInt()
        val sampled = ColorSampler.sample(100, 100, BoxRect(20f, 20f, 80f, 60f)) { _, _ -> darkBg }
        assertEquals(darkBg, sampled.backgroundColor)
        assertTrue(ColorSampler.colorDistance(sampled.textColor, darkBg) > 200.0)
    }
}
