package com.tesseracteditor.app.imaging

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import com.tesseracteditor.app.model.CustomFontInfo
import com.tesseracteditor.app.model.FontFamilyStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * Resolves built-in Android font families (Sans/Serif/Mono) with continuous weights (100-900)
 * and manages user-imported .ttf/.otf custom fonts inside app private storage.
 */
object FontManager {

    private val customTypefaceCache = ConcurrentHashMap<String, Typeface>()

    fun fontsDir(context: Context): File = File(context.filesDir, "fonts").apply { mkdirs() }

    fun listCustomFonts(context: Context): List<CustomFontInfo> {
        val dir = fontsDir(context)
        return dir.listFiles()
            .orEmpty()
            .filter {
                it.isFile && (it.name.endsWith(".ttf", ignoreCase = true) ||
                    it.name.endsWith(".otf", ignoreCase = true) ||
                    it.name.endsWith(".ttc", ignoreCase = true))
            }
            .sortedBy { it.name.lowercase() }
            .map { file ->
                val cleanName = file.nameWithoutExtension
                    .replace('_', ' ')
                    .replace('-', ' ')
                    .trim()
                    .ifEmpty { file.name }
                CustomFontInfo(name = cleanName, filePath = file.absolutePath)
            }
    }

    suspend fun importFontFromUri(context: Context, uri: Uri): Result<CustomFontInfo> =
        withContext(Dispatchers.IO) {
            try {
                val rawName = queryDisplayName(context, uri) ?: "custom_font_${System.currentTimeMillis()}.ttf"
                val ext = rawName.substringAfterLast('.', "ttf").lowercase()
                if (ext !in setOf("ttf", "otf", "ttc")) {
                    return@withContext Result.failure(IllegalArgumentException("仅支持 .ttf / .otf / .ttc 字体文件"))
                }
                val safeBase = rawName.substringBeforeLast('.')
                    .replace(Regex("[^\\p{L}\\p{N}_\\- ]"), "_")
                    .trim()
                    .ifEmpty { "font_${System.currentTimeMillis()}" }
                val dest = File(fontsDir(context), "$safeBase.$ext")
                val temp = File(fontsDir(context), "$safeBase.$ext.tmp")

                val stream = context.contentResolver.openInputStream(uri)
                    ?: return@withContext Result.failure(IllegalArgumentException("无法读取字体文件"))

                stream.use { input ->
                    FileOutputStream(temp).use { output ->
                        input.copyTo(output, bufferSize = 32 * 1024)
                    }
                }

                if (temp.length() < 1024L) {
                    temp.delete()
                    return@withContext Result.failure(IllegalArgumentException("字体文件无效或过小"))
                }

                // Validate font file parses cleanly before keeping it
                val loaded = try {
                    Typeface.createFromFile(temp)
                } catch (e: Exception) {
                    temp.delete()
                    return@withContext Result.failure(IllegalArgumentException("无法解析该字体文件：${e.localizedMessage}"))
                }

                if (dest.exists()) dest.delete()
                if (!temp.renameTo(dest)) {
                    temp.copyTo(dest, overwrite = true)
                    temp.delete()
                }
                customTypefaceCache[dest.absolutePath] = loaded

                Result.success(
                    CustomFontInfo(
                        name = safeBase.replace('_', ' ').replace('-', ' ').trim(),
                        filePath = dest.absolutePath
                    )
                )
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    fun deleteCustomFont(filePath: String): Boolean {
        customTypefaceCache.remove(filePath)
        val file = File(filePath)
        return !file.exists() || file.delete()
    }

    fun resolveTypeface(
        family: FontFamilyStyle,
        customFontPath: String?,
        weight: Int,
        isItalic: Boolean
    ): Typeface {
        val base = loadBaseTypeface(family, customFontPath)
        val clampedWeight = weight.coerceIn(100, 900)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Typeface.create(base, clampedWeight, isItalic)
        } else {
            val style = when {
                clampedWeight >= 600 && isItalic -> Typeface.BOLD_ITALIC
                clampedWeight >= 600 -> Typeface.BOLD
                isItalic -> Typeface.ITALIC
                else -> Typeface.NORMAL
            }
            Typeface.create(base, style)
        }
    }

    private fun loadBaseTypeface(family: FontFamilyStyle, customFontPath: String?): Typeface {
        if (!customFontPath.isNullOrBlank()) {
            val cached = customTypefaceCache[customFontPath]
            if (cached != null) return cached
            val file = File(customFontPath)
            if (file.exists() && file.length() > 1024L) {
                runCatching { Typeface.createFromFile(file) }.getOrNull()?.let { loaded ->
                    customTypefaceCache[customFontPath] = loaded
                    return loaded
                }
            }
        }
        return when (family) {
            FontFamilyStyle.SANS_SERIF -> Typeface.SANS_SERIF
            FontFamilyStyle.SERIF -> Typeface.SERIF
            FontFamilyStyle.MONOSPACE -> Typeface.MONOSPACE
        }
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')
    }
}
