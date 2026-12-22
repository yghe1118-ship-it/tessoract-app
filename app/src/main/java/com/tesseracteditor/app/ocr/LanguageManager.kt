package com.tesseracteditor.app.ocr

import android.content.Context
import com.tesseracteditor.app.model.LanguagePack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class LanguageSpec(
    val code: String,
    val displayName: String,
    val nativeName: String,
    val sizeHintMb: Float,
    val isBundled: Boolean = false
)

/**
 * Manages Tesseract tessdata directory inside app private storage:
 * - Extracts bundled chi_sim / chi_tra / eng models from APK assets
 * - Downloads additional tessdata_fast language packs on demand from GitHub
 */
class LanguageManager(private val context: Context) {

    val tessRootDir: File
        get() = File(context.filesDir, "tesseract")

    val tessDataDir: File
        get() = File(tessRootDir, "tessdata")

    companion object {
        private const val TESSDATA_BASE_URL =
            "https://github.com/tesseract-ocr/tessdata_fast/raw/main/"

        val SUPPORTED_LANGUAGES: List<LanguageSpec> = listOf(
            LanguageSpec("chi_sim", "简体中文", "Simplified Chinese", 2.4f, isBundled = true),
            LanguageSpec("chi_tra", "繁體中文", "Traditional Chinese", 2.3f, isBundled = true),
            LanguageSpec("eng", "英文", "English", 4.0f, isBundled = true),
            LanguageSpec("chi_sim_vert", "简体中文（竖排）", "Chinese Sim Vertical", 1.1f),
            LanguageSpec("chi_tra_vert", "繁體中文（竖排）", "Chinese Tra Vertical", 1.1f),
            LanguageSpec("jpn", "日语", "日本語", 2.4f),
            LanguageSpec("kor", "韩语", "한국어", 1.6f),
            LanguageSpec("fra", "法语", "Français", 1.1f),
            LanguageSpec("deu", "德语", "Deutsch", 1.5f),
            LanguageSpec("spa", "西班牙语", "Español", 1.9f),
            LanguageSpec("rus", "俄语", "Русский", 2.5f),
            LanguageSpec("ara", "阿拉伯语", "العربية", 1.4f)
        )
    }

    suspend fun ensureBundledLanguagesExtracted() = withContext(Dispatchers.IO) {
        if (!tessDataDir.exists()) {
            tessDataDir.mkdirs()
        }
        val bundledAssets = context.assets.list("tessdata").orEmpty()
        for (fileName in bundledAssets) {
            if (!fileName.endsWith(".traineddata")) continue
            val target = File(tessDataDir, fileName)
            if (target.exists() && target.length() > 100_000L) continue
            val temp = File(tessDataDir, "$fileName.tmp")
            context.assets.open("tessdata/$fileName").use { input ->
                FileOutputStream(temp).use { output ->
                    input.copyTo(output, bufferSize = 32 * 1024)
                }
            }
            if (target.exists()) target.delete()
            temp.renameTo(target)
        }
    }

    fun isInstalled(code: String): Boolean {
        val file = File(tessDataDir, "$code.traineddata")
        return file.exists() && file.length() > 10_000L
    }

    fun buildLanguageList(
        selectedCodes: Set<String>,
        downloadingProgress: Map<String, Float> = emptyMap(),
        errors: Map<String, String> = emptyMap()
    ): List<LanguagePack> {
        return SUPPORTED_LANGUAGES.map { spec ->
            val installed = isInstalled(spec.code)
            LanguagePack(
                code = spec.code,
                displayName = spec.displayName,
                nativeName = spec.nativeName,
                sizeHintMb = spec.sizeHintMb,
                isBundled = spec.isBundled,
                isInstalled = installed,
                isSelected = installed && selectedCodes.contains(spec.code),
                downloadProgress = downloadingProgress[spec.code],
                errorMessage = errors[spec.code]
            )
        }
    }

    suspend fun downloadLanguage(
        code: String,
        onProgress: (Float) -> Unit
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (!tessDataDir.exists()) {
            tessDataDir.mkdirs()
        }
        val target = File(tessDataDir, "$code.traineddata")
        val temp = File(tessDataDir, "$code.traineddata.tmp")
        var connection: HttpURLConnection? = null
        try {
            val url = URL("$TESSDATA_BASE_URL$code.traineddata")
            connection = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "TesseractEditorAndroid/1.0")
            }
            val status = connection.responseCode
            if (status !in 200..299) {
                return@withContext Result.failure(IllegalStateException("HTTP $status"))
            }
            val totalBytes = connection.contentLengthLong.coerceAtLeast(1L)
            var downloaded = 0L
            connection.inputStream.use { input ->
                FileOutputStream(temp).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        onProgress((downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0.02f, 0.99f))
                    }
                }
            }
            if (temp.length() < 10_000L) {
                temp.delete()
                return@withContext Result.failure(IllegalStateException("下载文件不完整"))
            }
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
            onProgress(1f)
            Result.success(Unit)
        } catch (e: Exception) {
            temp.delete()
            Result.failure(e)
        } finally {
            connection?.disconnect()
        }
    }

    fun deleteLanguage(code: String): Boolean {
        val spec = SUPPORTED_LANGUAGES.firstOrNull { it.code == code }
        if (spec?.isBundled == true) return false
        val file = File(tessDataDir, "$code.traineddata")
        return !file.exists() || file.delete()
    }
}
