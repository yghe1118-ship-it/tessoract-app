package com.tesseracteditor.app.ui.components

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatAlignLeft
import androidx.compose.material.icons.automirrored.filled.FormatAlignRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Colorize
import androidx.compose.material.icons.filled.Compare
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FormatAlignCenter
import androidx.compose.material.icons.filled.FormatItalic
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.tesseracteditor.app.imaging.ImageRenderer
import com.tesseracteditor.app.model.CustomFontInfo
import com.tesseracteditor.app.model.EditableTextBlock
import com.tesseracteditor.app.model.EraseMode
import com.tesseracteditor.app.model.FontFamilyStyle
import com.tesseracteditor.app.model.TextAlignMode
import com.tesseracteditor.app.ui.theme.AccentAmber
import com.tesseracteditor.app.ui.theme.AccentCyan
import com.tesseracteditor.app.ui.theme.StudioBackground
import com.tesseracteditor.app.ui.theme.StudioBorder
import com.tesseracteditor.app.ui.theme.StudioSurface
import com.tesseracteditor.app.ui.theme.StudioSurfaceElevated
import com.tesseracteditor.app.ui.theme.TextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private enum class EyedropperTarget {
    NONE,
    TEXT_COLOR,
    BG_COLOR
}

private val PRESET_TEXT_COLORS = listOf(
    0xFF0F172A.toInt(), // Slate 900
    0xFFFFFFFF.toInt(), // White
    0xFF334155.toInt(), // Slate 700
    0xFFDC2626.toInt(), // Red
    0xFF2563EB.toInt(), // Blue
    0xFF16A34A.toInt(), // Green
    0xFFD97706.toInt(), // Amber
    0xFF7C3AED.toInt(), // Purple
    0xFF0891B2.toInt()  // Cyan
)

private val PRESET_BG_COLORS = listOf(
    0xFFFFFFFF.toInt(),
    0xFFF8FAFC.toInt(),
    0xFFF1F5F9.toInt(),
    0xFFFEF2F2.toInt(),
    0xFFFEF9C3.toInt(),
    0xFF0F172A.toInt(),
    0xFF1E3A8A.toInt(),
    0xFF000000.toInt()
)

private fun weightLabel(weight: Int): String = when {
    weight <= 250 -> "极细 ($weight)"
    weight <= 350 -> "细体 ($weight)"
    weight <= 450 -> "常规 ($weight)"
    weight <= 550 -> "中等 ($weight)"
    weight <= 650 -> "半粗 ($weight)"
    weight <= 750 -> "粗体 ($weight)"
    weight <= 850 -> "特粗 ($weight)"
    else -> "极粗 ($weight)"
}

