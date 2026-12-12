package com.safecircle.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val SosRed = Color(0xFFD32F2F)
val SafeGreen = Color(0xFF2E7D32)
val WarnOrange = Color(0xFFEF6C00)

private val Light = lightColorScheme(
    primary = Color(0xFF6A1B9A),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFF3E5F5),
    onPrimaryContainer = Color(0xFF38006B),
    secondary = Color(0xFFAD1457),
    error = SosRed,
    background = Color(0xFFFFFBFE),
    surface = Color(0xFFFFFBFE),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFCE93D8),
    onPrimary = Color(0xFF38006B),
    primaryContainer = Color(0xFF4A148C),
    onPrimaryContainer = Color(0xFFF3E5F5),
    secondary = Color(0xFFF48FB1),
    error = Color(0xFFEF5350),
)

@Composable
fun SafeCircleTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) Dark else Light,
        content = content,
    )
}
