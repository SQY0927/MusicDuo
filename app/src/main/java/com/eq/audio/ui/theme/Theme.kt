package com.eq.audio.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val Midnight = Color(0xFF0B0D12)
private val DeepSurface = Color(0xFF11151C)
private val RaisedSurface = Color(0xFF171D26)
private val Periwinkle = Color(0xFFA9BEFF)
private val Mint = Color(0xFF85D8BE)
private val Rose = Color(0xFFFF9CAE)

private val EqColorScheme = darkColorScheme(
    primary = Periwinkle,
    onPrimary = Color(0xFF102044),
    primaryContainer = Color(0xFF283A68),
    onPrimaryContainer = Color(0xFFDFE7FF),
    secondary = Mint,
    onSecondary = Color(0xFF00382D),
    secondaryContainer = Color(0xFF1E5044),
    onSecondaryContainer = Color(0xFFC4F5E4),
    tertiary = Rose,
    onTertrary = Color(0xFF4A0D1A),
    background = Midnight,
    onBackground = Color(0xFFE5E9F2),
    surface = DeepSurface,
    onSurface = Color(0xFFE5E9F2),
    surfaceVariant = RaisedSurface,
    onSurfaceVariant = Color(0xFFB8C1D1),
    outline = Color(0xFF424C5E),
    outlineVariant = Color(0xFF29313E),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6)
)

private val EqShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun LocalAudioEqTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = EqColorScheme,
        typography = Typography(),
        shapes = EqShapes,
        content = content
    )
}
