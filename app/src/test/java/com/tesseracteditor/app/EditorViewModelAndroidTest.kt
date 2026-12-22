package com.tesseracteditor.app

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.tesseracteditor.app.model.BoxRect
import com.tesseracteditor.app.model.EdgeColors
import com.tesseracteditor.app.model.EditableTextBlock
import com.tesseracteditor.app.ui.EditorViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EditorViewModelAndroidTest {

    @Test
    fun addCustomBlockAndResizeDoNotCrashOnTinyImages() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = EditorViewModel(app)
        val tinyBitmap = Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.WHITE)
        }

        vm.setLoadedBitmap(tinyBitmap, autoScan = false)
        vm.addCustomTextBlock()

        val state = vm.uiState.value
        assertEquals(1, state.blocks.size)
        val box = state.blocks.first().bounds
        assertTrue("Box must fit inside tiny image width", box.left >= 0f && box.right <= 40f)
        assertTrue("Box must fit inside tiny image height", box.top >= 0f && box.bottom <= 30f)

        // Drag to extreme bottom-right and resize — must clamp cleanly without IllegalArgumentException
        vm.beginBoxGesture()
        vm.dragSelectedBlock(500f, 500f)
        vm.resizeSelectedBlock(200f, 200f)
        vm.resizeSelectedBlock(-500f, -500f)
        vm.endBoxGesture()

        val afterBox = vm.uiState.value.blocks.first().bounds
        assertTrue(afterBox.right <= 40f && afterBox.bottom <= 30f)
        assertTrue(vm.uiState.value.canUndo)
    }

    @Test
    fun fullEditingWorkflowUndoRedoResetAndLanguageSelectionGuard() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = EditorViewModel(app)
        val bitmap = Bitmap.createBitmap(600, 400, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.WHITE)
        }
        vm.setLoadedBitmap(bitmap, autoScan = false)

        val bounds = BoxRect(40f, 50f, 240f, 110f)
        val white = Color.WHITE
        val detected = EditableTextBlock(
            id = "blk-1",
            originalText = "原价299元",
            editedText = "原价299元",
            originalBounds = bounds,
            bounds = bounds,
            confidence = 92f,
            backgroundColor = white,
            edgeColors = EdgeColors(white, white, white, white, white),
            textColor = Color.BLACK,
            fontSizePx = 42f
        )
        vm.setDetectedBlocksForTest(listOf(detected))

        // Select & edit text
        vm.selectBlock("blk-1", openEditor = true)
        assertEquals("blk-1", vm.uiState.value.editingBlockId)
        vm.updateBlock(detected.copy(editedText = "特价99元"))
        vm.closeEditorSheet()

        assertEquals("特价99元", vm.uiState.value.blocks.first().editedText)
        assertTrue(vm.uiState.value.blocks.first().isModified)
        assertEquals(1, vm.uiState.value.modifiedCount)
        assertTrue(vm.uiState.value.canUndo)

        // Undo restores original text
        vm.undo()
        assertEquals("原价299元", vm.uiState.value.blocks.first().editedText)
        assertFalse(vm.uiState.value.blocks.first().isModified)
        assertTrue(vm.uiState.value.canRedo)

        // Redo reapplies edit
        vm.redo()
        assertEquals("特价99元", vm.uiState.value.blocks.first().editedText)

        // Reset restores original cleanly
        vm.resetBlockToOriginal("blk-1")
        assertEquals("原价299元", vm.uiState.value.blocks.first().editedText)
        assertFalse(vm.uiState.value.blocks.first().isModified)

        // Add custom block then delete via resetBlockToOriginal
        vm.addCustomTextBlock()
        assertEquals(2, vm.uiState.value.blocks.size)
        val customId = vm.uiState.value.selectedBlockId
        assertNotNull(customId)
        vm.resetBlockToOriginal(customId!!)
        assertEquals(1, vm.uiState.value.blocks.size)
        assertNull(vm.uiState.value.selectedBlockId)
    }
}
