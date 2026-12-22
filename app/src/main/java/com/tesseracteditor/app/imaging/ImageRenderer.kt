package com.tesseracteditor.app.imaging

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.tesseracteditor.app.model.EditableTextBlock
import com.tesseracteditor.app.model.EraseMode
import com.tesseracteditor.app.model.TextAlignMode
import kotlin.math.max
import kotlin.math.min

/**
 * Renders modified/added text blocks cleanly onto an Android Canvas or produces a full-resolution
 * exported Bitmap. Shared between live preview and final export to guarantee WYSIWYG accuracy.
 */
object ImageRenderer {

    fun renderFullBitmap(
        original: Bitmap,
        blocks: List<EditableTextBlock>
    ): Bitmap {
        require(!original.isRecycled) { "Original bitmap has been recycled" }
        val output = original.copy(Bitmap.Config.ARGB_8888, true)
            ?: Bitmap.createBitmap(original.width, original.height, Bitmap.Config.ARGB_8888).also { fallback ->
                Canvas(fallback).drawBitmap(original, 0f, 0f, null)
            }
        val canvas = Canvas(output)
        renderBlocksOntoCanvas(canvas, blocks, original.width.toFloat(), original.height.toFloat())
        return output
    }

    fun renderBlocksOntoCanvas(
        canvas: Canvas,
        blocks: List<EditableTextBlock>,
        imageWidth: Float,
        imageHeight: Float
    ) {
        val activeBlocks = blocks.filter { it.hasVisualEffect }
        if (activeBlocks.isEmpty()) return

        // Phase 1: Erase original regions first so overlapping replacement text won't be wiped out
        for (block in activeBlocks) {
            if (!block.isCustom && block.eraseMode != EraseMode.TRANSPARENT) {
                drawErasePatch(canvas, block, imageWidth, imageHeight)
            }
        }

        // Phase 2: Draw replacement / newly added text cleanly on top
        for (block in activeBlocks) {
            if (block.isCustom && block.eraseMode != EraseMode.TRANSPARENT) {
                drawErasePatch(canvas, block, imageWidth, imageHeight, useCurrentBounds = true)
            }
            if (block.editedText.isNotBlank()) {
                drawReplacementText(canvas, block)
            }
        }
    }

    private fun drawErasePatch(
        canvas: Canvas,
        block: EditableTextBlock,
        imageWidth: Float,
        imageHeight: Float,
        useCurrentBounds: Boolean = false
    ) {
        val srcBounds = if (useCurrentBounds) block.bounds else block.originalBounds
        val expand = max(2f, min(8f, srcBounds.height * 0.10f))
        val rect = RectF(
            max(0f, srcBounds.left - expand),
            max(0f, srcBounds.top - expand),
            min(imageWidth, srcBounds.right + expand),
            min(imageHeight, srcBounds.bottom + expand)
        )
        if (rect.width() < 1f || rect.height() < 1f) return
        val cornerRadius = min(rect.width(), rect.height()) * 0.08f

        when (block.eraseMode) {
            EraseMode.TRANSPARENT -> return
            EraseMode.SOLID_FILL -> {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    color = block.backgroundColor
                }
                canvas.drawRoundRect(rect, cornerRadius, cornerRadius, paint)
            }
            EraseMode.SMART_INTERPOLATE -> {
                // Vertical gradient from top edge color to bottom edge color
                val vPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    shader = LinearGradient(
                        rect.left, rect.top,
                        rect.left, rect.bottom,
                        block.edgeColors.top,
                        block.edgeColors.bottom,
                        Shader.TileMode.CLAMP
                    )
                }
                canvas.drawRoundRect(rect, cornerRadius, cornerRadius, vPaint)

                // Subtle horizontal blend (50% alpha) from left edge color to right edge color
                // for smooth 2D bilinear-like interpolation across shadowed/gradient paper
                val leftHalfAlpha = (0x80 shl 24) or (block.edgeColors.left and 0x00FFFFFF)
                val rightHalfAlpha = (0x80 shl 24) or (block.edgeColors.right and 0x00FFFFFF)
                val hPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    shader = LinearGradient(
                        rect.left, rect.top,
                        rect.right, rect.top,
                        leftHalfAlpha,
                        rightHalfAlpha,
                        Shader.TileMode.CLAMP
                    )
                }
                canvas.drawRoundRect(rect, cornerRadius, cornerRadius, hPaint)
            }
        }
    }

    private fun drawReplacementText(canvas: Canvas, block: EditableTextBlock) {
        val lines = block.editedText.split("\n")
        if (lines.isEmpty()) return

        val typefaceStyle = when {
            block.isBold && block.isItalic -> Typeface.BOLD_ITALIC
            block.isBold -> Typeface.BOLD
            block.isItalic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = block.textColor
            typeface = Typeface.create(Typeface.SANS_SERIF, typefaceStyle)
            textAlign = when (block.align) {
                TextAlignMode.LEFT -> Paint.Align.LEFT
                TextAlignMode.CENTER -> Paint.Align.CENTER
                TextAlignMode.RIGHT -> Paint.Align.RIGHT
            }
        }

        val boxW = max(12f, block.bounds.width)
        val boxH = max(12f, block.bounds.height)

        var chosenSize = block.fontSizePx.coerceIn(10f, 320f)
        if (block.autoFitText) {
            paint.textSize = chosenSize
            val maxLineWidth = lines.maxOf { paint.measureText(it) }.coerceAtLeast(1f)
            val widthRatio = (boxW * 0.96f) / maxLineWidth
            val lineHeightFactor = 1.15f
            val totalHeight = chosenSize * lines.size * lineHeightFactor
            val heightRatio = (boxH * 1.04f) / totalHeight

            val scaleDown = min(1f, min(widthRatio, heightRatio))
            chosenSize = (chosenSize * scaleDown).coerceIn(10f, 320f)
        }

        paint.textSize = chosenSize
        val fm = paint.fontMetrics
        val singleLineHeight = (fm.descent - fm.ascent) * 1.10f
        val totalTextHeight = singleLineHeight * lines.size

        val anchorX = when (block.align) {
            TextAlignMode.LEFT -> block.bounds.left
            TextAlignMode.CENTER -> block.bounds.centerX
            TextAlignMode.RIGHT -> block.bounds.right
        }

        val startTopY = block.bounds.centerY - totalTextHeight * 0.5f
        val firstBaselineY = startTopY - fm.ascent

        for (index in lines.indices) {
            val y = firstBaselineY + index * singleLineHeight
            canvas.drawText(lines[index], anchorX, y, paint)
        }
    }
}
