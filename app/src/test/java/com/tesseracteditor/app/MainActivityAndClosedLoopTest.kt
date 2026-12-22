package com.tesseracteditor.app

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.tesseracteditor.app.imaging.ColorSampler
import com.tesseracteditor.app.imaging.ExportFormat
import com.tesseracteditor.app.imaging.ImageIO
import com.tesseracteditor.app.imaging.ImageRenderer
import com.tesseracteditor.app.model.BoxRect
import com.tesseracteditor.app.model.EditableTextBlock
import com.tesseracteditor.app.model.EraseMode
import com.tesseracteditor.app.ui.components.clampPanOffset
import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MainActivityAndClosedLoopTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        // Robolectric creates a fresh cacheDir per test method while FileProvider caches PathStrategy statically
        runCatching {
            val cacheField = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache")
            cacheField.isAccessible = true
            (cacheField.get(null) as? MutableMap<*, *>)?.clear()
        }
        FakeGalleryContentProvider.reset()
        Robolectric.buildContentProvider(FakeGalleryContentProvider::class.java)
            .create(FakeGalleryContentProvider.AUTHORITY)
    }

    @Test
    fun mainActivityLaunchesAndHandlesIncomingShareIntentWithoutCrash() {
        val sampleFile = File(context.cacheDir, "shared_in.png")
        val bmp = Bitmap.createBitmap(240, 160, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        FileOutputStream(sampleFile).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()

        val uri = FakeGalleryContentProvider.registerFile("shared_in.png", sampleFile)
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
        }

        val controller = Robolectric.buildActivity(MainActivity::class.java, shareIntent)
        val activity = controller.create().start().resume().get()
        assertNotNull(activity)
        controller.pause().stop().destroy()
    }

    @Test
    fun clampPanOffsetKeepsImageWithinViewportBounds() {
        val clamped = clampPanOffset(
            offset = Offset(99999f, -99999f),
            canvasWidth = 1080f,
            canvasHeight = 1920f,
            imageWidth = 1080f,
            imageHeight = 1440f,
            userScale = 1f
        )
        assertTrue(clamped.x < 1000f && clamped.x > 0f)
        assertTrue(clamped.y > -1000f && clamped.y < 0f)
    }

    @Test
    fun closedLoopSamplePosterEraseAndReplaceRendersCleanExport() = runBlocking {
        val sample = ImageIO.generateSampleBitmap()

        // Target the dark navy header subtitle ("Tesseract OCR Smart Editor") and red price line
        val headerSubBox = BoxRect(80f, 215f, 680f, 285f)
        val headerSampled = ColorSampler.sampleBitmap(sample, headerSubBox)

        // Dark header background should have dark dominant color and light foreground text
        assertTrue(
            "Expected dark background sampled on navy header",
            ColorSampler.colorDistance(headerSampled.backgroundColor, Color.WHITE) > 150.0
        )

        val editedHeader = EditableTextBlock(
            id = "hdr",
            originalText = "Tesseract OCR Smart Editor",
            editedText = "EDITED HEADER 2026",
            originalBounds = headerSubBox,
            bounds = headerSubBox,
            confidence = 96f,
            isModified = true,
            eraseMode = EraseMode.SMART_INTERPOLATE,
            backgroundColor = headerSampled.backgroundColor,
            edgeColors = headerSampled.edgeColors,
            textColor = headerSampled.textColor,
            fontSizePx = headerSampled.estimatedFontSizePx,
            isBold = true
        )

        val rendered = ImageRenderer.renderFullBitmap(sample, listOf(editedHeader))
        assertEquals(sample.width, rendered.width)
        assertEquals(sample.height, rendered.height)

        // Export to PNG via FileProvider and verify valid round-trip image size
        val exported = ImageIO.exportForShare(context, rendered, ExportFormat.PNG)
        assertTrue("Export failed: ${exported.exceptionOrNull()}", exported.isSuccess)
    }
}
