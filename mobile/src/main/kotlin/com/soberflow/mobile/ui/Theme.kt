package com.soberflow.mobile.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val CharcoalBg = Color(0xFF121417)
val SlateSurface = Color(0xFF1C2026)
val SlateCard = Color(0xFF252A33)
val AmberAccent = Color(0xFFF5A623)
val TealAccent = Color(0xFF149A9B)

private val SoberFlowColorScheme = darkColorScheme(
    primary = AmberAccent,
    onPrimary = Color.Black,
    secondary = TealAccent,
    onSecondary = Color.Black,
    background = CharcoalBg,
    onBackground = Color(0xFFF5F7FA),
    surface = SlateSurface,
    onSurface = Color(0xFFF5F7FA),
    surfaceVariant = SlateCard,
    onSurfaceVariant = Color(0xFFA0A8B3)
)

@Composable
fun SoberFlowTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = SoberFlowColorScheme, content = content)
}
