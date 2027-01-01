package io.github.sinan234.vaaniq

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// PLAN-V2 P3 palette: deep-space navy, cyan/teal energy, violet accent.
// Matches the approved licensed-Lottie hero direction (not SceneView).
internal val VaaniqBackground = Color(0xFF05070F)
internal val VaaniqSurface = Color(0xFF141A2E)
internal val VaaniqSurfaceMuted = Color(0xFF10182A)
internal val VaaniqPanelEdge = Color(0xFF2A3358)
internal val VaaniqAccent = Color(0xFF8B7CFF)
internal val VaaniqCyan = Color(0xFF37E6FF)
internal val VaaniqTeal = Color(0xFF00E5C0)
internal val VaaniqInk = Color(0xFFF4F7FF)
internal val VaaniqMuted = Color(0xFF9AA6C7)
internal val VaaniqAmber = Color(0xFFF59E0B)

@Composable
internal fun VaaniqTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = VaaniqCyan,
            secondary = VaaniqTeal,
            tertiary = VaaniqAccent,
            background = VaaniqBackground,
            surface = VaaniqSurface,
            onBackground = VaaniqInk,
            onSurface = VaaniqInk,
            surfaceVariant = VaaniqSurfaceMuted,
            primaryContainer = Color(0xFF1B2A52),
            outline = VaaniqPanelEdge,
        ),
        content = content,
    )
}
