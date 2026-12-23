package com.tesseracteditor.app.ui

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AddBox
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Compare
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tesseracteditor.app.imaging.ExportFormat
import com.tesseracteditor.app.ui.components.ExportDialog
import com.tesseracteditor.app.ui.components.InteractiveImageCanvas
import com.tesseracteditor.app.ui.components.LanguageManagerDialog
import com.tesseracteditor.app.ui.components.OcrSettingsDialog
import com.tesseracteditor.app.ui.components.TextBlockEditSheet
import com.tesseracteditor.app.ui.theme.AccentCyan
import com.tesseracteditor.app.ui.theme.AccentGreen
import com.tesseracteditor.app.ui.theme.StudioBackground
import com.tesseracteditor.app.ui.theme.StudioBorder
import com.tesseracteditor.app.ui.theme.StudioSurface
import com.tesseracteditor.app.ui.theme.StudioSurfaceElevated
import com.tesseracteditor.app.ui.theme.TextPrimary
import com.tesseracteditor.app.ui.theme.TextSecondary

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(
    viewModel: EditorViewModel,
    onPickFromGallery: () -> Unit,
    onTakePhoto: () -> Unit,
    onImportCustomFont: () -> Unit,
    onSaveToGallery: (ExportFormat) -> Unit,
    onShareImage: (Uri, String) -> Unit
) {
    val state by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }

    var showLanguageDialog by remember { mutableStateOf(false) }
    var showSettingsDialog by remember { mutableStateOf(false) }
    var showExportDialog by remember { mutableStateOf(false) }

    LaunchedEffect(state.statusMessage) {
        val msg = state.statusMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusMessage()
        }
    }

    Scaffold(
        containerColor = StudioBackground,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = StudioSurface,
                    titleContentColor = TextPrimary
                ),
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Tesseract 改字",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = StudioSurfaceElevated,
                            border = BorderStroke(1.dp, StudioBorder),
                            modifier = Modifier.clickable { showLanguageDialog = true }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Translate,
                                    contentDescription = "语言包",
                                    tint = AccentCyan,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = state.selectedLanguageCodes.joinToString("+"),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                },
                actions = {
                    if (state.originalBitmap != null) {
                        IconButton(
                            onClick = { viewModel.undo() },
                            enabled = state.canUndo && !state.isScanning
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "撤销")
                        }
                        IconButton(
                            onClick = { viewModel.redo() },
                            enabled = state.canRedo && !state.isScanning
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = "重做")
                        }
                        IconButton(onClick = onPickFromGallery, enabled = !state.isScanning) {
                            Icon(Icons.Default.PhotoLibrary, contentDescription = "更换图片")
                        }
                        IconButton(
                            onClick = { showExportDialog = true },
                            enabled = !state.isScanning && !state.isExporting
                        ) {
                            Icon(
                                Icons.Default.Save,
                                contentDescription = "导出图片",
                                tint = AccentGreen
                            )
                        }
                    } else {
                        IconButton(onClick = { showLanguageDialog = true }) {
                            Icon(Icons.Default.Translate, contentDescription = "语言包管理")
                        }
                    }
                }
            )
        },
        bottomBar = {
            if (state.originalBitmap != null) {
                EditorBottomBar(
                    showOcrBoxes = state.showOcrBoxes,
                    isComparingOriginal = state.isComparingOriginal,
                    isScanning = state.isScanning,
                    onRescan = { viewModel.runOcr() },
                    onAddText = { viewModel.addCustomTextBlock() },
                    onToggleBoxes = { viewModel.toggleShowOcrBoxes() },
                    onComparingChange = { viewModel.setComparingOriginal(it) },
                    onOpenSettings = { showSettingsDialog = true }
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            val activeBitmap = if (state.isComparingOriginal) {
                state.originalBitmap
            } else {
                state.renderedBitmap ?: state.originalBitmap
            }

            if (activeBitmap == null) {
                WelcomeEmptyState(
                    isInitializingModels = state.isInitializingModels,
                    onPickFromGallery = onPickFromGallery,
                    onTakePhoto = onTakePhoto,
                    onLoadSample = { viewModel.loadSampleImage() }
                )
            } else {
                InteractiveImageCanvas(
                    bitmap = activeBitmap,
                    blocks = state.blocks,
                    selectedBlockId = state.selectedBlockId,
                    showOcrBoxes = state.showOcrBoxes && !state.isComparingOriginal,
                    onBlockTapped = { block ->
                        viewModel.selectBlock(block.id, openEditor = true)
                    },
                    onEmptyTapped = {
                        viewModel.selectBlock(null, openEditor = false)
                    },
                    onBeginBoxGesture = { viewModel.beginBoxGesture() },
                    onDragSelectedBlock = { dx, dy -> viewModel.dragSelectedBlock(dx, dy) },
                    onResizeSelectedBlock = { dw, dh -> viewModel.resizeSelectedBlock(dw, dh) },
                    onEndBoxGesture = { viewModel.endBoxGesture() }
                )

                // Top status pill for compare mode or selected block quick action
                Column(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 10.dp, start = 12.dp, end = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AnimatedVisibility(visible = state.isComparingOriginal) {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = Color.Black.copy(alpha = 0.78f),
                            border = BorderStroke(1.dp, AccentCyan)
                        ) {
                            Text(
                                text = "正在查看原图（松开恢复修改预览）",
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                                style = MaterialTheme.typography.labelMedium,
                                color = AccentCyan
                            )
                        }
                    }

                    val selected = state.selectedBlock
                    AnimatedVisibility(
                        visible = selected != null && !state.isComparingOriginal && !state.isScanning
                    ) {
                        if (selected != null) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = StudioSurface.copy(alpha = 0.94f),
                                border = BorderStroke(1.dp, AccentCyan.copy(alpha = 0.6f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f, fill = false)) {
                                        Text(
                                            text = selected.editedText.ifBlank { "（已擦除原文字）" },
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "拖动框体移位 · 拖右下圆点调大小",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = TextSecondary
                                        )
                                    }
                                    FilledTonalButton(onClick = { viewModel.openEditorForSelected() }) {
                                        Icon(
                                            Icons.Default.Edit,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text("改字")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // OCR progress overlay
            if (state.isScanning) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.62f)),
                    contentAlignment = Alignment.Center
                ) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = StudioSurface),
                        border = BorderStroke(1.dp, StudioBorder),
                        modifier = Modifier
                            .fillMaxWidth(0.82f)
                            .padding(16.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(color = AccentCyan)
                            Text(
                                text = "Tesseract 5 正在本地识别文字… ${state.scanProgress}%",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium
                            )
                            LinearProgressIndicator(
                                progress = { (state.scanProgress / 100f).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth(),
                                color = AccentCyan
                            )
                            Text(
                                text = "语言：${state.selectedLanguageCodes.joinToString(" + ")} · ${state.granularity.label}",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                            TextButton(onClick = { viewModel.cancelOcr() }) {
                                Text("取消识别")
                            }
                        }
                    }
                }
            }

            if (state.isExporting) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.55f)),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = StudioSurface
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 18.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                            Text("正在高清合成导出图片…")
                        }
                    }
                }
            }
        }
    }

    // Bottom sheet for editing a tapped text block
    val editingBlock = state.editingBlock
    if (editingBlock != null) {
        TextBlockEditSheet(
            block = editingBlock,
            originalBitmap = state.originalBitmap,
            customFonts = state.customFonts,
            onImportCustomFont = onImportCustomFont,
            onApply = { updated -> viewModel.updateBlock(updated) },
            onResetOrDelete = { viewModel.resetBlockToOriginal(editingBlock.id) },
            onDismiss = { viewModel.closeEditorSheet() }
        )
    }

    if (showLanguageDialog) {
        LanguageManagerDialog(
            languages = state.languages,
            onToggleSelect = { viewModel.toggleLanguageSelection(it) },
            onDownload = { viewModel.downloadLanguage(it) },
            onDelete = { viewModel.deleteLanguage(it) },
            onDismiss = { showLanguageDialog = false },
            onRescanWithSelected = { viewModel.runOcr() },
            hasImage = state.originalBitmap != null
        )
    }

    if (showSettingsDialog) {
        OcrSettingsDialog(
            granularity = state.granularity,
            layoutMode = state.layoutMode,
            onApply = { g, l, rescan -> viewModel.updateOcrSettings(g, l, rescan) },
            onDismiss = { showSettingsDialog = false }
        )
    }

    if (showExportDialog) {
        ExportDialog(
            modifiedCount = state.modifiedCount,
            onSaveToGallery = { fmt -> onSaveToGallery(fmt) },
            onShare = { fmt -> viewModel.exportAndShare(fmt, onShareImage) },
            onDismiss = { showExportDialog = false }
        )
    }
}

