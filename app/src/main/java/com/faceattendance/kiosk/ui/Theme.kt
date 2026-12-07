package com.faceattendance.kiosk.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Ok = Color(0xFF1B8A3A)
val Warn = Color(0xFFB26A00)
val Bad = Color(0xFFC62828)

@Composable
fun AppTheme(dark: Boolean = false, content: @Composable () -> Unit) {
    val scheme = if (dark) darkColorScheme(primary = Color(0xFF8AB4F8)) else lightColorScheme(primary = Color(0xFF1A56DB))
    MaterialTheme(colorScheme = scheme, content = content)
}
