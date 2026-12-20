package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val PatchGuardDarkScheme = darkColorScheme(
    primary = SignalTeal,
    onPrimary = OnSignalTeal,
    primaryContainer = SignalTealDim,
    onPrimaryContainer = SignalTeal,
    secondary = VoltLime,
    onSecondary = OnVoltLime,
    secondaryContainer = VoltLimeContainer,
    onSecondaryContainer = VoltLime,
    tertiary = ElectricCyan,
    onTertiary = OnElectricCyan,
    tertiaryContainer = ElectricCyanContainer,
    onTertiaryContainer = ElectricCyan,
    background = ObsidianBg,
    onBackground = InkLight,
    surface = SlateSurface,
    onSurface = InkLight,
    surfaceVariant = CardSurface,
    onSurfaceVariant = InkMuted,
    surfaceContainerLowest = ObsidianBg,
    surfaceContainerLow = SlateSurface,
    surfaceContainer = CardSurface,
    surfaceContainerHigh = RaisedSurface,
    surfaceContainerHighest = RaisedSurface,
    outline = HairlineDark,
    outlineVariant = HairlineDark,
    error = RiskCoral,
    onError = RiskCoralContainer,
    errorContainer = RiskCoralContainer,
    onErrorContainer = RiskCoral
)

private val PatchGuardLightScheme = lightColorScheme(
    primary = DeepTeal,
    onPrimary = PureSurface,
    primaryContainer = DeepTealContainer,
    onPrimaryContainer = DeepTeal,
    secondary = ForestLime,
    onSecondary = PureSurface,
    secondaryContainer = ForestLimeContainer,
    onSecondaryContainer = ForestLime,
    tertiary = OceanCyan,
    onTertiary = PureSurface,
    tertiaryContainer = OceanCyanContainer,
    onTertiaryContainer = OceanCyan,
    background = PaperBg,
    onBackground = InkDark,
    surface = PureSurface,
    onSurface = InkDark,
    surfaceVariant = MistSurface,
    onSurfaceVariant = InkDarkMuted,
    outline = HairlineLight,
    outlineVariant = HairlineLight,
    error = RiskCoral,
    onError = PureSurface,
    errorContainer = RiskCoralContainer,
    onErrorContainer = RiskCoral
)

val PatchGuardShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun PatchGuardTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) PatchGuardDarkScheme else PatchGuardLightScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = PatchGuardTypography,
        shapes = PatchGuardShapes,
        content = content
    )
}