@Composable
private fun WelcomeEmptyState(
    isInitializingModels: Boolean,
    onPickFromGallery: () -> Unit,
    onTakePhoto: () -> Unit,
    onLoadSample: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = StudioSurfaceElevated,
            border = BorderStroke(1.dp, AccentCyan.copy(alpha = 0.45f)),
            modifier = Modifier.size(78.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.DocumentScanner,
                    contentDescription = null,
                    tint = AccentCyan,
                    modifier = Modifier.size(40.dp)
                )
            }
        }

        Spacer(Modifier.height(20.dp))

        Text(
            text = "离线识别 · 原图直接改字",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "基于 Tesseract 5.5 开源 OCR 引擎，内置简/繁中文与英文离线字库。点击识别出的文字框即可智能擦除原背景并重绘新文字。",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary
        )

        Spacer(Modifier.height(24.dp))

        Card(
            colors = CardDefaults.cardColors(containerColor = StudioSurface),
            border = BorderStroke(1.dp, StudioBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FeatureRow("1. 自动定位文字", "精准获取每行/每词坐标，并自动吸取背景与字体颜色")
                FeatureRow("2. 智能擦除与重绘", "平滑过渡擦除原文字，支持调字号、颜色、对齐与拖拽移位")
                FeatureRow("3. 100% 本地隐私安全", "识别与修图全程在手机本地运行，并支持按需下载多语种")
            }
        }

        Spacer(Modifier.height(28.dp))

        if (isInitializingModels) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                Text("正在准备离线 OCR 字库…", color = TextSecondary)
            }
        } else {
            Button(
                onClick = onPickFromGallery,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Default.PhotoLibrary, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("从相册选择图片", fontWeight = FontWeight.SemiBold)
            }

            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = onTakePhoto,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("拍照识别")
                }

                FilledTonalButton(
                    onClick = onLoadSample,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Default.AutoFixHigh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("示例图片")
                }
            }
        }
    }
}

