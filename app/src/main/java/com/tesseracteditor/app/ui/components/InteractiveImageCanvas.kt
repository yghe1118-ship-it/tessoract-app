package com.tesseracteditor.app.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.tesseracteditor.app.model.EditableTextBlock
import com.tesseracteditor.app.ui.theme.AccentCyan
import com.tesseracteditor.app.ui.theme.AccentGreen
import com.tesseracteditor.app.ui.theme.StudioBackground
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private enum class ActiveDragMode {
    NONE,
    PAN_CANVAS,
    MOVE_SELECTED_BOX,
    RESIZE_SELECTED_BOX
}

data class CanvasTransform(
    val displayScale: Float,
    val originX: Float,
    val originY: Float
) {
    fun imageToScreen(x: Float, y: Float): Offset =
        Offset(originX + x * displayScale, originY + y * displayScale)

    fun screenToImage(offset: Offset): Offset =
        Offset((offset.x - originX) / displayScale, (offset.y - originY) / displayScale)
}

fun computeCanvasTransform(
    canvasWidth: Float,
    canvasHeight: Float,
    imageWidth: Float,
    imageHeight: Float,
    userScale: Float,
    userOffset: Offset
): CanvasTransform {
    if (canvasWidth <= 0f || canvasHeight <= 0f || imageWidth <= 0f || imageHeight <= 0f) {
        return CanvasTransform(1f, 0f, 0f)
    }
    val fitScale = min(canvasWidth / imageWidth, canvasHeight / imageHeight) * 0.96f
    val displayScale = (fitScale * userScale).coerceAtLeast(0.01f)
    val drawnW = imageWidth * displayScale
    val drawnH = imageHeight * displayScale
    val originX = (canvasWidth - drawnW) * 0.5f + userOffset.x
    val originY = (canvasHeight - drawnH) * 0.5f + userOffset.y
    return CanvasTransform(displayScale, originX, originY)
}

fun clampPanOffset(
    offset: Offset,
    canvasWidth: Float,
    canvasHeight: Float,
    imageWidth: Float,
    imageHeight: Float,
    userScale: Float
): Offset {
    if (canvasWidth <= 0f || canvasHeight <= 0f || imageWidth <= 0f || imageHeight <= 0f) {
        return Offset.Zero
    }
    val fitScale = min(canvasWidth / imageWidth, canvasHeight / imageHeight) * 0.96f
    val drawnW = imageWidth * fitScale * userScale
    val drawnH = imageHeight * fitScale * userScale
    val maxPanX = max(canvasWidth * 0.35f, drawnW * 0.55f)
    val maxPanY = max(canvasHeight * 0.35f, drawnH * 0.55f)
    return Offset(
        x = offset.x.coerceIn(-maxPanX, maxPanX),
        y = offset.y.coerceIn(-maxPanY, maxPanY)
    )
}

fun findHitBlock(
    blocks: List<EditableTextBlock>,
    imagePoint: Offset,
    slopPx: Float
): EditableTextBlock? {
    return blocks
        .filter { it.bounds.contains(imagePoint.x, imagePoint.y, slop = slopPx) }
        .minByOrNull { it.bounds.width * it.bounds.height }
}

