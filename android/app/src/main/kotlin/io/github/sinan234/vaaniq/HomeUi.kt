package io.github.sinan234.vaaniq

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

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

internal enum class VoiceState { IDLE, LISTENING, THINKING, SPEAKING, ERROR }

internal data class HomeArgs(
    val state: VoiceState,
    val status: String,
    val partial: String,
    val lastReply: String,
    val input: String,
    val modelReady: Boolean,
    val packMissing: Boolean,
    val micDenied: Boolean,
)

internal data class HomeActions(
    val onOrb: () -> Unit,
    val onSettings: () -> Unit,
    val onHistory: () -> Unit,
    val onInputChange: (String) -> Unit,
    val onSend: () -> Unit,
    val onChip: (String) -> Unit,
    val onDownloadPack: () -> Unit,
    val onUseUsEnglish: () -> Unit,
    val onAllowMic: () -> Unit,
)

@Composable
internal fun HomeScreen(args: HomeArgs, actions: HomeActions) {
    Surface(modifier = Modifier.fillMaxSize(), color = VaaniqBackground) {
        Column(
            modifier = Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            TopBar(actions)
            Spacer(Modifier.height(12.dp))
            OrbHero(args.state, actions.onOrb)
            Text(
                stateLabel(args.state),
                fontSize = 26.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                textAlign = TextAlign.Center,
            )
            Text(
                args.status,
                style = MaterialTheme.typography.bodyMedium,
                color = Color(0xFFB9B9CC),
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 6.dp),
            )
            TranscriptCard(args)
            if (args.packMissing) {
                PackCard(actions)
            }
            if (args.micDenied) {
                MicCard(actions)
            }
            Spacer(Modifier.weight(1f))
            SuggestionChips(actions.onChip)
            Composer(args, actions)
            Spacer(Modifier.height(18.dp))
        }
    }
}

@Composable
private fun TopBar(actions: HomeActions) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Vaaniq", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier.clip(RoundedCornerShape(50))
                    .background(Color(0xFF1D2B28)).padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
                Text("● On-device · Private", color = VaaniqTeal, fontSize = 12.sp)
            }
            TextButton(onClick = actions.onHistory) { Text("History", color = Color(0xFFB9B9CC)) }
            TextButton(onClick = actions.onSettings) { Text("Settings", color = Color.White) }
        }
    }
}