@Composable
private fun FeatureRow(title: String, desc: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = AccentCyan)
        Text(desc, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
    }
}

@Composable
private fun EditorBottomBar(
    showOcrBoxes: Boolean,
    isComparingOriginal: Boolean,
    isScanning: Boolean,
    onRescan: () -> Unit,
    onAddText: () -> Unit,
    onToggleBoxes: () -> Unit,
    onComparingChange: (Boolean) -> Unit,
    onOpenSettings: () -> Unit
) {
    Surface(
        color = StudioSurface,
        border = BorderStroke(1.dp, StudioBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 6.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            BottomActionItem(
                icon = Icons.Default.Refresh,
                label = "重识别",
                enabled = !isScanning,
                onClick = onRescan
            )
            BottomActionItem(
                icon = Icons.Default.AddBox,
                label = "加文字",
                enabled = !isScanning,
                onClick = onAddText
            )
            BottomActionItem(
                icon = if (showOcrBoxes) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                label = if (showOcrBoxes) "隐框" else "显框",
                highlighted = showOcrBoxes,
                enabled = !isScanning,
                onClick = onToggleBoxes
            )
            // Press-and-hold compare original button
            Column(
                modifier = Modifier
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onPress = {
                                onComparingChange(true)
                                tryAwaitRelease()
                                onComparingChange(false)
                            }
                        )
                    }
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = Icons.Default.Compare,
                    contentDescription = "按住对比原图",
                    tint = if (isComparingOriginal) AccentCyan else TextPrimary,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "按住对比",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isComparingOriginal) AccentCyan else TextSecondary
                )
            }
            BottomActionItem(
                icon = Icons.Default.Tune,
                label = "设置",
                enabled = !isScanning,
                onClick = onOpenSettings
            )
        }
    }
}

@Composable
private fun BottomActionItem(
    icon: ImageVector,
    label: String,
    highlighted: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = when {
                !enabled -> TextSecondary.copy(alpha = 0.4f)
                highlighted -> AccentCyan
                else -> TextPrimary
            },
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (highlighted) AccentCyan else TextSecondary
        )
    }
}
