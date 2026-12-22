package com.tesseracteditor.app.imaging

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

enum class ExportFormat(val label: String, val extension: String, val mimeType: String) {
    PNG("PNG 无损", "png", "image/png"),
    JPEG("JPEG 高清", "jpg", "image/jpeg")
}

object ImageIO {

    private const val MAX_IMAGE_EDGE = 3200

    internal fun computeTargetSize(rawWidth: Int, rawHeight: Int, maxEdge: Int = MAX_IMAGE_EDGE): Pair<Int, Int> {
        if (rawWidth <= 0 || rawHeight <= 0) return 0 to 0
        val longest = max(rawWidth, rawHeight)
        if (longest <= maxEdge) return rawWidth to rawHeight
        val ratio = maxEdge.toFloat() / longest.toFloat()
        return max(1, (rawWidth * ratio).roundToInt()) to max(1, (rawHeight * ratio).roundToInt())
    }

    internal fun computeInSampleSize(rawWidth: Int, rawHeight: Int, maxEdge: Int = MAX_IMAGE_EDGE): Int {
        var sampleSize = 1
        while (max(rawWidth / sampleSize, rawHeight / sampleSize) > maxEdge) {
            sampleSize *= 2
        }
        return sampleSize
    }

    suspend fun loadBitmapFromUri(context: Context, uri: Uri): Result<Bitmap> =
        withContext(Dispatchers.IO) {
            try {
                // Single-pass copy to app cache guarantees strict one-shot content:// providers
                // (Photo Picker, cloud galleries, OEM ROMs) are never opened twice.
                val tempFile = copyUriToTempFile(context, uri)
                    ?: return@withContext Result.failure(IllegalArgumentException("无法读取图片文件"))

                try {
                    // Path 1: Android 9+ ImageDecoder on local file (handles HEIC/WebP, EXIF rotation natively)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        val decoded = runCatching { decodeFileWithImageDecoder(tempFile) }.getOrNull()
                        if (decoded != null) {
                            return@withContext Result.success(ensureSoftwareArgb8888(decoded))
                        }
                    }

                    // Path 2: BitmapFactory + ExifInterface fallback (API 24-27 or non-standard formats)
                    val boundsOptions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    // Note: decodeFile with inJustDecodeBounds = true always returns null by design!
                    BitmapFactory.decodeFile(tempFile.absolutePath, boundsOptions)

                    val rawW = boundsOptions.outWidth
                    val rawH = boundsOptions.outHeight
                    if (rawW <= 0 || rawH <= 0) {
                        return@withContext Result.failure(IllegalArgumentException("无效的图片格式"))
                    }

                    val decodeOptions = BitmapFactory.Options().apply {
                        inSampleSize = computeInSampleSize(rawW, rawH)
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                    val decoded = BitmapFactory.decodeFile(tempFile.absolutePath, decodeOptions)
                        ?: return@withContext Result.failure(IllegalStateException("图片解码失败"))

                    val rotationDegrees = readExifRotationFromFile(tempFile)
                    val oriented = if (rotationDegrees != 0) {
                        val matrix = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
                        val rotated = Bitmap.createBitmap(
                            decoded, 0, 0, decoded.width, decoded.height, matrix, true
                        )
                        if (rotated != decoded) decoded.recycle()
                        rotated
                    } else {
                        decoded
                    }

                    Result.success(ensureSoftwareArgb8888(oriented))
                } finally {
                    tempFile.delete()
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    private fun decodeFileWithImageDecoder(file: File): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        val source = ImageDecoder.createSource(file)
        return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.isMutableRequired = true
            val size = info.size
            val (targetW, targetH) = computeTargetSize(size.width, size.height)
            if (targetW > 0 && targetH > 0 && (targetW != size.width || targetH != size.height)) {
                decoder.setTargetSize(targetW, targetH)
            }
        }
    }

    private fun copyUriToTempFile(context: Context, uri: Uri): File? {
        val dir = File(context.cacheDir, "imports").apply { mkdirs() }
        val tempFile = File.createTempFile("import_", ".img", dir)

        // Attempt 1: standard ContentResolver.openInputStream
        val copiedViaStream = runCatching {
            val stream = context.contentResolver.openInputStream(uri) ?: return@runCatching false
            stream.use { input ->
                FileOutputStream(tempFile).use { output ->
                    input.copyTo(output, bufferSize = 32 * 1024)
                }
            }
            tempFile.length() > 0L
        }.getOrDefault(false)

        if (copiedViaStream) return tempFile

        // Attempt 2: fallback to openFileDescriptor for OEM gallery providers that reject openInputStream
        val copiedViaPfd = runCatching {
            val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return@runCatching false
            pfd.use { descriptor ->
                java.io.FileInputStream(descriptor.fileDescriptor).use { input ->
                    FileOutputStream(tempFile).use { output ->
                        input.copyTo(output, bufferSize = 32 * 1024)
                    }
                }
            }
            tempFile.length() > 0L
        }.getOrDefault(false)

        if (copiedViaPfd) return tempFile

        tempFile.delete()
        return null
    }

    private fun ensureSoftwareArgb8888(bitmap: Bitmap): Bitmap {
        val isHardware = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            bitmap.config == Bitmap.Config.HARDWARE
        if (!isHardware && bitmap.config == Bitmap.Config.ARGB_8888) {
            return bitmap
        }
        val converted = bitmap.copy(Bitmap.Config.ARGB_8888, true)
        if (converted != null && converted != bitmap) {
            bitmap.recycle()
            return converted
        }
        return bitmap
    }

    private fun readExifRotationFromFile(file: File): Int {
        return try {
            val exif = ExifInterface(file.absolutePath)
            when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        } catch (_: Exception) {
            0
        }
    }

    fun createCameraCaptureUri(context: Context): Uri {
        val dir = File(context.cacheDir, "captures").apply { mkdirs() }
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val file = File(dir, "capture_$timestamp.jpg")
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

    suspend fun saveToGallery(
        context: Context,
        bitmap: Bitmap,
        format: ExportFormat = ExportFormat.PNG
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val fileName = "TesseractEdit_$timestamp.${format.extension}"
            val compressFormat = when (format) {
                ExportFormat.PNG -> Bitmap.CompressFormat.PNG
                ExportFormat.JPEG -> Bitmap.CompressFormat.JPEG
            }
            val quality = if (format == ExportFormat.PNG) 100 else 95

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, format.mimeType)
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/TesseractEditor")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return@withContext Result.failure(IllegalStateException("无法创建相册文件"))

                try {
                    val outStream = resolver.openOutputStream(uri)
                        ?: throw IllegalStateException("无法写入图片数据")
                    outStream.use { out ->
                        if (!bitmap.compress(compressFormat, quality, out)) {
                            throw IllegalStateException("图片编码压缩失败")
                        }
                    }
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                } catch (e: Exception) {
                    runCatching { resolver.delete(uri, null, null) }
                    throw e
                }
                Result.success("已保存至相册/TesseractEditor/$fileName")
            } else {
                @Suppress("DEPRECATION")
                val picturesDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                    "TesseractEditor"
                ).apply { mkdirs() }
                val outFile = File(picturesDir, fileName)
                FileOutputStream(outFile).use { out ->
                    if (!bitmap.compress(compressFormat, quality, out)) {
                        throw IllegalStateException("图片编码压缩失败")
                    }
                }
                android.media.MediaScannerConnection.scanFile(
                    context,
                    arrayOf(outFile.absolutePath),
                    arrayOf(format.mimeType),
                    null
                )
                Result.success("已保存至 ${outFile.absolutePath}")
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun exportForShare(
        context: Context,
        bitmap: Bitmap,
        format: ExportFormat = ExportFormat.PNG
    ): Result<Uri> = withContext(Dispatchers.IO) {
        try {
            val dir = File(context.cacheDir, "exports").apply { mkdirs() }
            val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val file = File(dir, "share_$timestamp.${format.extension}")
            val compressFormat = when (format) {
                ExportFormat.PNG -> Bitmap.CompressFormat.PNG
                ExportFormat.JPEG -> Bitmap.CompressFormat.JPEG
            }
            FileOutputStream(file).use { out ->
                bitmap.compress(compressFormat, 95, out)
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            Result.success(uri)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Generates a clean bilingual sample poster image so users can immediately test OCR
     * and in-place text replacement on both light and dark/gradient backgrounds.
     */
    fun generateSampleBitmap(): Bitmap {
        val width = 1080
        val height = 1440
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        // Soft warm paper background
        val bgPaint = Paint().apply {
            shader = LinearGradient(
                0f, 0f, 0f, height.toFloat(),
                Color.parseColor("#F8FAFC"),
                Color.parseColor("#E2E8F0"),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        // Dark navy hero banner
        val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, width.toFloat(), 380f,
                Color.parseColor("#0F172A"),
                Color.parseColor("#1E3A8A"),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, width.toFloat(), 390f, headerPaint)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 72f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        canvas.drawText("活动通知公告", 88f, 175f, titlePaint)

        val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#93C5FD")
            textSize = 42f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        canvas.drawText("Tesseract OCR Smart Editor", 88f, 265f, subtitlePaint)

        // Main white card
        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            setShadowLayer(18f, 0f, 8f, Color.argb(30, 15, 23, 42))
        }
        val cardRect = RectF(64f, 450f, width - 64f, 1260f)
        canvas.drawRoundRect(cardRect, 28f, 28f, cardPaint)

        val bodyHeading = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0F172A")
            textSize = 52f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        canvas.drawText("时间：2026年12月25日 14:00", 120f, 575f, bodyHeading)
        canvas.drawText("地点：科技园三号楼会议室", 120f, 685f, bodyHeading)

        val bodyText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#334155")
            textSize = 44f
        }
        canvas.drawText("价格优惠：原价 299 元", 120f, 825f, bodyText)
        canvas.drawText("联系人：张伟  138-0000-1234", 120f, 925f, bodyText)

        // Accent pill banner
        val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FEF2F2")
        }
        canvas.drawRoundRect(RectF(110f, 1020f, 950f, 1170f), 20f, 20f, badgePaint)

        val redText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#DC2626")
            textSize = 46f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        canvas.drawText("点击任意文字框即可直接修改", 160f, 1112f, redText)

        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#475569")
            textSize = 36f
        }
        canvas.drawText("Powered by Tesseract 5.5 Open Source OCR", 140f, 1360f, footerPaint)

        return bitmap
    }
}
