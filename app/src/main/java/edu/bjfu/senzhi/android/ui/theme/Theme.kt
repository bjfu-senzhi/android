package edu.bjfu.senzhi.android.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

private val SenzhiLightColorScheme = lightColorScheme(
    primary = ForestPrimary,
    onPrimary = ForestOnPrimary,
    primaryContainer = ForestPrimaryContainer,
    onPrimaryContainer = ForestOnPrimaryContainer,
    secondary = ForestSecondary,
    onSecondary = ForestOnSecondary,
    secondaryContainer = ForestSecondaryContainer,
    onSecondaryContainer = ForestOnSecondaryContainer,
    tertiary = ForestTertiary,
    onTertiary = ForestOnTertiary,
    background = ForestBackground,
    onBackground = ForestOnSurface,
    surface = ForestSurface,
    onSurface = ForestOnSurface,
    onSurfaceVariant = ForestOnSurfaceVariant,
    outline = ForestOutline,
    error = ForestError
)

@Composable
fun SenzhiTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = SenzhiLightColorScheme,
        typography = Typography,
        content = content
    )
}
