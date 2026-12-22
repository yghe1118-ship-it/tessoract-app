package com.tesseracteditor.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FormatAlignCenter
import androidx.compose.material.icons.filled.FormatBold
import androidx.compose.material.icons.filled.FormatItalic
import androidx.compose.material.icons.filled.RestartAlt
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.tesseracteditor.app.model.EditableTextBlock
import com.tesseracteditor.app.model.EraseMode
import com.tesseracteditor.app.model.TextAlignMode
import com.tesseracteditor.app.ui.theme.AccentCyan
import com.tesseracteditor.app.ui.theme.StudioSurface
import com.tesseracteditor.app.ui.theme.TextSecondary
import kotlin.math.roundToInt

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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TextBlockEditSheet(
    block: EditableTextBlock,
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
    var autoFit by remember(block.id) { mutableStateOf(block.autoFitText) }
    var isBold by remember(block.id) { mutableStateOf(block.isBold) }
    var isItalic by remember(block.id) { mutableStateOf(block.isItalic) }
    var align by remember(block.id) { mutableStateOf(block.align) }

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
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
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
                        text = "置信度 ${block.confidence.roundToInt()}%",
                        style = MaterialTheme.typography.labelMedium,
                        color = TextSecondary
                    )
                }
            }

            if (!block.isCustom && block.originalText.isNotBlank()) {
                Text(
                    text = "原识别文字：${block.originalText}",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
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

            // Erase mode selector
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("背景擦除方式", style = MaterialTheme.typography.labelLarge, color = TextSecondary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    EraseMode.entries.forEach { mode ->
                        FilterChip(
                            selected = eraseMode == mode,
                            onClick = { eraseMode = mode },
                            label = { Text(mode.label) }
                        )
                    }
                }
            }

            // Font size + auto fit
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "字号：${fontSizePx.roundToInt()} px",
                        style = MaterialTheme.typography.labelLarge,
                        color = TextSecondary
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("自动适配框体", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        Spacer(Modifier.width(8.dp))
                        Switch(checked = autoFit, onCheckedChange = { autoFit = it })
                    }
                }
                val maxSliderFont = kotlin.math.max(240f, block.fontSizePx * 1.5f).coerceAtMost(320f)
                Slider(
                    value = fontSizePx.coerceIn(12f, maxSliderFont),
                    onValueChange = { fontSizePx = it },
                    valueRange = 12f..maxSliderFont
                )
            }

            // Style & Alignment bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = isBold,
                    onClick = { isBold = !isBold },
                    label = { Icon(Icons.Default.FormatBold, contentDescription = "加粗", modifier = Modifier.size(18.dp)) }
                )
                FilterChip(
                    selected = isItalic,
                    onClick = { isItalic = !isItalic },
                    label = { Icon(Icons.Default.FormatItalic, contentDescription = "斜体", modifier = Modifier.size(18.dp)) }
                )
                Spacer(Modifier.width(6.dp))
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

            // Text color swatches (always includes original auto-sampled color first)
            ColorSwatchRow(
                title = "文字颜色（首项为自动取色）",
                colors = listOf(block.textColor) + PRESET_TEXT_COLORS.filterNot { it == block.textColor },
                selectedColor = textColor,
                onSelect = { textColor = it }
            )

            // Background color swatches (when SOLID_FILL selected)
            if (eraseMode == EraseMode.SOLID_FILL) {
                ColorSwatchRow(
                    title = "填充背景色（首项为自动取色）",
                    colors = listOf(block.edgeColors.dominant) + PRESET_BG_COLORS.filterNot { it == block.edgeColors.dominant },
                    selectedColor = backgroundColor,
                    onSelect = { backgroundColor = it }
                )
            }

            // Bottom action buttons
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp, bottom = 12.dp),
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
                        onApply(
                            block.copy(
                                editedText = editedText,
                                eraseMode = eraseMode,
                                textColor = textColor,
                                backgroundColor = backgroundColor,
                                fontSizePx = fontSizePx,
                                autoFitText = autoFit,
                                isBold = isBold,
                                isItalic = isItalic,
                                align = align,
                                isModified = true
                            )
                        )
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
    onSelect: (Int) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = TextSecondary)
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
