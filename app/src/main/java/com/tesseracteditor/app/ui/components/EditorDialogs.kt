package com.tesseracteditor.app.ui.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.tesseracteditor.app.imaging.ExportFormat
import com.tesseracteditor.app.model.LanguagePack
import com.tesseracteditor.app.model.OcrGranularity
import com.tesseracteditor.app.model.OcrLayoutMode
import com.tesseracteditor.app.ui.theme.AccentCyan
import com.tesseracteditor.app.ui.theme.StudioSurface
import com.tesseracteditor.app.ui.theme.TextSecondary
import kotlin.math.roundToInt

@Composable
fun LanguageManagerDialog(
    languages: List<LanguagePack>,
    onToggleSelect: (String) -> Unit,
    onDownload: (String) -> Unit,
    onDelete: (String) -> Unit,
    onDismiss: () -> Unit,
    onRescanWithSelected: () -> Unit,
    hasImage: Boolean
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StudioSurface,
        title = {
            Column {
                Text("OCR 语言包管理", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "简/繁中文与英文已内置离线字库，更多语言可按需下载",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }
        },
        text = {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(languages, key = { it.code }) { pack ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = pack.isSelected,
                            enabled = pack.isInstalled,
                            onCheckedChange = { onToggleSelect(pack.code) }
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = pack.displayName,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium
                                )
                                if (pack.isBundled) {
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "内置",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = AccentCyan
                                    )
                                }
                            }
                            Text(
                                text = "${pack.nativeName} · ${pack.code} (~${pack.sizeHintMb} MB)",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                            if (pack.errorMessage != null) {
                                Text(
                                    text = "下载失败：${pack.errorMessage}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }

                        when {
                            pack.downloadProgress != null -> {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator(
                                        progress = { pack.downloadProgress },
                                        modifier = Modifier.size(22.dp),
                                        strokeWidth = 2.5.dp
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "${(pack.downloadProgress * 100).roundToInt()}%",
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            }
                            !pack.isInstalled -> {
                                IconButton(onClick = { onDownload(pack.code) }) {
                                    Icon(
                                        imageVector = Icons.Default.CloudDownload,
                                        contentDescription = "下载语言包",
                                        tint = AccentCyan
                                    )
                                }
                            }
                            !pack.isBundled -> {
                                IconButton(onClick = { onDelete(pack.code) }) {
                                    Icon(
                                        imageVector = Icons.Default.DeleteOutline,
                                        contentDescription = "删除语言包",
                                        tint = TextSecondary
                                    )
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
                }
            }
        },
        confirmButton = {
            if (hasImage) {
                Button(onClick = {
                    onDismiss()
                    onRescanWithSelected()
                }) {
                    Text("应用并重新识别")
                }
            } else {
                Button(onClick = onDismiss) {
                    Text("完成")
                }
            }
        },
        dismissButton = {
            if (hasImage) {
                TextButton(onClick = onDismiss) {
                    Text("关闭")
                }
            }
        }
    )
}

@Composable
fun OcrSettingsDialog(
    granularity: OcrGranularity,
    layoutMode: OcrLayoutMode,
    onApply: (OcrGranularity, OcrLayoutMode) -> Unit,
    onDismiss: () -> Unit
) {
    var pickedGranularity by remember { mutableStateOf(granularity) }
    var pickedLayout by remember { mutableStateOf(layoutMode) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StudioSurface,
        title = { Text("Tesseract OCR 识别设置") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("文字框粒度", style = MaterialTheme.typography.labelLarge, color = TextSecondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OcrGranularity.entries.forEach { g ->
                            FilterChip(
                                selected = pickedGranularity == g,
                                onClick = { pickedGranularity = g },
                                label = { Text(g.label) }
                            )
                        }
                    }
                    Text(
                        text = "「按行识别」现已支持表格列间距自动拆分，不破坏表格竖线；「按词识别」适合单独改动单个词组。",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("版面与增强模式", style = MaterialTheme.typography.labelLarge, color = TextSecondary)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OcrLayoutMode.entries.forEach { m ->
                            FilterChip(
                                selected = pickedLayout == m,
                                onClick = { pickedLayout = m },
                                label = { Text(m.label) }
                            )
                        }
                    }
                    Text(
                        text = "「自动版面」适合截图/深浅混排；「文档/去阴影」自动匀光并消除红章干扰（实拍合同/票据首选）；「海报/卡片」启用 Sauvola 自适应二值化；「稀疏文字」适合零散标语。",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                onDismiss()
                onApply(pickedGranularity, pickedLayout)
            }) {
                Text("应用并重新识别")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}

@Composable
fun RescanConfirmDialog(
    modifiedCount: Int,
    onKeepModifiedAndRescan: () -> Unit,
    onDiscardAndRescan: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StudioSurface,
        title = { Text("当前有 $modifiedCount 处已修改文字") },
        text = {
            Text(
                text = "重新识别会刷新画布上的文字框。你可以选择「保留已改文字」仅补充识别其余区域，或清空所有修改重新开始。",
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary
            )
        },
        confirmButton = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        onDismiss()
                        onKeepModifiedAndRescan()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("保留已改文字并补识别（推荐）")
                }
                OutlinedButton(
                    onClick = {
                        onDismiss()
                        onDiscardAndRescan()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("清空修改并全部重识别")
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text("取消")
                }
            }
        }
    )
}

@Composable
fun ExportDialog(
    modifiedCount: Int,
    onSaveToGallery: (ExportFormat) -> Unit,
    onShare: (ExportFormat) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedFormat by remember { mutableStateOf(ExportFormat.PNG) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StudioSurface,
        title = { Text("导出修改后的文件") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "当前已应用 $modifiedCount 处文字修改，将以原始高清分辨率合成导出。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ExportFormat.entries.forEach { fmt ->
                        FilterChip(
                            selected = selectedFormat == fmt,
                            onClick = { selectedFormat = fmt },
                            leadingIcon = if (fmt == ExportFormat.PDF) {
                                { Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(16.dp)) }
                            } else null,
                            label = { Text(fmt.label) }
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            onDismiss()
                            onShare(selectedFormat)
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("分享")
                    }
                    Button(
                        onClick = {
                            onDismiss()
                            onSaveToGallery(selectedFormat)
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.SaveAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (selectedFormat == ExportFormat.PDF) "保存 PDF" else "存到相册")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭")
            }
        }
    )
}
