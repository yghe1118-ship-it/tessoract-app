package com.tesseracteditor.app.ui

import com.tesseracteditor.app.model.EditableTextBlock

/**
 * Pure Kotlin immutable undo/redo history stack for text block edits.
 */
class EditorHistory(private val maxDepth: Int = 50) {
    private val undoStack = ArrayDeque<List<EditableTextBlock>>()
    private val redoStack = ArrayDeque<List<EditableTextBlock>>()

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    fun clear() {
        undoStack.clear()
        redoStack.clear()
    }

    fun recordBeforeMutation(currentState: List<EditableTextBlock>) {
        if (undoStack.size >= maxDepth) {
            undoStack.removeFirst()
        }
        undoStack.addLast(currentState)
        redoStack.clear()
    }

    fun undo(currentState: List<EditableTextBlock>): List<EditableTextBlock>? {
        if (undoStack.isEmpty()) return null
        val previous = undoStack.removeLast()
        redoStack.addLast(currentState)
        return previous
    }

    fun redo(currentState: List<EditableTextBlock>): List<EditableTextBlock>? {
        if (redoStack.isEmpty()) return null
        val next = redoStack.removeLast()
        undoStack.addLast(currentState)
        return next
    }
}
