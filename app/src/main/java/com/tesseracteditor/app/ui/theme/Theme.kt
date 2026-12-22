package com.tesseracteditor.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val StudioBackground = Color(0xFF0F1115)
val StudioSurface = Color(0xFF171B24)
val StudioSurfaceElevated = Color(0xFF202634)
val StudioBorder = Color(0xFF2D3548)
val AccentCyan = Color(0xFF38BDF8)
val AccentBlue = Color(0xFF3B82F6)
val AccentGreen = Color(0xFF22C55E)
val AccentAmber = Color(0xFFF59E0B)
val TextPrimary = Color(0xFFF8FAFC)
val TextSecondary = Color(0xFF94A3B8)

private val EditorDarkColorScheme = darkColorScheme(
    primary = AccentCyan,
    onPrimary = Color(0xFF07131E),
    primaryContainer = Color(0xFF0C4A6E),
    onPrimaryContainer = Color(0xFFE0F2FE),
    secondary = AccentGreen,
    onSecondary = Color(0xFF052E16),
    background = StudioBackground,
    onBackground = TextPrimary,
    surface = StudioSurface,
    onSurface = TextPrimary,
    surfaceVariant = StudioSurfaceElevated,
    onSurfaceVariant = TextSecondary,
    outline = StudioBorder,
    error = Color(0xFFF87171)
)

@Composable
fun TesseractEditorTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = EditorDarkColorScheme,
        content = content
    )
}
