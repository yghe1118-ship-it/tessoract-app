package com.tesseracteditor.app

import com.tesseracteditor.app.model.BoxRect
import com.tesseracteditor.app.ocr.OcrResultProcessor
import com.tesseracteditor.app.ocr.RawOcrDetection
import org.junit.Assert.assertEquals
import org.junit.Test

class OcrResultProcessorTest {

    @Test
    fun cleanTextRemovesSpuriousCjkSpacesButPreservesEnglishSpaces() {
        assertEquals("你好世界", OcrResultProcessor.cleanText("你 好 世 界"))
        assertEquals("活动通知：2026年12月", OcrResultProcessor.cleanText("活 动 通 知 ： 2026 年 12 月"))
        assertEquals("Hello World OCR", OcrResultProcessor.cleanText("  Hello   World   OCR  "))
        assertEquals("中文混合 Hello World 测试", OcrResultProcessor.cleanText("中 文 混 合 Hello World 测 试"))
    }

    @Test
    fun processDetectionsScalesAndFiltersNoise() {
        val raw = listOf(
            RawOcrDetection("你 好", 88f, BoxRect(10f, 20f, 110f, 50f)),
            RawOcrDetection("   ", 90f, BoxRect(10f, 60f, 100f, 80f)), // blank -> filtered
            RawOcrDetection("x", 5f, BoxRect(10f, 90f, 20f, 100f)),     // tiny low conf -> filtered
            RawOcrDetection("Huge Noise", 70f, BoxRect(0f, 0f, 495f, 495f)) // >85% area -> filtered
        )

        val processed = OcrResultProcessor.processDetections(
            rawDetections = raw,
            scaleXToOriginal = 2f,
            scaleYToOriginal = 2f,
            originalWidth = 1000,
            originalHeight = 1000
        )

        assertEquals(1, processed.size)
        assertEquals("你好", processed[0].text)
        assertEquals(BoxRect(20f, 40f, 220f, 100f), processed[0].bounds)
    }

    @Test
    fun computeOcrTargetSizeUpscalesSmallScreenshotsAndDownscalesHugePhotos() {
        // Small 720x320 mobile screenshot -> upscaled 2x to 1440x640 for crisp CJK/symbol OCR
        assertEquals(1440 to 640, com.tesseracteditor.app.ocr.OcrEngine.computeOcrTargetSize(720, 320))
        // Mid-size 1800x1200 -> kept as-is
        assertEquals(1800 to 1200, com.tesseracteditor.app.ocr.OcrEngine.computeOcrTargetSize(1800, 1200))
        // Huge 4400x2200 camera photo -> downscaled to 2200x1100
        assertEquals(2200 to 1100, com.tesseracteditor.app.ocr.OcrEngine.computeOcrTargetSize(4400, 2200))
    }
}
