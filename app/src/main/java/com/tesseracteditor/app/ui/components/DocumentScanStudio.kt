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
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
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
import com.tesseracteditor.app.ui.theme.StudioSurfaceElevated
import com.tesseracteditor.app.ui.theme.TextPrimary
import com.tesseracteditor.app.ui.theme.TextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private enum class ScanStudioTab(val label: String) {
    CROP("四角拉正"),
    FILTER("扫描滤镜")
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
    var activeTab by remember { mutableStateOf(ScanStudioTab.CROP) }
    var quad by remember(rawBitmap, initialQuad) { mutableStateOf(initialQuad) }
    var filterMode by remember { mutableStateOf(initialFilter) }
    var brightness by remember { mutableFloatStateOf(initialBrightness) }
    var contrast by remember { mutableFloatStateOf(initialContrast) }

    // Downscaled preview source for instant (<60ms) live filter switching
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var isRenderingPreview by remember { mutableStateOf(false) }

    LaunchedEffect(activeTab, rawBitmap, quad, filterMode, brightness, contrast) {
        if (activeTab != ScanStudioTab.FILTER) return@LaunchedEffect
        isRenderingPreview = true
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
                    QuadCornerEditorCanvas(
                        bitmap = rawBitmap,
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
                            text = "拖动四个角点对齐纸张边缘，可自动透视拉正斜拍文档",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { quad = DocumentScanner.detectDocumentQuad(rawBitmap) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("自动检测", maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = { quad = DocumentQuad.FULL_IMAGE },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Fullscreen, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("全图", maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = onRotate90,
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

@Composable
private fun QuadCornerEditorCanvas(
    bitmap: Bitmap,
    quad: DocumentQuad,
    onQuadChange: (DocumentQuad) -> Unit
) {
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    var activeCornerIndex by remember { mutableIntStateOf(-1) }
    val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }

    val fitScale = if (boxSize.width > 0 && boxSize.height > 0 && bitmap.width > 0 && bitmap.height > 0) {
        min(boxSize.width.toFloat() / bitmap.width.toFloat(), boxSize.height.toFloat() / bitmap.height.toFloat()) * 0.94f
    } else 1f
    val drawnW = bitmap.width * fitScale
    val drawnH = bitmap.height * fitScale
    val originX = (boxSize.width - drawnW) * 0.5f
    val originY = (boxSize.height - drawnH) * 0.5f

    fun normToScreen(nx: Float, ny: Float): Offset =
        Offset(originX + nx * drawnW, originY + ny * drawnH)

    fun screenToNorm(pt: Offset): Pair<Float, Float> {
        val nx = ((pt.x - originX) / max(1f, drawnW)).coerceIn(0f, 1f)
        val ny = ((pt.y - originY) / max(1f, drawnH)).coerceIn(0f, 1f)
        return nx to ny
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { boxSize = it }
            .pointerInput(bitmap, quad, boxSize) {
                val hitRadiusPx = 42.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    var picked = -1
                    var bestDist = Float.MAX_VALUE
                    for (i in 0..3) {
                        val (cx, cy) = quad.corner(i)
                        val pt = normToScreen(cx, cy)
                        val d = hypot((down.position.x - pt.x).toDouble(), (down.position.y - pt.y).toDouble()).toFloat()
                        if (d < hitRadiusPx && d < bestDist) {
                            bestDist = d
                            picked = i
                        }
                    }
                    activeCornerIndex = picked
                    var currentQuad = quad

                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.firstOrNull { it.pressed } ?: break
                        if (picked >= 0) {
                            val (nx, ny) = screenToNorm(pressed.position)
                            currentQuad = currentQuad.withCorner(picked, nx, ny)
                            onQuadChange(currentQuad)
                            pressed.consume()
                        }
                    }
                    activeCornerIndex = -1
                }
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val dstOffset = IntOffset(originX.roundToInt(), originY.roundToInt())
            val dstSize = IntSize(drawnW.roundToInt().coerceAtLeast(1), drawnH.roundToInt().coerceAtLeast(1))
            drawImage(image = imageBitmap, dstOffset = dstOffset, dstSize = dstSize)

            val p0 = normToScreen(quad.topLeftX, quad.topLeftY)
            val p1 = normToScreen(quad.topRightX, quad.topRightY)
            val p2 = normToScreen(quad.bottomRightX, quad.bottomRightY)
            val p3 = normToScreen(quad.bottomLeftX, quad.bottomLeftY)

            val polyPath = Path().apply {
                moveTo(p0.x, p0.y)
                lineTo(p1.x, p1.y)
                lineTo(p2.x, p2.y)
                lineTo(p3.x, p3.y)
                close()
            }
            drawPath(path = polyPath, color = AccentCyan.copy(alpha = 0.14f))
            drawPath(path = polyPath, color = AccentCyan, style = Stroke(width = 2.5.dp.toPx()))

            listOf(p0, p1, p2, p3).forEachIndexed { idx, pt ->
                val active = idx == activeCornerIndex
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
        }

        // Corner magnifier loupe while dragging so the user's finger never blocks exact corner placement
        if (activeCornerIndex in 0..3) {
            val (nx, ny) = quad.corner(activeCornerIndex)
            val cropSize = max(48, (min(bitmap.width, bitmap.height) * 0.14f).roundToInt())
            val cx = (nx * bitmap.width).roundToInt().coerceIn(0, bitmap.width - 1)
            val cy = (ny * bitmap.height).roundToInt().coerceIn(0, bitmap.height - 1)
            val left = (cx - cropSize / 2).coerceIn(0, max(0, bitmap.width - cropSize))
            val top = (cy - cropSize / 2).coerceIn(0, max(0, bitmap.height - cropSize))
            val cw = min(cropSize, bitmap.width - left).coerceAtLeast(1)
            val ch = min(cropSize, bitmap.height - top).coerceAtLeast(1)

            val loupeBmp = remember(bitmap, left, top, cw, ch) {
                Bitmap.createBitmap(bitmap, left, top, cw, ch)
            }

            Surface(
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(2.dp, AccentCyan),
                color = StudioSurfaceElevated,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp)
                    .size(96.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Image(
                        bitmap = loupeBmp.asImageBitmap(),
                        contentDescription = "角点放大镜",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    // Crosshair center
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val mid = Offset(size.width * 0.5f, size.height * 0.5f)
                        drawLine(AccentCyan, Offset(mid.x - 14f, mid.y), Offset(mid.x + 14f, mid.y), strokeWidth = 2f)
                        drawLine(AccentCyan, Offset(mid.x, mid.y - 14f), Offset(mid.x, mid.y + 14f), strokeWidth = 2f)
                    }
                }
            }
        }
    }
}
