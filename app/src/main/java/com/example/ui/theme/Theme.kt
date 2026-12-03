package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val TasmotaDarkColorScheme = darkColorScheme(
    primary = LuminousAmber,
    onPrimary = OnLuminousAmber,
    primaryContainer = LuminousAmberContainer,
    onPrimaryContainer = OnLuminousAmberContainer,
    secondary = ElectricCyan,
    onSecondary = OnElectricCyan,
    secondaryContainer = ElectricCyanContainer,
    onSecondaryContainer = OnElectricCyanContainer,
    tertiary = SoftViolet,
    onTertiary = OnSoftViolet,
    tertiaryContainer = SoftVioletContainer,
    onTertiaryContainer = OnSoftVioletContainer,
    background = ObsidianBackground,
    onBackground = TextPrimary,
    surface = ObsidianSurface,
    onSurface = TextPrimary,
    surfaceVariant = ObsidianSurfaceHigh,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = ObsidianBackground,
    surfaceContainerLow = ObsidianSurfaceLow,
    surfaceContainer = ObsidianSurfaceContainer,
    surfaceContainerHigh = ObsidianSurfaceHigh,
    surfaceContainerHighest = ObsidianSurfaceHighest,
    outline = ObsidianOutline,
    outlineVariant = ObsidianOutlineVariant,
    error = StatusCoral,
    onError = ObsidianBackground,
    errorContainer = StatusCoralContainer,
    onErrorContainer = OnStatusCoralContainer
)

private val TasmotaShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

@Composable
fun TasmotaGlowTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = TasmotaDarkColorScheme,
        typography = Typography,
        shapes = TasmotaShapes,
        content = content
    )
}