@Composable
fun InteractiveImageCanvas(
    bitmap: Bitmap,
    blocks: List<EditableTextBlock>,
    selectedBlockId: String?,
    showOcrBoxes: Boolean,
    onBlockTapped: (EditableTextBlock) -> Unit,
    onEmptyTapped: () -> Unit,
    onBeginBoxGesture: () -> Unit,
    onDragSelectedBlock: (dxImage: Float, dyImage: Float) -> Unit,
    onResizeSelectedBlock: (dwImage: Float, dhImage: Float) -> Unit,
    onEndBoxGesture: () -> Unit,
    modifier: Modifier = Modifier
) {
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var userScale by remember { mutableFloatStateOf(1f) }
    var userOffset by remember { mutableStateOf(Offset.Zero) }
    var lastTapTimeMs by remember { mutableStateOf(0L) }
    var lastTapPos by remember { mutableStateOf(Offset.Zero) }

    LaunchedEffect(bitmap.width, bitmap.height) {
        userScale = 1f
        userOffset = Offset.Zero
    }

    val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }
    val latestBlocks by rememberUpdatedState(blocks)
    val latestSelectedId by rememberUpdatedState(selectedBlockId)
    val latestShowBoxes by rememberUpdatedState(showOcrBoxes)

    val transform = computeCanvasTransform(
        canvasWidth = canvasSize.width.toFloat(),
        canvasHeight = canvasSize.height.toFloat(),
        imageWidth = bitmap.width.toFloat(),
        imageHeight = bitmap.height.toFloat(),
        userScale = userScale,
        userOffset = userOffset
    )
    val latestTransform by rememberUpdatedState(transform)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(StudioBackground)
            .onSizeChanged { canvasSize = it }
            .pointerInput(bitmap.width, bitmap.height) {
                val handleRadiusPx = 28.dp.toPx()
                val touchSlopPx = 10.dp.toPx()
                val tapSlopImgPx = 12.dp.toPx()
                val doubleTapSlopPx = 42.dp.toPx()

                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val startScreenPos = down.position
                    var dragMode = ActiveDragMode.NONE
                    var movedDistance = 0f
                    var lastSinglePos = startScreenPos
                    var hadMultiTouch = false
                    var prevPointerCount = 1

                    val currentTransform = latestTransform
                    val selectedBlock = latestBlocks.firstOrNull { it.id == latestSelectedId }

                    if (latestShowBoxes && selectedBlock != null) {
                        val bottomRightScreen = currentTransform.imageToScreen(
                            selectedBlock.bounds.right,
                            selectedBlock.bounds.bottom
                        )
                        val distToHandle = hypot(
                            (startScreenPos.x - bottomRightScreen.x).toDouble(),
                            (startScreenPos.y - bottomRightScreen.y).toDouble()
                        ).toFloat()

                        if (distToHandle <= handleRadiusPx) {
                            dragMode = ActiveDragMode.RESIZE_SELECTED_BOX
                            onBeginBoxGesture()
                        } else {
                            val imgPt = currentTransform.screenToImage(startScreenPos)
                            val boxSlop = 8f / currentTransform.displayScale
                            if (selectedBlock.bounds.contains(imgPt.x, imgPt.y, slop = boxSlop)) {
                                dragMode = ActiveDragMode.MOVE_SELECTED_BOX
                                onBeginBoxGesture()
                            }
                        }
                    }

                    while (true) {
                        val event = awaitPointerEvent()
                        val pressedChanges = event.changes.filter { it.pressed }
                        if (pressedChanges.isEmpty()) break

                        if (pressedChanges.size >= 2) {
                            if (dragMode == ActiveDragMode.MOVE_SELECTED_BOX ||
                                dragMode == ActiveDragMode.RESIZE_SELECTED_BOX
                            ) {
                                onEndBoxGesture()
                            }
                            hadMultiTouch = true
                            prevPointerCount = pressedChanges.size
                            dragMode = ActiveDragMode.PAN_CANVAS
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            val nextScale = (userScale * zoomChange).coerceIn(0.8f, 6.0f)
                            userScale = nextScale
                            userOffset = clampPanOffset(
                                offset = userOffset + panChange,
                                canvasWidth = canvasSize.width.toFloat(),
                                canvasHeight = canvasSize.height.toFloat(),
                                imageWidth = bitmap.width.toFloat(),
                                imageHeight = bitmap.height.toFloat(),
                                userScale = nextScale
                            )
                            movedDistance += hypot(panChange.x, panChange.y) + 20f
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        } else {
                            val change = pressedChanges.first()
                            // Re-anchor smoothly when transitioning from 2 fingers back to 1 finger
                            if (prevPointerCount >= 2) {
                                lastSinglePos = change.position
                                prevPointerCount = 1
                                continue
                            }
                            val delta = change.position - lastSinglePos
                            lastSinglePos = change.position
                            movedDistance += hypot(delta.x, delta.y)

                            if (movedDistance > touchSlopPx) {
                                val t = latestTransform
                                when (dragMode) {
                                    ActiveDragMode.MOVE_SELECTED_BOX -> {
                                        onDragSelectedBlock(
                                            delta.x / t.displayScale,
                                            delta.y / t.displayScale
                                        )
                                        change.consume()
                                    }
                                    ActiveDragMode.RESIZE_SELECTED_BOX -> {
                                        onResizeSelectedBlock(
                                            delta.x / t.displayScale,
                                            delta.y / t.displayScale
                                        )
                                        change.consume()
                                    }
                                    ActiveDragMode.NONE, ActiveDragMode.PAN_CANVAS -> {
                                        dragMode = ActiveDragMode.PAN_CANVAS
                                        userOffset = clampPanOffset(
                                            offset = userOffset + delta,
                                            canvasWidth = canvasSize.width.toFloat(),
                                            canvasHeight = canvasSize.height.toFloat(),
                                            imageWidth = bitmap.width.toFloat(),
                                            imageHeight = bitmap.height.toFloat(),
                                            userScale = userScale
                                        )
                                        change.consume()
                                    }
                                }
                            }
                        }
                    }

                    if (dragMode == ActiveDragMode.MOVE_SELECTED_BOX ||
                        dragMode == ActiveDragMode.RESIZE_SELECTED_BOX
                    ) {
                        onEndBoxGesture()
                    }

                    if (!hadMultiTouch && movedDistance <= touchSlopPx) {
                        val now = System.currentTimeMillis()
                        val isDoubleTap = (now - lastTapTimeMs) <= 300L &&
                            hypot(
                                (startScreenPos.x - lastTapPos.x).toDouble(),
                                (startScreenPos.y - lastTapPos.y).toDouble()
                            ) <= doubleTapSlopPx

                        val t = latestTransform
                        val imgPt = t.screenToImage(startScreenPos)
                        val hit = if (latestShowBoxes) {
                            findHitBlock(
                                blocks = latestBlocks,
                                imagePoint = imgPt,
                                slopPx = tapSlopImgPx / t.displayScale
                            )
                        } else null

                        if (hit != null) {
                            lastTapTimeMs = 0L
                            onBlockTapped(hit)
                        } else if (isDoubleTap) {
                            lastTapTimeMs = 0L
                            if (userScale > 1.15f) {
                                userScale = 1f
                                userOffset = Offset.Zero
                            } else {
                                userScale = 2.2f
                            }
                        } else {
                            lastTapTimeMs = now
                            lastTapPos = startScreenPos
                            onEmptyTapped()
                        }
                    }
                }
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val t = transform
            val dstOffset = IntOffset(t.originX.roundToInt(), t.originY.roundToInt())
            val dstSize = IntSize(
                (bitmap.width * t.displayScale).roundToInt().coerceAtLeast(1),
                (bitmap.height * t.displayScale).roundToInt().coerceAtLeast(1)
            )

            drawImage(
                image = imageBitmap,
                dstOffset = dstOffset,
                dstSize = dstSize
            )

            if (!showOcrBoxes) return@Canvas

            val dashedEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)

            for (block in blocks) {
                val isSelected = block.id == selectedBlockId
                val topLeft = t.imageToScreen(block.bounds.left, block.bounds.top)
                val bottomRight = t.imageToScreen(block.bounds.right, block.bounds.bottom)
                val rectSize = Size(
                    (bottomRight.x - topLeft.x).coerceAtLeast(4f),
                    (bottomRight.y - topLeft.y).coerceAtLeast(4f)
                )

                val strokeColor = when {
                    isSelected -> AccentCyan
                    block.hasVisualEffect -> AccentGreen
                    else -> AccentCyan.copy(alpha = 0.65f)
                }

                val fillColor = when {
                    isSelected -> AccentCyan.copy(alpha = 0.14f)
                    block.hasVisualEffect -> AccentGreen.copy(alpha = 0.08f)
                    else -> Color.Transparent
                }

                if (fillColor != Color.Transparent) {
                    drawRoundRect(
                        color = fillColor,
                        topLeft = topLeft,
                        size = rectSize,
                        cornerRadius = CornerRadius(4.dp.toPx())
                    )
                }

                drawRoundRect(
                    color = strokeColor,
                    topLeft = topLeft,
                    size = rectSize,
                    cornerRadius = CornerRadius(4.dp.toPx()),
                    style = Stroke(
                        width = if (isSelected) 2.5.dp.toPx() else 1.3.dp.toPx(),
                        pathEffect = if (!isSelected && !block.hasVisualEffect) dashedEffect else null
                    )
                )

                if (isSelected) {
                    drawCircle(
                        color = Color.White,
                        radius = 8.dp.toPx(),
                        center = bottomRight
                    )
                    drawCircle(
                        color = AccentCyan,
                        radius = 6.dp.toPx(),
                        center = bottomRight
                    )
                }
            }
        }
    }
}
