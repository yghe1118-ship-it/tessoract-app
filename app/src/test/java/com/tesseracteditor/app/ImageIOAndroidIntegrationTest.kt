package com.tesseracteditor.app

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import com.tesseracteditor.app.imaging.ExportFormat
import com.tesseracteditor.app.imaging.ImageIO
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicInteger

/**
 * Simulates real Android Gallery / Photo Picker content:// providers, including strict one-shot streams.
 */
class FakeGalleryContentProvider : ContentProvider() {

    companion object {
        const val AUTHORITY = "com.tesseracteditor.test.gallery"
        val files = mutableMapOf<String, File>()
        val oneShotPaths = mutableSetOf<String>()
        val openCounts = mutableMapOf<String, AtomicInteger>()

        fun reset() {
            files.clear()
            oneShotPaths.clear()
            openCounts.clear()
        }

        fun registerFile(name: String, file: File, oneShot: Boolean = false): Uri {
            files[name] = file
            openCounts[name] = AtomicInteger(0)
            if (oneShot) oneShotPaths.add(name)
            return Uri.parse("content://$AUTHORITY/$name")
        }
    }

    override fun onCreate(): Boolean = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val name = uri.lastPathSegment ?: throw FileNotFoundException("Missing segment")
        val count = openCounts[name]?.incrementAndGet() ?: 1
        if (oneShotPaths.contains(name) && count > 1) {
            throw FileNotFoundException("One-shot URI cannot be opened twice: $uri")
        }
        val file = files[name] ?: throw FileNotFoundException("No test file for $uri")
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String = "image/*"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ImageIOAndroidIntegrationTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        runCatching {
            val cacheField = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache")
            cacheField.isAccessible = true
            (cacheField.get(null) as? MutableMap<*, *>)?.clear()
        }
        FakeGalleryContentProvider.reset()
        Robolectric.buildContentProvider(FakeGalleryContentProvider::class.java)
            .create(FakeGalleryContentProvider.AUTHORITY)
    }

    private fun writeTestBitmapFile(
        name: String,
        width: Int,
        height: Int,
        format: Bitmap.CompressFormat,
        color: Int = Color.BLUE
    ): File {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(color)
        val file = File(context.cacheDir, name)
        FileOutputStream(file).use { out ->
            assertTrue(bmp.compress(format, 95, out))
        }
        bmp.recycle()
        return file
    }

    @Test
    fun loadsPngFromGalleryContentUriSuccessfully_Api34() = runBlocking {
        val file = writeTestBitmapFile("sample.png", 640, 480, Bitmap.CompressFormat.PNG, Color.GREEN)
        val uri = FakeGalleryContentProvider.registerFile("sample.png", file, oneShot = true)

        val result = ImageIO.loadBitmapFromUri(context, uri)
        assertTrue("Expected success but got: ${result.exceptionOrNull()}", result.isSuccess)
        val bmp = result.getOrThrow()
        assertEquals(640, bmp.width)
        assertEquals(480, bmp.height)
        assertEquals(Bitmap.Config.ARGB_8888, bmp.config)
        assertEquals(Color.GREEN, bmp.getPixel(100, 100))
        assertEquals(1, FakeGalleryContentProvider.openCounts["sample.png"]?.get())
    }

    @Test
    @Config(sdk = [27])
    fun loadsPngFromOneShotGalleryContentUri_Api27FallbackPath() = runBlocking {
        val file = writeTestBitmapFile("oneshot.png", 800, 600, Bitmap.CompressFormat.PNG, Color.RED)
        val uri = FakeGalleryContentProvider.registerFile("oneshot.png", file, oneShot = true)

        val result = ImageIO.loadBitmapFromUri(context, uri)
        assertTrue("One-shot fallback path failed: ${result.exceptionOrNull()}", result.isSuccess)
        val bmp = result.getOrThrow()
        assertEquals(800, bmp.width)
        assertEquals(600, bmp.height)
        assertEquals(Bitmap.Config.ARGB_8888, bmp.config)
        assertEquals(1, FakeGalleryContentProvider.openCounts["oneshot.png"]?.get())
    }

    @Test
    @Config(sdk = [27])
    fun appliesExifRotation90OnLegacyDecodePath() = runBlocking {
        val file = writeTestBitmapFile("rotated.jpg", 400, 200, Bitmap.CompressFormat.JPEG, Color.CYAN)
        val exif = ExifInterface(file.absolutePath)
        exif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
        exif.saveAttributes()

        val uri = FakeGalleryContentProvider.registerFile("rotated.jpg", file, oneShot = true)
        val result = ImageIO.loadBitmapFromUri(context, uri)
        assertTrue("Rotated JPEG load failed: ${result.exceptionOrNull()}", result.isSuccess)
        val bmp = result.getOrThrow()
        // 400x200 rotated 90 degrees becomes 200x400
        assertEquals(200, bmp.width)
        assertEquals(400, bmp.height)
    }

    @Test
    @Config(sdk = [27])
    fun downscalesOversizedImageWithinMaxEdge() = runBlocking {
        // 4800x3600 (17.28 MP) exceeds 12 MP budget and should downscale cleanly
        val file = writeTestBitmapFile("huge.png", 4800, 3600, Bitmap.CompressFormat.PNG, Color.YELLOW)
        val uri = FakeGalleryContentProvider.registerFile("huge.png", file)

        val result = ImageIO.loadBitmapFromUri(context, uri)
        assertTrue("Huge image load failed: ${result.exceptionOrNull()}", result.isSuccess)
        val bmp = result.getOrThrow()
        val totalPixels = bmp.width.toLong() * bmp.height.toLong()
        assertTrue("Expected total pixels <= 12MP, got $totalPixels", totalPixels <= 12_000_000L)
    }

    @Test
    fun failsGracefullyOnCorruptedImageBytes() = runBlocking {
        val badFile = File(context.cacheDir, "corrupted.jpg").apply {
            writeText("definitely not a valid jpeg binary")
        }
        val uri = FakeGalleryContentProvider.registerFile("corrupted.jpg", badFile)

        val result = ImageIO.loadBitmapFromUri(context, uri)
        assertTrue("Expected failure on corrupted image", result.isFailure)
    }

    @Test
    fun failsGracefullyOnEmptyFileAndMissingUri() = runBlocking {
        val emptyFile = File(context.cacheDir, "empty.png").apply { writeBytes(ByteArray(0)) }
        val emptyUri = FakeGalleryContentProvider.registerFile("empty.png", emptyFile)
        assertTrue(ImageIO.loadBitmapFromUri(context, emptyUri).isFailure)

        val missingUri = Uri.parse("content://${FakeGalleryContentProvider.AUTHORITY}/does_not_exist.png")
        assertTrue(ImageIO.loadBitmapFromUri(context, missingUri).isFailure)
    }

    @Test
    fun generateSampleBitmapProducesValidBilingualPoster() {
        val sample = ImageIO.generateSampleBitmap()
        assertEquals(1080, sample.width)
        assertEquals(1440, sample.height)
        assertEquals(Bitmap.Config.ARGB_8888, sample.config)
        assertFalse(sample.isRecycled)
    }

    @Test
    fun createCameraCaptureUriAndExportForShareReturnValidFileProviderUris() = runBlocking {
        val cameraUri = ImageIO.createCameraCaptureUri(context)
        assertEquals("content", cameraUri.scheme)
        assertTrue(cameraUri.toString().contains("fileprovider"))

        val bmp = Bitmap.createBitmap(200, 120, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.MAGENTA) }
        val sharePng = ImageIO.exportForShare(context, bmp, ExportFormat.PNG)
        assertTrue("PNG export failed: ${sharePng.exceptionOrNull()}", sharePng.isSuccess)
        val shareUri = sharePng.getOrThrow()
        assertEquals("content", shareUri.scheme)

        // Verify exported PNG can be opened back through ContentResolver and decoded cleanly
        val bytes = context.contentResolver.openInputStream(shareUri)?.use { it.readBytes() }
        assertNotNull(bytes)
        assertTrue(bytes!!.isNotEmpty())
        val roundTrip = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        assertNotNull(roundTrip)
        assertEquals(200, roundTrip.width)
        assertEquals(120, roundTrip.height)
    }

    @Test
    @Config(sdk = [28])
    fun saveToGalleryWritesValidFileOnApi28() = runBlocking {
        val bmp = Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.DKGRAY) }
        val result = ImageIO.saveToGallery(context, bmp, ExportFormat.JPEG)
        assertTrue("Save failed on API 28: ${result.exceptionOrNull()}", result.isSuccess)
        val msg = result.getOrThrow()
        assertTrue(msg.contains("TesseractEdit_") && msg.endsWith(".jpg"))
    }
}
