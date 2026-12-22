package com.tesseracteditor.app.model

import kotlin.math.max
import kotlin.math.min

enum class EraseMode(val label: String) {
    SMART_INTERPOLATE("智能擦除"),
    SOLID_FILL("纯色填充"),
    TRANSPARENT("不擦除")
}

enum class TextAlignMode(val label: String) {
    LEFT("左对齐"),
    CENTER("居中"),
    RIGHT("右对齐")
}

enum class OcrGranularity(val label: String) {
    LINE("按行识别"),
    WORD("按词识别")
}

enum class OcrLayoutMode(val label: String) {
    AUTO("自动版面"),
    POSTER("海报/卡片"),
    SPARSE("稀疏文字")
}

data class BoxRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = max(0f, right - left)
    val height: Float get() = max(0f, bottom - top)
    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f

    fun contains(x: Float, y: Float, slop: Float = 0f): Boolean {
        return x >= left - slop && x <= right + slop && y >= top - slop && y <= bottom + slop
    }

    fun offset(dx: Float, dy: Float): BoxRect {
        return BoxRect(left + dx, top + dy, right + dx, bottom + dy)
    }

    fun clampTo(maxWidth: Float, maxHeight: Float): BoxRect {
        val clampedLeft = min(max(0f, left), maxWidth)
        val clampedTop = min(max(0f, top), maxHeight)
        val clampedRight = min(max(clampedLeft, right), maxWidth)
        val clampedBottom = min(max(clampedTop, bottom), maxHeight)
        return BoxRect(clampedLeft, clampedTop, clampedRight, clampedBottom)
    }

    fun scale(scaleX: Float, scaleY: Float): BoxRect {
        return BoxRect(left * scaleX, top * scaleY, right * scaleX, bottom * scaleY)
    }
}

data class EdgeColors(
    val top: Int,
    val bottom: Int,
    val left: Int,
    val right: Int,
    val dominant: Int
)

data class EditableTextBlock(
    val id: String,
    val originalText: String,
    val editedText: String,
    val originalBounds: BoxRect,
    val bounds: BoxRect,
    val confidence: Float,
    val isCustom: Boolean = false,
    val isModified: Boolean = false,
    val eraseMode: EraseMode = EraseMode.SMART_INTERPOLATE,
    val backgroundColor: Int,
    val edgeColors: EdgeColors,
    val textColor: Int,
    val fontSizePx: Float,
    val autoFitText: Boolean = true,
    val isBold: Boolean = false,
    val isItalic: Boolean = false,
    val align: TextAlignMode = TextAlignMode.LEFT
) {
    val hasVisualEffect: Boolean
        get() = isCustom || isModified
}

data class LanguagePack(
    val code: String,
    val displayName: String,
    val nativeName: String,
    val sizeHintMb: Float,
    val isBundled: Boolean,
    val isInstalled: Boolean,
    val isSelected: Boolean,
    val downloadProgress: Float? = null,
    val errorMessage: String? = null
)
