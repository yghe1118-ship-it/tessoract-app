package com.tesseracteditor.app

import androidx.compose.ui.geometry.Offset
import com.tesseracteditor.app.model.BoxRect
import com.tesseracteditor.app.model.EdgeColors
import com.tesseracteditor.app.model.EditableTextBlock
import com.tesseracteditor.app.ui.EditorHistory
import com.tesseracteditor.app.ui.components.computeCanvasTransform
import com.tesseracteditor.app.ui.components.findHitBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorHistoryAndCanvasTest {

    private fun fakeBlock(id: String, text: String, bounds: BoxRect): EditableTextBlock {
        val white = 0xFFFFFFFF.toInt()
        return EditableTextBlock(
            id = id,
            originalText = text,
            editedText = text,
            originalBounds = bounds,
            bounds = bounds,
            confidence = 95f,
            backgroundColor = white,
            edgeColors = EdgeColors(white, white, white, white, white),
            textColor = 0xFF000000.toInt(),
            fontSizePx = 28f
        )
    }

    @Test
    fun undoRedoRestoresSnapshotsAndClearsRedoOnNewMutation() {
        val history = EditorHistory()
        val s0 = listOf(fakeBlock("1", "原价 299", BoxRect(0f, 0f, 100f, 40f)))
        val s1 = listOf(fakeBlock("1", "现价 199", BoxRect(0f, 0f, 100f, 40f)))
        val s2 = listOf(fakeBlock("1", "特价 99", BoxRect(0f, 0f, 100f, 40f)))

        assertFalse(history.canUndo)
        history.recordBeforeMutation(s0)
        assertTrue(history.canUndo)

        history.recordBeforeMutation(s1)
        val afterUndo1 = history.undo(s2)
        assertEquals(s1, afterUndo1)
        assertTrue(history.canRedo)

        val afterRedo = history.redo(s1)
        assertEquals(s2, afterRedo)
        assertFalse(history.canRedo)

        // Undo once then push a fresh edit -> redo stack must clear
        history.undo(s2)
        history.recordBeforeMutation(s1)
        assertFalse(history.canRedo)
    }

    @Test
    fun canvasTransformRoundTripsCoordinatesAndPrefersSmallestHitBlock() {
        val transform = computeCanvasTransform(
            canvasWidth = 1000f,
            canvasHeight = 2000f,
            imageWidth = 1000f,
            imageHeight = 1000f,
            userScale = 2f,
            userOffset = Offset(50f, -30f)
        )

        val screen = transform.imageToScreen(250f, 400f)
        val back = transform.screenToImage(screen)
        assertEquals(250f, back.x, 0.01f)
        assertEquals(400f, back.y, 0.01f)

        val outer = fakeBlock("outer", "Outer", BoxRect(100f, 100f, 500f, 300f))
        val inner = fakeBlock("inner", "Inner", BoxRect(150f, 150f, 250f, 200f))
        val hit = findHitBlock(listOf(outer, inner), Offset(200f, 175f), slopPx = 4f)
        assertNotNull(hit)
        assertEquals("inner", hit?.id)
    }
}
