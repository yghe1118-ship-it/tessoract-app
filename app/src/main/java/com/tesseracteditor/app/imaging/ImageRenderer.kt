package com.tesseracteditor.app.imaging

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import com.tesseracteditor.app.model.BoxRect
import com.tesseracteditor.app.model.EditableTextBlock
import com.tesseracteditor.app.model.EraseMode
import com.tesseracteditor.app.model.FontFamilyStyle
import com.tesseracteditor.app.model.TextAlignMode
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.random.Random

data class CalibratedTextGeometry(
    val exactFontSizePx: Float,
    val letterSpacingEm: Float,
    val textScaleX: Float
)

/**
 * Renders modified/added text blocks cleanly onto an Android Canvas or produces a full-resolution
 * exported Bitmap. Shared between live preview, crop comparison preview, and final export.
 */
object ImageRenderer {

    /**
     * Solves exact Paint.textSize, letterSpacing, and textScaleX so rendered glyph ink
     * matches the original Tesseract bounding box height and width 1:1.
     */
    fun calibrateTypographyToBox(
        sampleText: String,
        targetBox: BoxRect,
        family: FontFamilyStyle,
        customFontPath: String?,
        weight: Int,
        isItalic: Boolean
    ): CalibratedTextGeometry {
        val text = sampleText.lineSequence().firstOrNull { it.isNotBlank() }?.trim()
            ?: return CalibratedTextGeometry(
                exactFontSizePx = (targetBox.height * 1.15f).coerceIn(12f, 320f),
                letterSpacingEm = 0f,
                textScaleX = 1f
            )

        val refSize = 100f
        val paint = createConfiguredTextPaint(
            family = family,
            customFontPath = customFontPath,
            weight = weight,
            isItalic = isItalic,
            fontSizePx = refSize,
            letterSpacingEm = 0f,
            textScaleX = 1f,
            textColor = 0xFF000000.toInt(),
            opacity = 1f,
            softnessPx = 0f,
            align = TextAlignMode.LEFT
        )

        val tightRect = Rect()
        paint.getTextBounds(text, 0, text.length, tightRect)
        val measuredTightH = tightRect.height().toFloat()
        // Guard against punctuation-only short glyphs like "—" or "." inflating textSize wildly
        val effectiveHeightRatio = if (measuredTightH >= 38f) {
            (measuredTightH / refSize).coerceIn(0.62f, 1.05f)
        } else {
            0.82f
        }

        val exactFontSize = (targetBox.height / effectiveHeightRatio).coerceIn(10f, 320f)

        // Compare natural width of original text at exactFontSize against original box width
        paint.textSize = exactFontSize
        val naturalWidth = paint.measureText(text).coerceAtLeast(1f)
        val widthRatio = targetBox.width / naturalWidth

        var letterSpacingEm = 0f
        var textScaleX = 1f

        if (text.length >= 2) {
            when {
                // Slightly wider than natural -> match via gentle letterSpacing rather than ugly stretching
                widthRatio in 1.04f..1.45f -> {
                    val extraPxPerGap = (targetBox.width - naturalWidth) / (text.length - 1).toFloat()
                    letterSpacingEm = (extraPxPerGap / exactFontSize).coerceIn(0f, 0.28f)
                }
                // Slightly narrower than natural -> match via subtle condensed textScaleX
                widthRatio in 0.72f..0.96f -> {
                    textScaleX = widthRatio.coerceIn(0.76f, 1.0f)
                }
                // Very wide spaced title -> cap spacing + mild scaleX
                widthRatio > 1.45f -> {
                    letterSpacingEm = 0.22f
                    textScaleX = 1.05f
                }
                // Very condensed text -> cap scaleX
                widthRatio < 0.72f -> {
                    textScaleX = 0.76f
                }
            }
        }

        return CalibratedTextGeometry(
            exactFontSizePx = exactFontSize,
            letterSpacingEm = letterSpacingEm,
            textScaleX = textScaleX
        )
    }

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

    data class CropPreviewResult(
        val bitmap: Bitmap,
        val cropLeft: Int,
        val cropTop: Int
    )

    /**
     * Renders a fast cropped preview around [previewBlock] (including surrounding original pixels
     * and neighboring lines) so users can match font family/size/weight and pick exact colors via eyedropper.
     */
    fun renderCropPreview(
        original: Bitmap,
        previewBlock: EditableTextBlock
    ): Bitmap = renderCropPreviewWithOrigin(original, previewBlock).bitmap

