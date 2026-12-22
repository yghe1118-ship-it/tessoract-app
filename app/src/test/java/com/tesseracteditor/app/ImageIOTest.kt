package com.tesseracteditor.app

import com.tesseracteditor.app.imaging.ImageIO
import org.junit.Assert.assertEquals
import org.junit.Test

class ImageIOTest {

    @Test
    fun computeTargetSizeKeepsSmallImagesUnchanged() {
        assertEquals(1080 to 1920, ImageIO.computeTargetSize(1080, 1920, maxEdge = 3200))
    }

    @Test
    fun computeTargetSizeScalesDownLargeImagesProportionally() {
        val (w, h) = ImageIO.computeTargetSize(6400, 4800, maxEdge = 3200)
        assertEquals(3200, w)
        assertEquals(2400, h)
    }

    @Test
    fun computeInSampleSizeReturnsPowerOfTwoWithinMaxEdge() {
        assertEquals(1, ImageIO.computeInSampleSize(2000, 1500, maxEdge = 3200))
        assertEquals(2, ImageIO.computeInSampleSize(4000, 3000, maxEdge = 3200))
        assertEquals(4, ImageIO.computeInSampleSize(8000, 6000, maxEdge = 3200))
    }
}
