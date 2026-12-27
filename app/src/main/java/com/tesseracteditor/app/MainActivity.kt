package com.tesseracteditor.app

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import com.tesseracteditor.app.imaging.ExportFormat
import com.tesseracteditor.app.imaging.ImageIO
import com.tesseracteditor.app.ui.EditorScreen
import com.tesseracteditor.app.ui.EditorViewModel
import com.tesseracteditor.app.ui.theme.TesseractEditorTheme

class MainActivity : ComponentActivity() {

    private val viewModel: EditorViewModel by viewModels()
    private var pendingCameraUri: Uri? = null
    private var pendingSaveFormat: ExportFormat? = null

    private val photoPickerLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            viewModel.loadImageFromUri(uri)
        }
    }

    private val legacyGalleryLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            viewModel.loadImageFromUri(uri)
        }
    }

    private val takePictureLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = pendingCameraUri
        if (success && uri != null) {
            viewModel.loadImageFromUri(uri, openScanStudioFirst = true)
        }
    }

    private val fontPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importCustomFont(uri)
        }
    }

    private val legacyWritePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val fmt = pendingSaveFormat
        pendingSaveFormat = null
        if (granted && fmt != null) {
            viewModel.saveImage(fmt)
        } else {
            viewModel.showStatusMessage("需要存储权限才能将图片保存到相册")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        handleIncomingShareIntent(intent)

        setContent {
            TesseractEditorTheme {
                EditorScreen(
                    viewModel = viewModel,
                    onPickFromGallery = { launchGalleryPicker() },
                    onTakePhoto = { launchCameraCapture() },
                    onImportCustomFont = { launchFontPicker() },
                    onSaveToGallery = { format -> handleSaveToGallery(format) },
                    onShareImage = { uri, mimeType ->
                        try {
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = mimeType
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            startActivity(Intent.createChooser(shareIntent, "分享修改后的图片"))
                        } catch (_: ActivityNotFoundException) {
                            viewModel.showStatusMessage("未找到可分享的应用")
                        }
                    }
                )
            }
        }
    }

    private fun launchFontPicker() {
        try {
            fontPickerLauncher.launch(arrayOf("*/*"))
        } catch (_: ActivityNotFoundException) {
            viewModel.showStatusMessage("未找到系统文件管理器以导入字体")
        }
    }

    private fun launchGalleryPicker() {
        try {
            if (ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(this)) {
                photoPickerLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            } else {
                legacyGalleryLauncher.launch("image/*")
            }
        } catch (_: ActivityNotFoundException) {
            try {
                legacyGalleryLauncher.launch("image/*")
            } catch (_: Exception) {
                viewModel.showStatusMessage("未找到系统相册或文件选择器")
            }
        }
    }

    private fun launchCameraCapture() {
        try {
            val captureUri = ImageIO.createCameraCaptureUri(this)
            pendingCameraUri = captureUri
            takePictureLauncher.launch(captureUri)
        } catch (_: ActivityNotFoundException) {
            viewModel.showStatusMessage("当前设备未找到可用的系统相机应用")
        } catch (e: Exception) {
            viewModel.showStatusMessage("启动相机失败：${e.localizedMessage ?: "未知错误"}")
        }
    }

    private fun handleSaveToGallery(format: ExportFormat) {
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            val hasPerm = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasPerm) {
                pendingSaveFormat = format
                legacyWritePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                return
            }
        }
        viewModel.saveImage(format)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingShareIntent(intent)
    }

    private fun handleIncomingShareIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type?.startsWith("image/") == true) {
            val sharedUri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            if (sharedUri != null) {
                viewModel.loadImageFromUri(sharedUri)
            }
        }
    }
}
