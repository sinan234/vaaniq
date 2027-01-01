package io.github.sinan234.vaaniq

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

internal val VaaniqBackground = Color(0xFF0B0B12)
internal val VaaniqSurface = Color(0xFF171724)
internal val VaaniqAccent = Color(0xFF7C6CFF)
internal val VaaniqTeal = Color(0xFF00C2A8)

@Composable
internal fun VaaniqTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = VaaniqAccent,
            secondary = VaaniqTeal,
            background = VaaniqBackground,
            surface = VaaniqSurface,
            onBackground = Color(0xFFF2F2F8),
            onSurface = Color(0xFFF2F2F8),
            surfaceVariant = Color(0xFF23233A),
            primaryContainer = Color(0xFF37306E),
        ),
        content = content,
    )
}