@Composable
private fun OrbHero(state: VoiceState, onOrb: () -> Unit) {
    val transition = rememberInfiniteTransition(label = "orb")
    val breathe by transition.animateFloat(
        initialValue = 0.96f,
        targetValue = when (state) {
            VoiceState.LISTENING -> 1.10f
            VoiceState.THINKING -> 1.04f
            VoiceState.SPEAKING -> 1.08f
            else -> 1.02f
        },
        animationSpec = infiniteRepeatable(
            tween(if (state == VoiceState.IDLE) 2200 else 700),
            RepeatMode.Reverse,
        ),
        label = "breathe",
    )
    Box(
        modifier = Modifier.size(240.dp)
            .semantics { contentDescription = "Vaaniq orb, ${state.name.lowercase()}, tap to talk" }
            .clickable(onClick = onOrb),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(220.dp)) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val radius = size.minDimension / 2f * breathe
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x557C6CFF), Color.Transparent),
                    center = center,
                    radius = radius,
                ),
                radius = radius,
                center = center,
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = orbColors(state),
                    center = Offset(center.x - radius * 0.3f, center.y - radius * 0.35f),
                    radius = radius * 0.78f,
                ),
                radius = radius * 0.78f,
                center = center,
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.85f),
                radius = radius * 0.07f,
                center = Offset(center.x - radius * 0.28f, center.y - radius * 0.34f),
            )
        }
        Text(
            if (state == VoiceState.LISTENING) "Listening" else "Tap",
            color = Color.White,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

private fun orbColors(state: VoiceState): List<Color> = when (state) {
    VoiceState.LISTENING -> listOf(Color(0xFF7FF5DF), VaaniqTeal, Color(0xFF1450B4))
    VoiceState.ERROR -> listOf(Color(0xFFFFD28A), Color(0xFFF59E0B), Color(0xFF7C2D12))
    else -> listOf(Color(0xFFB7ADFF), VaaniqAccent, Color(0xFF1D4ED8))
}

private fun stateLabel(state: VoiceState): String = when (state) {
    VoiceState.IDLE -> "Tap to talk"
    VoiceState.LISTENING -> "Listening… speak now"
    VoiceState.THINKING -> "Thinking on-device…"
    VoiceState.SPEAKING -> "Vaaniq"
    VoiceState.ERROR -> "Let's fix that"
}

@Composable
private fun TranscriptCard(args: HomeArgs) {
    val text = args.partial.ifBlank { args.lastReply }
    if (text.isBlank()) {
        return
    }
    Box(
        modifier = Modifier.fillMaxWidth().padding(top = 16.dp)
            .clip(RoundedCornerShape(20.dp)).background(VaaniqSurface).padding(16.dp),
    ) {
        Text(
            text,
            color = if (args.partial.isNotBlank()) Color(0xFFB9B9CC) else Color.White,
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

@Composable
private fun PackCard(actions: HomeActions) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
            .clip(RoundedCornerShape(20.dp)).background(Color(0xFF2A2118)).padding(16.dp),
    ) {
        Text(
            "The offline English voice pack isn't downloaded yet.",
            color = Color.White,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            "Vaaniq listens on-device only, so Android needs this pack once.",
            color = Color(0xFFD8CFC2),
            modifier = Modifier.padding(top = 4.dp),
        )
        Row(modifier = Modifier.padding(top = 10.dp)) {
            Button(onClick = actions.onDownloadPack) { Text("Download pack") }
            TextButton(onClick = actions.onUseUsEnglish) { Text("Use English (US)") }
        }
    }
}

@Composable
private fun MicCard(actions: HomeActions) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
            .clip(RoundedCornerShape(20.dp)).background(VaaniqSurface).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text("Microphone is off. Typing still works.", color = Color.White)
        Button(onClick = actions.onAllowMic) { Text("Allow") }
    }
}

@Composable
private fun SuggestionChips(onChip: (String) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        listOf("Open Gmail", "Remember that…", "What can you do?").forEach { chip ->
            Box(
                modifier = Modifier.clip(RoundedCornerShape(50)).background(VaaniqSurface)
                    .clickable { onChip(chip) }.padding(horizontal = 14.dp, vertical = 9.dp),
            ) {
                Text(chip, color = Color(0xFFE6E6F2), fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun Composer(args: HomeArgs, actions: HomeActions) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        OutlinedTextField(
            value = args.input,
            onValueChange = actions.onInputChange,
            placeholder = { Text("Ask Vaaniq…", color = Color(0xFF8E8EA3)) },
            singleLine = true,
            shape = RoundedCornerShape(50),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = Color.White,
                unfocusedTextColor = Color.White,
                focusedBorderColor = VaaniqAccent,
                unfocusedBorderColor = Color(0xFF33334D),
                focusedContainerColor = VaaniqSurface,
                unfocusedContainerColor = VaaniqSurface,
            ),
            modifier = Modifier.weight(1f),
        )
        Box(
            modifier = Modifier.size(56.dp).clip(CircleShape)
                .background(if (args.state == VoiceState.LISTENING) VaaniqTeal else VaaniqAccent)
                .semantics { contentDescription = "Voice button" }
                .clickable(onClick = actions.onOrb),
            contentAlignment = Alignment.Center,
        ) {
            Text("Mic", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        Button(
            onClick = actions.onSend,
            enabled = args.state != VoiceState.THINKING,
            shape = RoundedCornerShape(50),
        ) { Text("Send") }
    }
}
