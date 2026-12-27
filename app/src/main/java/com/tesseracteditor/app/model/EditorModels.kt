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

enum class FontFamilyStyle(val label: String) {
    SANS_SERIF("黑体"),
    SERIF("宋体"),
    MONOSPACE("等宽")
}

enum class OcrGranularity(val label: String) {
    LINE("按行识别"),
    WORD("按词识别")
}

enum class OcrLayoutMode(val label: String) {
    AUTO("自动版面"),
    DOCUMENT_ENHANCE("文档/去阴影"),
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

data class CustomFontInfo(
    val name: String,
    val filePath: String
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
    val backgroundNoiseStd: Float = 0f,
    val textColor: Int,
    val fontSizePx: Float,
    val fontFamily: FontFamilyStyle = FontFamilyStyle.SANS_SERIF,
    val customFontPath: String? = null,
    val fontWeight: Int = 400, // Continuous CSS-style weight 100..900
    val letterSpacingEm: Float = 0f,
    val textScaleX: Float = 1f,
    val rotationDeg: Float = 0f, // Supports tilted poster stickers & crooked photos (-45..+45)
    val textSoftnessPx: Float = 0.35f,
    val textOpacity: Float = 1f,
    val autoFitText: Boolean = true,
    val isBold: Boolean = false,
    val isItalic: Boolean = false,
    val align: TextAlignMode = TextAlignMode.LEFT
) {
    val hasVisualEffect: Boolean
        get() = isCustom || isModified

    /** Effective numeric weight reconciling legacy isBold toggle with continuous fontWeight. */
    val effectiveWeight: Int
        get() = if (isBold && fontWeight < 650) 700 else fontWeight.coerceIn(100, 900)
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