    fun renderCropPreviewWithOrigin(
        original: Bitmap,
        previewBlock: EditableTextBlock
    ): CropPreviewResult {
        require(!original.isRecycled) { "Original bitmap has been recycled" }
        val imgW = original.width
        val imgH = original.height

        val unionLeft = min(previewBlock.originalBounds.left, previewBlock.bounds.left)
        val unionTop = min(previewBlock.originalBounds.top, previewBlock.bounds.top)
        val unionRight = max(previewBlock.originalBounds.right, previewBlock.bounds.right)
        val unionBottom = max(previewBlock.originalBounds.bottom, previewBlock.bounds.bottom)

        val padX = max(48f, (unionRight - unionLeft) * 0.22f)
        val padY = max(48f, (unionBottom - unionTop) * 1.15f)

        val cropLeft = (unionLeft - padX).roundToInt().coerceIn(0, max(0, imgW - 1))
        val cropTop = (unionTop - padY).roundToInt().coerceIn(0, max(0, imgH - 1))
        val cropRight = (unionRight + padX).roundToInt().coerceIn(min(imgW, cropLeft + 1), imgW)
        val cropBottom = (unionBottom + padY).roundToInt().coerceIn(min(imgH, cropTop + 1), imgH)

        val cropW = max(1, cropRight - cropLeft)
        val cropH = max(1, cropBottom - cropTop)

        val crop = Bitmap.createBitmap(original, cropLeft, cropTop, cropW, cropH)
            .copy(Bitmap.Config.ARGB_8888, true)
            ?: Bitmap.createBitmap(cropW, cropH, Bitmap.Config.ARGB_8888)

        val shiftedBlock = previewBlock.copy(
            isModified = true,
            originalBounds = previewBlock.originalBounds.offset(-cropLeft.toFloat(), -cropTop.toFloat()),
            bounds = previewBlock.bounds.offset(-cropLeft.toFloat(), -cropTop.toFloat())
        )

        val canvas = Canvas(crop)
        renderBlocksOntoCanvas(canvas, listOf(shiftedBlock), cropW.toFloat(), cropH.toFloat())
        return CropPreviewResult(crop, cropLeft, cropTop)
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
                if (abs(block.rotationDeg) > 0.1f) {
                    canvas.save()
                    canvas.rotate(block.rotationDeg, block.originalBounds.centerX, block.originalBounds.centerY)
                    drawErasePatch(canvas, block, imageWidth, imageHeight)
                    canvas.restore()
                } else {
                    drawErasePatch(canvas, block, imageWidth, imageHeight)
                }
            }
        }

        // Phase 2: Draw replacement / newly added text cleanly on top
        for (block in activeBlocks) {
            val rotated = abs(block.rotationDeg) > 0.1f
            if (rotated) {
                canvas.save()
                canvas.rotate(block.rotationDeg, block.bounds.centerX, block.bounds.centerY)
            }
            if (block.isCustom && block.eraseMode != EraseMode.TRANSPARENT) {
                drawErasePatch(canvas, block, imageWidth, imageHeight, useCurrentBounds = true)
            }
            if (block.editedText.isNotBlank()) {
                drawReplacementText(canvas, block)
            }
            if (rotated) {
                canvas.restore()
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
        val expand = max(2f, min(8f, srcBounds.height * 0.11f))
        val rect = RectF(
            max(0f, srcBounds.left - expand),
            max(0f, srcBounds.top - expand),
            min(imageWidth, srcBounds.right + expand),
            min(imageHeight, srcBounds.bottom + expand)
        )
        if (rect.width() < 1f || rect.height() < 1f) return
        val cornerRadius = min(rect.width(), rect.height()) * 0.10f
        val featherRadius = max(1.0f, min(4.5f, expand * 0.55f))

        when (block.eraseMode) {
            EraseMode.TRANSPARENT -> return
            EraseMode.SOLID_FILL -> {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    color = block.backgroundColor
                    maskFilter = BlurMaskFilter(featherRadius * 0.5f, BlurMaskFilter.Blur.NORMAL)
                }
                canvas.drawRoundRect(rect, cornerRadius, cornerRadius, paint)
            }
            EraseMode.SMART_INTERPOLATE -> {
                // Vertical gradient from top edge color to bottom edge color with feathered perimeter
                val vPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    shader = LinearGradient(
                        rect.left, rect.top,
                        rect.left, rect.bottom,
                        block.edgeColors.top,
                        block.edgeColors.bottom,
                        Shader.TileMode.CLAMP
                    )
                    maskFilter = BlurMaskFilter(featherRadius, BlurMaskFilter.Blur.NORMAL)
                }
                canvas.drawRoundRect(rect, cornerRadius, cornerRadius, vPaint)

                // Crisp core pass so inner original ink is 100% covered even near edges
                val coreInset = featherRadius * 0.45f
                val coreRect = RectF(
                    rect.left + coreInset,
                    rect.top + coreInset,
                    rect.right - coreInset,
                    rect.bottom - coreInset
                )
                if (coreRect.width() >= 1f && coreRect.height() >= 1f) {
                    val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.FILL
                        shader = LinearGradient(
                            rect.left, rect.top,
                            rect.left, rect.bottom,
                            block.edgeColors.top,
                            block.edgeColors.bottom,
                            Shader.TileMode.CLAMP
                        )
                    }
                    canvas.drawRoundRect(coreRect, cornerRadius * 0.6f, cornerRadius * 0.6f, corePaint)
                }

                // 2D horizontal blend (45% alpha) from left edge color to right edge color
                val leftHalfAlpha = (0x73 shl 24) or (block.edgeColors.left and 0x00FFFFFF)
                val rightHalfAlpha = (0x73 shl 24) or (block.edgeColors.right and 0x00FFFFFF)
                val hPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    shader = LinearGradient(
                        rect.left, rect.top,
                        rect.right, rect.top,
                        leftHalfAlpha,
                        rightHalfAlpha,
                        Shader.TileMode.CLAMP
                    )
                    maskFilter = BlurMaskFilter(featherRadius * 0.7f, BlurMaskFilter.Blur.NORMAL)
                }
                canvas.drawRoundRect(rect, cornerRadius, cornerRadius, hPaint)

                // Match natural camera/paper grain if surrounding background has measurable noise
                if (block.backgroundNoiseStd >= 2.2f) {
                    drawMatchingBackgroundGrain(canvas, rect, block.backgroundNoiseStd, block.id.hashCode())
                }
            }
        }
    }

    private fun drawMatchingBackgroundGrain(
        canvas: Canvas,
        rect: RectF,
        noiseStd: Float,
        seed: Int
    ) {
        val w = rect.width().roundToInt().coerceIn(1, 2000)
        val h = rect.height().roundToInt().coerceIn(1, 600)
        val area = w * h
        // Keep grain lightweight (~18% speckled micro-dots with subtle alpha) so it matches paper texture
        val dotCount = (area * 0.14f).roundToInt().coerceIn(40, 6000)
        val rng = Random(seed)
        val alpha = (noiseStd * 3.8f).roundToInt().coerceIn(8, 42)
        val lightPaint = Paint().apply {
            color = (alpha shl 24) or 0x00FFFFFF
            strokeWidth = 1.2f
        }
        val darkPaint = Paint().apply {
            color = (alpha shl 24)
            strokeWidth = 1.2f
        }
        val lightPts = FloatArray(dotCount)
        val darkPts = FloatArray(dotCount)
        var li = 0
        var di = 0
        for (i in 0 until dotCount) {
            val px = rect.left + rng.nextFloat() * rect.width()
            val py = rect.top + rng.nextFloat() * rect.height()
            if (i % 2 == 0) {
                if (li + 1 < lightPts.size) {
                    lightPts[li++] = px
                    lightPts[li++] = py
                }
            } else {
                if (di + 1 < darkPts.size) {
                    darkPts[di++] = px
                    darkPts[di++] = py
                }
            }
        }
        if (li >= 2) canvas.drawPoints(lightPts, 0, li, lightPaint)
        if (di >= 2) canvas.drawPoints(darkPts, 0, di, darkPaint)
    }

    private fun drawReplacementText(canvas: Canvas, block: EditableTextBlock) {
        val lines = block.editedText.split("\n")
        if (lines.isEmpty()) return

        val weight = block.effectiveWeight
        var chosenSize = block.fontSizePx.coerceIn(10f, 320f)
        val paint = createConfiguredTextPaint(
            family = block.fontFamily,
            customFontPath = block.customFontPath,
            weight = weight,
            isItalic = block.isItalic,
            fontSizePx = chosenSize,
            letterSpacingEm = block.letterSpacingEm,
            textScaleX = block.textScaleX,
            textColor = block.textColor,
            opacity = block.textOpacity,
            softnessPx = block.textSoftnessPx,
            align = block.align
        )

        val boxW = max(12f, block.bounds.width)
        val boxH = max(12f, block.bounds.height)

        if (block.autoFitText) {
            val maxLineWidth = lines.maxOf { paint.measureText(it) }.coerceAtLeast(1f)
            val widthRatio = (boxW * 0.99f) / maxLineWidth

            val heightRatio = if (lines.size == 1) {
                val tightRect = Rect()
                paint.getTextBounds(lines[0], 0, lines[0].length, tightRect)
                val tightH = tightRect.height().toFloat().coerceAtLeast(chosenSize * 0.65f)
                (boxH * 1.06f) / tightH
            } else {
                val totalHeight = chosenSize * lines.size * 1.16f
                (boxH * 1.05f) / totalHeight
            }

            // Only scale down if replacement text overflows the bounding box
            val scaleDown = min(1f, min(widthRatio, heightRatio))
            chosenSize = (chosenSize * scaleDown).coerceIn(10f, 320f)
            paint.textSize = chosenSize
            applyFineStrokeWeightCompensation(paint, weight, chosenSize, block.customFontPath != null)
        }

        val anchorX = when (block.align) {
            TextAlignMode.LEFT -> block.bounds.left
            TextAlignMode.CENTER -> block.bounds.centerX
            TextAlignMode.RIGHT -> block.bounds.right
        }

        if (lines.size == 1) {
            // Exact tight-ink vertical centering eliminates baseline shift relative to neighboring text
            val textBounds = Rect()
            val line = lines[0]
            paint.getTextBounds(line, 0, line.length, textBounds)
            val baselineY = if (textBounds.height() > 0) {
                block.bounds.centerY - (textBounds.top + textBounds.bottom) * 0.5f
            } else {
                val fm = paint.fontMetrics
                block.bounds.centerY - (fm.ascent + fm.descent) * 0.5f
            }
            canvas.drawText(line, anchorX, baselineY, paint)
        } else {
            val fm = paint.fontMetrics
            val singleLineHeight = (fm.descent - fm.ascent) * 1.12f
            val totalTextHeight = singleLineHeight * lines.size
            val startTopY = block.bounds.centerY - totalTextHeight * 0.5f
            val firstBaselineY = startTopY - fm.ascent

            for (index in lines.indices) {
                val y = firstBaselineY + index * singleLineHeight
                canvas.drawText(lines[index], anchorX, y, paint)
            }
        }
    }

    private fun createConfiguredTextPaint(
        family: FontFamilyStyle,
        customFontPath: String?,
        weight: Int,
        isItalic: Boolean,
        fontSizePx: Float,
        letterSpacingEm: Float,
        textScaleX: Float,
        textColor: Int,
        opacity: Float,
        softnessPx: Float,
        align: TextAlignMode
    ): Paint {
        val alphaByte = (opacity.coerceIn(0.1f, 1f) * 255f).roundToInt().coerceIn(25, 255)
        val blendedColor = (alphaByte shl 24) or (textColor and 0x00FFFFFF)

        return Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = blendedColor
            textSize = fontSizePx
            letterSpacing = letterSpacingEm.coerceIn(-0.15f, 0.50f)
            this.textScaleX = textScaleX.coerceIn(0.60f, 1.50f)
            typeface = FontManager.resolveTypeface(family, customFontPath, weight, isItalic)
            textAlign = when (align) {
                TextAlignMode.LEFT -> Paint.Align.LEFT
                TextAlignMode.CENTER -> Paint.Align.CENTER
                TextAlignMode.RIGHT -> Paint.Align.RIGHT
            }
            if (softnessPx >= 0.25f) {
                maskFilter = BlurMaskFilter(softnessPx.coerceIn(0.25f, 2.5f), BlurMaskFilter.Blur.NORMAL)
            }
            applyFineStrokeWeightCompensation(this, weight, fontSizePx, customFontPath != null)
        }
    }

    /**
     * Provides smooth continuous stroke thickening for weights not natively differentiated by a
     * font file (e.g., API 24-27, custom single-weight TTFs, or extra-heavy 800-900 poster text).
     */
    internal fun applyFineStrokeWeightCompensation(
        paint: Paint,
        weight: Int,
        fontSizePx: Float,
        isCustomSingleWeightFont: Boolean
    ) {
        val extraWeight = when {
            isCustomSingleWeightFont && weight > 450 -> (weight - 400) / 500f
            Build.VERSION.SDK_INT < Build.VERSION_CODES.P && weight in 460..590 -> (weight - 400) / 600f
            weight >= 780 -> (weight - 700) / 450f
            else -> 0f
        }
        if (extraWeight > 0.02f) {
            paint.style = Paint.Style.FILL_AND_STROKE
            paint.strokeJoin = Paint.Join.ROUND
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeWidth = (fontSizePx * 0.045f * extraWeight).coerceIn(0.4f, fontSizePx * 0.09f)
        } else {
            paint.style = Paint.Style.FILL
            paint.strokeWidth = 0f
        }
    }
}