private fun formatHexColor(argb: Int): String =
    String.format(Locale.US, "#%06X", argb and 0x00FFFFFF)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TextBlockEditSheet(
    block: EditableTextBlock,
    originalBitmap: Bitmap?,
    customFonts: List<CustomFontInfo>,
    onImportCustomFont: () -> Unit,
    onApply: (EditableTextBlock) -> Unit,
    onResetOrDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var editedText by remember(block.id) { mutableStateOf(block.editedText) }
    var eraseMode by remember(block.id) { mutableStateOf(block.eraseMode) }
    var textColor by remember(block.id) { mutableIntStateOf(block.textColor) }
    var backgroundColor by remember(block.id) { mutableIntStateOf(block.backgroundColor) }
    var fontSizePx by remember(block.id) { mutableFloatStateOf(block.fontSizePx) }
    var fontFamily by remember(block.id) { mutableStateOf(block.fontFamily) }
    var customFontPath by remember(block.id, block.customFontPath) { mutableStateOf(block.customFontPath) }
    var fontWeight by remember(block.id) { mutableIntStateOf(block.effectiveWeight) }
    var letterSpacingEm by remember(block.id) { mutableFloatStateOf(block.letterSpacingEm) }
    var textScaleX by remember(block.id) { mutableFloatStateOf(block.textScaleX) }
    var rotationDeg by remember(block.id) { mutableFloatStateOf(block.rotationDeg) }
    var textSoftnessPx by remember(block.id) { mutableFloatStateOf(block.textSoftnessPx) }
    var textOpacity by remember(block.id) { mutableFloatStateOf(block.textOpacity) }
    var autoFit by remember(block.id) { mutableStateOf(block.autoFitText) }
    var isItalic by remember(block.id) { mutableStateOf(block.isItalic) }
    var align by remember(block.id) { mutableStateOf(block.align) }

    var showAdvancedTypography by remember(block.id) { mutableStateOf(false) }
    var previewOriginalOnly by remember(block.id) { mutableStateOf(false) }
    var eyedropperTarget by remember(block.id) { mutableStateOf(EyedropperTarget.NONE) }
    var previewResult by remember(block.id) { mutableStateOf<ImageRenderer.CropPreviewResult?>(null) }
    var previewContainerSize by remember { mutableStateOf(IntSize.Zero) }

    val draftBlock = block.copy(
        editedText = editedText,
        eraseMode = eraseMode,
        textColor = textColor,
        backgroundColor = backgroundColor,
        fontSizePx = fontSizePx,
        fontFamily = fontFamily,
        customFontPath = customFontPath,
        fontWeight = fontWeight,
        letterSpacingEm = letterSpacingEm,
        textScaleX = textScaleX,
        rotationDeg = rotationDeg,
        textSoftnessPx = textSoftnessPx,
        textOpacity = textOpacity,
        autoFitText = autoFit,
        isBold = fontWeight >= 650,
        isItalic = isItalic,
        align = align,
        isModified = true
    )

    // When eyedropper is active, show raw original pixels so user picks true original colors!
    val showOriginalInCrop = previewOriginalOnly || eyedropperTarget != EyedropperTarget.NONE

    LaunchedEffect(originalBitmap, draftBlock, showOriginalInCrop) {
        if (originalBitmap == null || originalBitmap.isRecycled) {
            previewResult = null
            return@LaunchedEffect
        }
        val rendered = withContext(Dispatchers.Default) {
            if (showOriginalInCrop) {
                ImageRenderer.renderCropPreviewWithOrigin(
                    originalBitmap,
                    draftBlock.copy(eraseMode = EraseMode.TRANSPARENT, editedText = "")
                )
            } else {
                ImageRenderer.renderCropPreviewWithOrigin(originalBitmap, draftBlock)
            }
        }
        previewResult = rendered
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = StudioSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (block.isCustom) "编辑新增文字" else "修改图片文字",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                if (!block.isCustom) {
                    Text(
                        text = "自动识别：${block.fontFamily.label} · 字重 ${block.fontWeight}",
                        style = MaterialTheme.typography.labelSmall,
                        color = AccentCyan
                    )
                }
            }

            // Live real-time cropped comparison preview + Tap-to-Sample Eyedropper
            val res = previewResult
            if (res != null && !res.bitmap.isRecycled) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = StudioBackground,
                    border = BorderStroke(
                        width = if (eyedropperTarget != EyedropperTarget.NONE) 1.8.dp else 1.dp,
                        color = if (eyedropperTarget != EyedropperTarget.NONE) AccentAmber else StudioBorder
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(StudioSurfaceElevated)
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = when (eyedropperTarget) {
                                    EyedropperTarget.TEXT_COLOR -> "吸管模式：轻点下方原图取【文字色】"
                                    EyedropperTarget.BG_COLOR -> "吸管模式：轻点下方原图取【背景色】"
                                    EyedropperTarget.NONE -> if (previewOriginalOnly) "实时预览：原图区域" else "实时局部预览（与周围原字对比）"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (eyedropperTarget != EyedropperTarget.NONE) AccentAmber
                                else if (previewOriginalOnly) AccentCyan else TextSecondary
                            )
                            TextButton(
                                onClick = {
                                    eyedropperTarget = EyedropperTarget.NONE
                                    previewOriginalOnly = !previewOriginalOnly
                                },
                                modifier = Modifier.height(28.dp)
                            ) {
                                Icon(Icons.Default.Compare, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = if (previewOriginalOnly) "看改字效果" else "对比原图",
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }

                        Image(
                            bitmap = res.bitmap.asImageBitmap(),
                            contentDescription = "实时文字替换预览",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 72.dp, max = 152.dp)
                                .padding(6.dp)
                                .onSizeChanged { previewContainerSize = it }
                                .pointerInput(res, eyedropperTarget, previewContainerSize) {
                                    detectTapGestures { tapOffset ->
                                        if (eyedropperTarget == EyedropperTarget.NONE) return@detectTapGestures
                                        val orig = originalBitmap ?: return@detectTapGestures
                                        if (orig.isRecycled || previewContainerSize.width <= 0 || previewContainerSize.height <= 0) {
                                            return@detectTapGestures
                                        }
                                        val bmpW = res.bitmap.width.toFloat()
                                        val bmpH = res.bitmap.height.toFloat()
                                        val viewW = previewContainerSize.width.toFloat()
                                        val viewH = previewContainerSize.height.toFloat()
                                        val scale = min(viewW / bmpW, viewH / bmpH)
                                        val drawnW = bmpW * scale
                                        val drawnH = bmpH * scale
                                        val offX = (viewW - drawnW) * 0.5f
                                        val offY = (viewH - drawnH) * 0.5f
                                        val localX = ((tapOffset.x - offX) / scale).roundToInt().coerceIn(0, res.bitmap.width - 1)
                                        val localY = ((tapOffset.y - offY) / scale).roundToInt().coerceIn(0, res.bitmap.height - 1)
                                        val imgX = (res.cropLeft + localX).coerceIn(0, orig.width - 1)
                                        val imgY = (res.cropTop + localY).coerceIn(0, orig.height - 1)
                                        val pickedColor = (0xFF shl 24) or (orig.getPixel(imgX, imgY) and 0x00FFFFFF)
                                        if (eyedropperTarget == EyedropperTarget.TEXT_COLOR) {
                                            textColor = pickedColor
                                        } else if (eyedropperTarget == EyedropperTarget.BG_COLOR) {
                                            backgroundColor = pickedColor
                                            eraseMode = EraseMode.SOLID_FILL
                                        }
                                        eyedropperTarget = EyedropperTarget.NONE
                                    }
                                }
                        )
                    }
                }
            }

            OutlinedTextField(
                value = editedText,
                onValueChange = { editedText = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("替换文字（留空即仅擦除原文字）") },
                maxLines = 4,
                trailingIcon = {
                    if (editedText.isNotEmpty()) {
                        IconButton(onClick = { editedText = "" }) {
                            Icon(Icons.Default.Clear, contentDescription = "清空")
                        }
                    }
                }
            )

            // Font family + custom TTF/OTF picker
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("字体类型", style = MaterialTheme.typography.labelLarge, color = TextSecondary)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FontFamilyStyle.entries.forEach { family ->
                        FilterChip(
                            selected = customFontPath == null && fontFamily == family,
                            onClick = {
                                customFontPath = null
                                fontFamily = family
                            },
                            label = { Text(family.label) }
                        )
                    }
                    customFonts.forEach { font ->
                        FilterChip(
                            selected = customFontPath == font.filePath,
                            onClick = { customFontPath = font.filePath },
                            label = { Text(font.name) }
                        )
                    }
                    FilterChip(
                        selected = false,
                        onClick = onImportCustomFont,
                        leadingIcon = {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = { Text("导入字体") }
                    )
                }
            }

            // Continuous Font Weight slider (100 - 900)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "字体粗细：${weightLabel(fontWeight)}",
                        style = MaterialTheme.typography.labelLarge,
                        color = TextSecondary
                    )
                    FilterChip(
                        selected = isItalic,
                        onClick = { isItalic = !isItalic },
                        label = { Icon(Icons.Default.FormatItalic, contentDescription = "斜体", modifier = Modifier.size(16.dp)) }
                    )
                }
                Slider(
                    value = fontWeight.toFloat(),
                    onValueChange = { fontWeight = ((it / 50f).roundToInt() * 50).coerceIn(100, 900) },
                    valueRange = 100f..900f,
                    steps = 15
                )
            }

            // Font size + +/-1px nudge + auto fit
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val maxSliderFont = max(240f, block.fontSizePx * 1.5f).coerceAtMost(320f)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "字号：${fontSizePx.roundToInt()} px",
                            style = MaterialTheme.typography.labelLarge,
                            color = TextSecondary
                        )
                        IconButton(
                            onClick = {
                                autoFit = false
                                fontSizePx = (fontSizePx - 1f).coerceAtLeast(10f)
                            },
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(Icons.Default.Remove, contentDescription = "减小字号", modifier = Modifier.size(16.dp))
                        }
                        IconButton(
                            onClick = {
                                autoFit = false
                                fontSizePx = (fontSizePx + 1f).coerceAtMost(maxSliderFont)
                            },
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(Icons.Default.Add, contentDescription = "增大字号", modifier = Modifier.size(16.dp))
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("防溢出缩放", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        Spacer(Modifier.width(6.dp))
                        Switch(checked = autoFit, onCheckedChange = { autoFit = it })
                    }
                }
                Slider(
                    value = fontSizePx.coerceIn(10f, maxSliderFont),
                    onValueChange = {
                        fontSizePx = it
                        autoFit = false
                    },
                    valueRange = 10f..maxSliderFont
                )
            }

            // Collapsible precision typography & blending controls (includes rotation angle!)
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = StudioSurfaceElevated,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showAdvancedTypography = !showAdvancedTypography }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.Tune, contentDescription = null, tint = AccentCyan, modifier = Modifier.size(18.dp))
                        Text(
                            text = "精细排版与融合（旋转 / 字距 / 字宽 / 柔化 / 透明度）",
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                    Icon(
                        imageVector = if (showAdvancedTypography) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null,
                        tint = TextSecondary
                    )
                }
            }

            AnimatedVisibility(visible = showAdvancedTypography) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Rotation angle (-45..+45 deg) for tilted poster stickers / crooked photos
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "旋转角度：${String.format(Locale.US, "%.1f°", rotationDeg)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                            if (abs(rotationDeg) > 0.1f) {
                                TextButton(
                                    onClick = { rotationDeg = 0f },
                                    modifier = Modifier.height(26.dp)
                                ) {
                                    Text("归零", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                        Slider(
                            value = rotationDeg.coerceIn(-45f, 45f),
                            onValueChange = { rotationDeg = (it * 2f).roundToInt() / 2f },
                            valueRange = -45f..45f
                        )
                    }

                    // Letter spacing
                    Column {
                        Text(
                            text = "字间距：${String.format(Locale.US, "%.2f", letterSpacingEm)} em",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                        Slider(
                            value = letterSpacingEm.coerceIn(-0.10f, 0.35f),
                            onValueChange = { letterSpacingEm = it },
                            valueRange = -0.10f..0.35f
                        )
                    }
                    // Horizontal textScaleX
                    Column {
                        Text(
                            text = "字宽比例：${(textScaleX * 100).roundToInt()}%",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                        Slider(
                            value = textScaleX.coerceIn(0.70f, 1.35f),
                            onValueChange = { textScaleX = it },
                            valueRange = 0.70f..1.35f
                        )
                    }
                    // Edge softness
                    Column {
                        Text(
                            text = "边缘柔化：${String.format(Locale.US, "%.2f", textSoftnessPx)} px（匹配实拍模糊度）",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                        Slider(
                            value = textSoftnessPx.coerceIn(0f, 1.8f),
                            onValueChange = { textSoftnessPx = it },
                            valueRange = 0f..1.8f
                        )
                    }
                    // Opacity
                    Column {
                        Text(
                            text = "文字不透明度：${(textOpacity * 100).roundToInt()}%",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                        Slider(
                            value = textOpacity.coerceIn(0.50f, 1f),
                            onValueChange = { textOpacity = it },
                            valueRange = 0.50f..1f
                        )
                    }
                    // Alignment
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = align == TextAlignMode.LEFT,
                            onClick = { align = TextAlignMode.LEFT },
                            label = { Icon(Icons.AutoMirrored.Filled.FormatAlignLeft, contentDescription = "左对齐", modifier = Modifier.size(18.dp)) }
                        )
                        FilterChip(
                            selected = align == TextAlignMode.CENTER,
                            onClick = { align = TextAlignMode.CENTER },
                            label = { Icon(Icons.Default.FormatAlignCenter, contentDescription = "居中", modifier = Modifier.size(18.dp)) }
                        )
                        FilterChip(
                            selected = align == TextAlignMode.RIGHT,
                            onClick = { align = TextAlignMode.RIGHT },
                            label = { Icon(Icons.AutoMirrored.Filled.FormatAlignRight, contentDescription = "右对齐", modifier = Modifier.size(18.dp)) }
                        )
                    }
                }
            }

            // Erase mode selector
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("背景擦除方式", style = MaterialTheme.typography.labelLarge, color = TextSecondary)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    EraseMode.entries.forEach { mode ->
                        FilterChip(
                            selected = eraseMode == mode,
                            onClick = { eraseMode = mode },
                            label = { Text(mode.label) }
                        )
                    }
                }
            }

            // Text color swatches + Eyedropper button
            ColorSwatchRow(
                title = "文字颜色 (${formatHexColor(textColor)})",
                colors = listOf(textColor, block.textColor).distinct() +
                    PRESET_TEXT_COLORS.filterNot { it == textColor || it == block.textColor },
                selectedColor = textColor,
                eyedropperActive = eyedropperTarget == EyedropperTarget.TEXT_COLOR,
                onToggleEyedropper = {
                    eyedropperTarget = if (eyedropperTarget == EyedropperTarget.TEXT_COLOR) {
                        EyedropperTarget.NONE
                    } else {
                        EyedropperTarget.TEXT_COLOR
                    }
                },
                onSelect = { textColor = it }
            )

            // Background color swatches + Eyedropper button (when SOLID_FILL selected)
            if (eraseMode == EraseMode.SOLID_FILL) {
                ColorSwatchRow(
                    title = "填充背景色 (${formatHexColor(backgroundColor)})",
                    colors = listOf(backgroundColor, block.edgeColors.dominant).distinct() +
                        PRESET_BG_COLORS.filterNot { it == backgroundColor || it == block.edgeColors.dominant },
                    selectedColor = backgroundColor,
                    eyedropperActive = eyedropperTarget == EyedropperTarget.BG_COLOR,
                    onToggleEyedropper = {
                        eyedropperTarget = if (eyedropperTarget == EyedropperTarget.BG_COLOR) {
                            EyedropperTarget.NONE
                        } else {
                            EyedropperTarget.BG_COLOR
                        }
                    },
                    onSelect = { backgroundColor = it }
                )
            }

            // Bottom action buttons
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = onResetOrDelete,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = if (block.isCustom) Icons.Default.Delete else Icons.Default.RestartAlt,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(if (block.isCustom) "删除文字" else "还原原图")
                }

                Button(
                    onClick = {
                        onApply(draftBlock)
                        onDismiss()
                    },
                    modifier = Modifier.weight(1.4f)
                ) {
                    Text("应用修改")
                }
            }
        }
    }
}

@Composable
private fun ColorSwatchRow(
    title: String,
    colors: List<Int>,
    selectedColor: Int,
    eyedropperActive: Boolean,
    onToggleEyedropper: () -> Unit,
    onSelect: (Int) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(title, style = MaterialTheme.typography.labelLarge, color = TextSecondary)
            FilterChip(
                selected = eyedropperActive,
                onClick = onToggleEyedropper,
                leadingIcon = {
                    Icon(Icons.Default.Colorize, contentDescription = "吸管取色", modifier = Modifier.size(15.dp))
                },
                label = { Text(if (eyedropperActive) "点击预览图取色" else "吸管取色", style = MaterialTheme.typography.labelSmall) }
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            colors.forEach { argb ->
                val isSelected = argb == selectedColor
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(Color(argb))
                        .border(
                            width = if (isSelected) 3.dp else 1.dp,
                            color = if (isSelected) AccentCyan else Color.White.copy(alpha = 0.35f),
                            shape = CircleShape
                        )
                        .clickable { onSelect(argb) }
                )
            }
        }
    }
}
