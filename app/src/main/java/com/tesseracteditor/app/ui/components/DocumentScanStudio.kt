package com.tesseracteditor.app.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.CropRotate
import androidx.compose.material.icons.filled.FilterVintage
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.tesseracteditor.app.imaging.DocumentQuad
import com.tesseracteditor.app.imaging.DocumentScanner
import com.tesseracteditor.app.imaging.ScanFilterMode
import com.tesseracteditor.app.ui.theme.AccentCyan
import com.tesseracteditor.app.ui.theme.StudioBackground
import com.tesseracteditor.app.ui.theme.StudioBorder
import com.tesseracteditor.app.ui.theme.StudioSurface
import com.tesseracteditor.app.ui.theme.TextPrimary
import com.tesseracteditor.app.ui.theme.TextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private enum class ScanStudioTab(val label: String) {
    CROP("四角拉正"),
    FILTER("扫描滤镜")
}

private enum class DragHandleType {
    NONE,
    CORNER,
    EDGE
}

@Composable
fun DocumentScanStudio(
    rawBitmap: Bitmap,
    initialQuad: DocumentQuad,
    initialFilter: ScanFilterMode,
    initialBrightness: Float,
    initialContrast: Float,
    isApplying: Boolean,
    onRotate90: () -> Unit,
    onApply: (DocumentQuad, ScanFilterMode, Float, Float) -> Unit,
    onCancel: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var activeTab by remember { mutableStateOf(ScanStudioTab.CROP) }
    var quad by remember(rawBitmap, initialQuad) { mutableStateOf(initialQuad) }
    var filterMode by remember { mutableStateOf(initialFilter) }
    var brightness by remember { mutableFloatStateOf(initialBrightness) }
    var contrast by remember { mutableFloatStateOf(initialContrast) }
    var isAutoDetecting by remember { mutableStateOf(false) }

    // Screen-sized display copy (max 1600px) built once off-main-thread so 12MP photos
    // render and drag at locked 60–120fps with zero per-frame bitmap allocations.
    var displayBitmap by remember(rawBitmap) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(rawBitmap) {
        val scaled = withContext(Dispatchers.Default) {
            val maxEdge = 1600
            val scale = min(1f, maxEdge.toFloat() / max(rawBitmap.width, rawBitmap.height).toFloat())
            if (scale < 0.96f) {
                Bitmap.createScaledBitmap(
                    rawBitmap,
                    max(32, (rawBitmap.width * scale).roundToInt()),
                    max(32, (rawBitmap.height * scale).roundToInt()),
                    true
                )
            } else {
                rawBitmap
            }
        }
        displayBitmap = scaled
    }

    // Downscaled preview source for instant live filter switching (with slight debounce on sliders)
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var isRenderingPreview by remember { mutableStateOf(false) }

    LaunchedEffect(activeTab, rawBitmap, quad, filterMode, brightness, contrast) {
        if (activeTab != ScanStudioTab.FILTER) return@LaunchedEffect
        isRenderingPreview = true
        delay(35L)
        val generated = withContext(Dispatchers.Default) {
            val maxPrev = 960
            val scale = min(1f, maxPrev.toFloat() / max(rawBitmap.width, rawBitmap.height).toFloat())
            val smallSrc = if (scale < 0.99f) {
                Bitmap.createScaledBitmap(
                    rawBitmap,
                    max(32, (rawBitmap.width * scale).roundToInt()),
                    max(32, (rawBitmap.height * scale).roundToInt()),
                    true
                )
            } else {
                rawBitmap
            }
            val warped = DocumentScanner.warpPerspective(smallSrc, quad)
            val enhanced = DocumentScanner.applyEnhancement(warped, filterMode, brightness, contrast)
            if (warped !== smallSrc && warped !== enhanced && !warped.isRecycled) warped.recycle()
            if (smallSrc !== rawBitmap && !smallSrc.isRecycled) smallSrc.recycle()
            enhanced
        }
        previewBitmap = generated
        isRenderingPreview = false
    }

    Surface(
        color = StudioBackground,
        modifier = Modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(StudioSurface)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(onClick = onCancel, enabled = !isApplying) {
                    Icon(Icons.Default.Close, contentDescription = "取消", tint = TextPrimary)
                }
                Text(
                    text = "文档扫描与增强",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary
                )
                Button(
                    onClick = { onApply(quad, filterMode, brightness, contrast) },
                    enabled = !isApplying
                ) {
                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("应用并识别")
                }
            }

            // Tab switcher
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(StudioSurface)
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FilterChip(
                    selected = activeTab == ScanStudioTab.CROP,
                    onClick = { activeTab = ScanStudioTab.CROP },
                    leadingIcon = { Icon(Icons.Default.CropFree, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text(ScanStudioTab.CROP.label) },
                    modifier = Modifier.weight(1f)
                )
                FilterChip(
                    selected = activeTab == ScanStudioTab.FILTER,
                    onClick = { activeTab = ScanStudioTab.FILTER },
                    leadingIcon = { Icon(Icons.Default.FilterVintage, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text("${ScanStudioTab.FILTER.label} · ${filterMode.label}") },
                    modifier = Modifier.weight(1f)
                )
            }

            // Center viewport
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(12.dp),
                contentAlignment = Alignment.Center
            ) {
                if (activeTab == ScanStudioTab.CROP) {
                    val activeDisplayBmp = displayBitmap ?: rawBitmap
                    QuadCornerEditorCanvas(
                        bitmap = activeDisplayBmp,
                        quad = quad,
                        onQuadChange = { quad = it }
                    )
                } else {
                    val bmp = previewBitmap
                    if (bmp != null && !bmp.isRecycled) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "扫描滤镜实时预览",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    if (isRenderingPreview) {
                        CircularProgressIndicator(
                            color = AccentCyan,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(10.dp)
                                .size(24.dp),
                            strokeWidth = 2.5.dp
                        )
                    }
                }

                if (isApplying) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.6f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = StudioSurface
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 24.dp, vertical = 18.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                                Text("正在透视拉正并增强画质…")
                            }
                        }
                    }
                }
            }

            // Bottom control panel
            Surface(
                color = StudioSurface,
                border = BorderStroke(1.dp, StudioBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (activeTab == ScanStudioTab.CROP) {
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "拖动四个角点或四条边中点对齐纸张边缘，支持大角度斜拍透视拉正",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    if (!isAutoDetecting) {
                                        isAutoDetecting = true
                                        scope.launch {
                                            val detected = withContext(Dispatchers.Default) {
                                                DocumentScanner.detectDocumentQuad(rawBitmap)
                                            }
                                            quad = detected
                                            isAutoDetecting = false
                                        }
                                    }
                                },
                                enabled = !isAutoDetecting && !isApplying,
                                modifier = Modifier.weight(1f)
                            ) {
                                if (isAutoDetecting) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Icon(Icons.Default.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                                }
                                Spacer(Modifier.width(4.dp))
                                Text("自动检测", maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = { quad = DocumentQuad.FULL_IMAGE },
                                enabled = !isApplying,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Fullscreen, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("全图", maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = onRotate90,
                                enabled = !isApplying,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.CropRotate, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("旋转90°", maxLines = 1)
                            }
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ScanFilterMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = filterMode == mode,
                                    onClick = { filterMode = mode },
                                    label = { Text(mode.label) }
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "亮度：${brightness.roundToInt()}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary
                                )
                                Slider(
                                    value = brightness,
                                    onValueChange = { brightness = it },
                                    valueRange = -40f..40f
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "对比度：${(contrast * 100).roundToInt()}%",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary
                                )
                                Slider(
                                    value = contrast,
                                    onValueChange = { contrast = it },
                                    valueRange = 0.70f..1.60f
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * High-FPS (60–120Hz) interactive 8-handle quadrilateral editor (4 corners + 4 edge midpoints):
 * - Stable pointerInput keyed ONLY on [bitmap] (reads latest quad/size via rememberUpdatedState,
 *   so dragging NEVER cancels/restarts the gesture coroutine).
 * - Zero-allocation magnifier loupe drawn directly inside the Canvas via drawImage(srcOffset, srcSize)
 *   from the already GPU-uploaded ImageBitmap, automatically docking on the opposite side of the finger.
 */
@Composable
private fun QuadCornerEditorCanvas(
    bitmap: Bitmap,
    quad: DocumentQuad,
    onQuadChange: (DocumentQuad) -> Unit
) {
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    var activeHandleType by remember { mutableStateOf(DragHandleType.NONE) }
    var activeHandleIndex by remember { mutableIntStateOf(-1) }
    val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }

    val latestQuad by rememberUpdatedState(quad)
    val latestBoxSize by rememberUpdatedState(boxSize)
    val latestOnQuadChange by rememberUpdatedState(onQuadChange)

    fun computeMetrics(size: IntSize): FloatArray {
        if (size.width <= 0 || size.height <= 0 || bitmap.width <= 0 || bitmap.height <= 0) {
            return floatArrayOf(1f, 1f, 0f, 0f)
        }
        val fitScale = min(
            size.width.toFloat() / bitmap.width.toFloat(),
            size.height.toFloat() / bitmap.height.toFloat()
        ) * 0.94f
        val drawnW = max(1f, bitmap.width * fitScale)
        val drawnH = max(1f, bitmap.height * fitScale)
        val originX = (size.width - drawnW) * 0.5f
        val originY = (size.height - drawnH) * 0.5f
        return floatArrayOf(drawnW, drawnH, originX, originY)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { boxSize = it }
            .pointerInput(bitmap) {
                val cornerHitRadiusPx = 48.dp.toPx()
                val edgeHitRadiusPx = 36.dp.toPx()

                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val m = computeMetrics(latestBoxSize)
                    val drawnW = m[0]; val drawnH = m[1]; val originX = m[2]; val originY = m[3]

                    fun n2s(nx: Float, ny: Float) = Offset(originX + nx * drawnW, originY + ny * drawnH)
                    fun s2n(pt: Offset): Pair<Float, Float> =
                        ((pt.x - originX) / drawnW).coerceIn(0f, 1f) to
                            ((pt.y - originY) / drawnH).coerceIn(0f, 1f)

                    val startQuad = latestQuad
                    var pickedType = DragHandleType.NONE
                    var pickedIdx = -1
                    var bestDist = Float.MAX_VALUE

                    // 1. Corners have priority
                    for (i in 0..3) {
                        val (cx, cy) = startQuad.corner(i)
                        val pt = n2s(cx, cy)
                        val d = hypot((down.position.x - pt.x).toDouble(), (down.position.y - pt.y).toDouble()).toFloat()
                        if (d < cornerHitRadiusPx && d < bestDist) {
                            bestDist = d
                            pickedType = DragHandleType.CORNER
                            pickedIdx = i
                        }
                    }

                    // 2. Fall back to edge midpoint handles
                    if (pickedType == DragHandleType.NONE) {
                        for (e in 0..3) {
                            val (mx, my) = startQuad.edgeMidpoint(e)
                            val pt = n2s(mx, my)
                            val d = hypot((down.position.x - pt.x).toDouble(), (down.position.y - pt.y).toDouble()).toFloat()
                            if (d < edgeHitRadiusPx && d < bestDist) {
                                bestDist = d
                                pickedType = DragHandleType.EDGE
                                pickedIdx = e
                            }
                        }
                    }

                    activeHandleType = pickedType
                    activeHandleIndex = pickedIdx

                    if (pickedType == DragHandleType.NONE) {
                        // Still consume until up so we exit cleanly
                        do {
                            val ev = awaitPointerEvent()
                        } while (ev.changes.any { it.pressed })
                        return@awaitEachGesture
                    }

                    down.consume()
                    var currentQuad = startQuad
                    var lastPos = down.position

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id }
                            ?: event.changes.firstOrNull { it.pressed }
                            ?: break
                        if (!change.pressed) break

                        val pos = change.position
                        if (pos != lastPos) {
                            val candidate = when (pickedType) {
                                DragHandleType.CORNER -> {
                                    val (nx, ny) = s2n(pos)
                                    currentQuad.withCorner(pickedIdx, nx, ny)
                                }
                                DragHandleType.EDGE -> {
                                    val dx = (pos.x - lastPos.x) / drawnW
                                    val dy = (pos.y - lastPos.y) / drawnH
                                    currentQuad.withEdgeTranslated(pickedIdx, dx, dy)
                                }
                                DragHandleType.NONE -> currentQuad
                            }
                            if (candidate.isStrictlyConvex(minArea = 0.015f)) {
                                currentQuad = candidate
                                latestOnQuadChange(currentQuad)
                            }
                            lastPos = pos
                        }
                        change.consume()
                    }

                    activeHandleType = DragHandleType.NONE
                    activeHandleIndex = -1
                }
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (size.width <= 0f || size.height <= 0f || bitmap.width <= 0 || bitmap.height <= 0) return@Canvas
            val fitScale = min(size.width / bitmap.width.toFloat(), size.height / bitmap.height.toFloat()) * 0.94f
            val drawnW = max(1f, bitmap.width * fitScale)
            val drawnH = max(1f, bitmap.height * fitScale)
            val originX = (size.width - drawnW) * 0.5f
            val originY = (size.height - drawnH) * 0.5f

            fun n2s(nx: Float, ny: Float) = Offset(originX + nx * drawnW, originY + ny * drawnH)

            val dstOffset = IntOffset(originX.roundToInt(), originY.roundToInt())
            val dstSize = IntSize(drawnW.roundToInt().coerceAtLeast(1), drawnH.roundToInt().coerceAtLeast(1))
            drawImage(image = imageBitmap, dstOffset = dstOffset, dstSize = dstSize)

            val p0 = n2s(quad.topLeftX, quad.topLeftY)
            val p1 = n2s(quad.topRightX, quad.topRightY)
            val p2 = n2s(quad.bottomRightX, quad.bottomRightY)
            val p3 = n2s(quad.bottomLeftX, quad.bottomLeftY)

            val polyPath = Path().apply {
                moveTo(p0.x, p0.y)
                lineTo(p1.x, p1.y)
                lineTo(p2.x, p2.y)
                lineTo(p3.x, p3.y)
                close()
            }

            // Dim region outside the selected quad (CamScanner-style focus mask)
            clipPath(path = polyPath, clipOp = ClipOp.Difference) {
                drawRect(
                    color = Color.Black.copy(alpha = 0.45f),
                    topLeft = Offset(originX, originY),
                    size = Size(drawnW, drawnH)
                )
            }

            // Quad border
            drawPath(path = polyPath, color = AccentCyan, style = Stroke(width = 2.5.dp.toPx()))

            // Edge midpoint handles (pill bars)
            val pts = listOf(p0, p1, p2, p3)
            for (e in 0..3) {
                val a = pts[e]
                val b = pts[(e + 1) % 4]
                val mid = Offset((a.x + b.x) * 0.5f, (a.y + b.y) * 0.5f)
                val edgeLen = hypot((b.x - a.x).toDouble(), (b.y - a.y).toDouble()).toFloat()
                if (edgeLen > 36f) {
                    val ux = (b.x - a.x) / edgeLen
                    val uy = (b.y - a.y) / edgeLen
                    val halfBar = 10.dp.toPx()
                    val isActiveEdge = activeHandleType == DragHandleType.EDGE && activeHandleIndex == e
                    drawLine(
                        color = Color.White,
                        start = Offset(mid.x - ux * halfBar, mid.y - uy * halfBar),
                        end = Offset(mid.x + ux * halfBar, mid.y + uy * halfBar),
                        strokeWidth = (if (isActiveEdge) 8 else 6).dp.toPx(),
                        cap = StrokeCap.Round
                    )
                    drawLine(
                        color = AccentCyan,
                        start = Offset(mid.x - ux * halfBar, mid.y - uy * halfBar),
                        end = Offset(mid.x + ux * halfBar, mid.y + uy * halfBar),
                        strokeWidth = (if (isActiveEdge) 4.5f else 3.2f).dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
            }

            // Corner handles
            pts.forEachIndexed { idx, pt ->
                val active = activeHandleType == DragHandleType.CORNER && idx == activeHandleIndex
                drawCircle(
                    color = Color.White,
                    radius = (if (active) 14 else 11).dp.toPx(),
                    center = pt
                )
                drawCircle(
                    color = AccentCyan,
                    radius = (if (active) 10 else 8).dp.toPx(),
                    center = pt
                )
            }

            // Zero-allocation GPU magnifier loupe drawn directly from imageBitmap (no Bitmap.createBitmap!)
            if (activeHandleType != DragHandleType.NONE && activeHandleIndex in 0..3) {
                val (nx, ny) = if (activeHandleType == DragHandleType.CORNER) {
                    quad.corner(activeHandleIndex)
                } else {
                    quad.edgeMidpoint(activeHandleIndex)
                }
                val loupePx = 104.dp.toPx()
                val padPx = 10.dp.toPx()
                // Auto-dock loupe on the opposite side of the active corner so it never hides the finger
                val dockRight = nx < 0.45f && ny < 0.45f
                val loupeLeft = if (dockRight) size.width - loupePx - padPx else padPx
                val loupeTop = padPx
                val loupeRect = Rect(loupeLeft, loupeTop, loupeLeft + loupePx, loupeTop + loupePx)
                val cornerRad = 16.dp.toPx()
                val loupeClip = Path().apply {
                    addRoundRect(RoundRect(loupeRect, CornerRadius(cornerRad, cornerRad)))
                }

                val cropSize = max(48, (min(bitmap.width, bitmap.height) * 0.14f).roundToInt())
                val halfCrop = cropSize / 2
                val cx = (nx * bitmap.width).roundToInt().coerceIn(0, bitmap.width - 1)
                val cy = (ny * bitmap.height).roundToInt().coerceIn(0, bitmap.height - 1)
                val srcLeft = (cx - halfCrop).coerceIn(0, max(0, bitmap.width - cropSize))
                val srcTop = (cy - halfCrop).coerceIn(0, max(0, bitmap.height - cropSize))
                val srcW = min(cropSize, bitmap.width - srcLeft).coerceAtLeast(1)
                val srcH = min(cropSize, bitmap.height - srcTop).coerceAtLeast(1)

                clipPath(loupeClip) {
                    drawImage(
                        image = imageBitmap,
                        srcOffset = IntOffset(srcLeft, srcTop),
                        srcSize = IntSize(srcW, srcH),
                        dstOffset = IntOffset(loupeLeft.roundToInt(), loupeTop.roundToInt()),
                        dstSize = IntSize(loupePx.roundToInt(), loupePx.roundToInt())
                    )
                    // Exact crosshair mapped to actual corner position inside the cropped window
                    val relX = ((cx - srcLeft).toFloat() / srcW.toFloat()).coerceIn(0f, 1f)
                    val relY = ((cy - srcTop).toFloat() / srcH.toFloat()).coerceIn(0f, 1f)
                    val crossX = loupeLeft + relX * loupePx
                    val crossY = loupeTop + relY * loupePx
                    val arm = 14.dp.toPx()
                    drawLine(Color.Black.copy(alpha = 0.5f), Offset(crossX - arm, crossY), Offset(crossX + arm, crossY), strokeWidth = 3.5f)
                    drawLine(Color.Black.copy(alpha = 0.5f), Offset(crossX, crossY - arm), Offset(crossX, crossY + arm), strokeWidth = 3.5f)
                    drawLine(AccentCyan, Offset(crossX - arm, crossY), Offset(crossX + arm, crossY), strokeWidth = 2f)
                    drawLine(AccentCyan, Offset(crossX, crossY - arm), Offset(crossX, crossY + arm), strokeWidth = 2f)
                }
                drawPath(path = loupeClip, color = AccentCyan, style = Stroke(width = 2.dp.toPx()))
            }
        }
    }
}
