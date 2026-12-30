package com.erikraft.beam.ui
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Paleta clássica Ice Cream Sandwich / Jelly Bean + TouchWiz (Galaxy S III/S4).
object BeamColors {
    val Deep = Color(0xFF04121F); val Navy = Color(0xFF062A47); val Blue = Color(0xFF0B5C8C)
    val Cyan = Color(0xFF19C2E6); val Ice = Color(0xFF8FE8FF); val BeamGreen = Color(0xFF89C445)
    val Text = Color(0xFFEAF7FF); val Muted = Color(0xFF9FC6DC); val Danger = Color(0xFFFF7A6B)
}
@Composable fun BeamTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = darkColorScheme(
        primary = BeamColors.Cyan, onPrimary = BeamColors.Deep,
        background = BeamColors.Deep, onBackground = BeamColors.Text,
        surface = BeamColors.Navy, onSurface = BeamColors.Text,
        error = BeamColors.Danger), content = content)
}
