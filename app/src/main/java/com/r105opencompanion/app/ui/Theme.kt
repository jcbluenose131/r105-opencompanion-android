package com.r105opencompanion.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object R105Colors {
    val Bg = Color(0xFF090B0E)
    val Surface = Color(0xFF13171E)
    val Surface2 = Color(0xFF1C222C)
    val Line = Color(0xFF2B3340)
    val Text = Color(0xFFF3F5F8)
    val TextMuted = Color(0xFF9BA5B4)
    val Accent = Color(0xFF5EA8FF)
    val Good = Color(0xFF52D17C)
    val Warn = Color(0xFFFFB74D)
    val RecRed = Color(0xFFFF4D4F)
}

private val DarkScheme = darkColorScheme(
    primary = R105Colors.Accent,
    onPrimary = Color(0xFF061527),
    background = R105Colors.Bg,
    onBackground = R105Colors.Text,
    surface = R105Colors.Surface,
    onSurface = R105Colors.Text,
    surfaceVariant = R105Colors.Surface2,
    onSurfaceVariant = R105Colors.TextMuted,
    error = R105Colors.RecRed,
)

@Composable
fun R105Theme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = DarkScheme, content = content)
}
