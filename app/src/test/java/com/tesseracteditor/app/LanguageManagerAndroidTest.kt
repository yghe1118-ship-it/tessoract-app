package com.tesseracteditor.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.tesseracteditor.app.ocr.LanguageManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LanguageManagerAndroidTest {

    private lateinit var context: Context
    private lateinit var manager: LanguageManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        manager = LanguageManager(context)
        manager.tessRootDir.deleteRecursively()
    }

    @Test
    fun extractsAllThreeBundledModelsFromAssetsAndProtectsDeletion() = runBlocking {
        manager.ensureBundledLanguagesExtracted()

        assertTrue("chi_sim should be extracted", manager.isInstalled("chi_sim"))
        assertTrue("chi_tra should be extracted", manager.isInstalled("chi_tra"))
        assertTrue("eng should be extracted", manager.isInstalled("eng"))
        assertFalse("jpn should not be bundled", manager.isInstalled("jpn"))

        // Bundled languages must be protected from deletion
        assertFalse(manager.deleteLanguage("chi_sim"))
        assertFalse(manager.deleteLanguage("chi_tra"))
        assertFalse(manager.deleteLanguage("eng"))
        assertTrue(manager.isInstalled("chi_sim"))

        // Simulate a downloaded language pack and verify deletion succeeds
        val fakeJpn = File(manager.tessDataDir, "jpn.traineddata").apply {
            writeBytes(ByteArray(20_000) { 1 })
        }
        assertTrue(manager.isInstalled("jpn"))
        assertTrue(manager.deleteLanguage("jpn"))
        assertFalse(fakeJpn.exists())
        assertFalse(manager.isInstalled("jpn"))
    }

    @Test
    fun reExtractsBundledModelIfPreviouslyTruncated() = runBlocking {
        manager.tessDataDir.mkdirs()
        val corrupt = File(manager.tessDataDir, "eng.traineddata").apply {
            writeBytes(ByteArray(128) { 0 })
        }
        assertTrue(corrupt.length() < 100_000L)

        manager.ensureBundledLanguagesExtracted()
        assertTrue("Corrupted eng.traineddata should be replaced by full bundled asset", corrupt.length() > 1_000_000L)
    }
}
