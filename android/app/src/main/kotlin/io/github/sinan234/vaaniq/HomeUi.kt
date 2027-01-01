package io.github.sinan234.vaaniq

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.sin

internal enum class VoiceState(val label: String) {
    IDLE("Tap to talk"), LISTENING("Listening… speak now"), THINKING("Thinking on-device…"),
    SPEAKING("Vaaniq"), ERROR("Let's fix that"),
}

internal data class HomeArgs(
    val state: VoiceState, val status: String, val partial: String, val lastReply: String,
    val input: String, val modelReady: Boolean, val packMissing: Boolean, val micDenied: Boolean,
    val modelState: ModelState = ModelState.NotDownloaded,
)

internal data class HomeActions(
    val onOrb: () -> Unit, val onSettings: () -> Unit, val onHistory: () -> Unit,
    val onInputChange: (String) -> Unit, val onSend: () -> Unit, val onChip: (String) -> Unit,
    val onDownloadPack: () -> Unit, val onUseUsEnglish: () -> Unit, val onAllowMic: () -> Unit,
    val onDownloadModel: () -> Unit = {},
)

@Composable
internal fun HomeScreen(args: HomeArgs, actions: HomeActions) {
    Surface(modifier = Modifier.fillMaxSize(), color = VaaniqBackground) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val compact = maxHeight < 700.dp || maxWidth < 360.dp
            val orbSize = when {
                maxWidth < 360.dp -> 190.dp
                compact -> 220.dp
                maxWidth > 600.dp -> 320.dp
                else -> 264.dp
            }
            Column(
                modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
                    .verticalScroll(rememberScrollState()).imePadding().padding(horizontal = if (compact) 14.dp else 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                TopBar(actions, compact)
                HudOrb(args.state, orbSize, actions.onOrb)
                Text(args.state.label, fontSize = if (compact) 22.sp else 27.sp,
                    fontWeight = FontWeight.SemiBold, color = Color.White, textAlign = TextAlign.Center,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(args.status, style = MaterialTheme.typography.bodyMedium, color = Color(0xFFB9B9CC),
                    textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 5.dp).widthIn(max = 560.dp))
                ModelCard(args.modelState, actions.onDownloadModel)
                TranscriptCard(args)
                if (args.packMissing) PackCard(actions)
                if (args.micDenied) MicCard(actions)
                Spacer(Modifier.weight(1f))
                SuggestionChips(actions.onChip)
                Composer(args, actions, compact)
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun TopBar(actions: HomeActions, compact: Boolean) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(34.dp).shadow(10.dp, CircleShape).clip(CircleShape)
                .background(Brush.linearGradient(listOf(VaaniqAccent, VaaniqTeal))),
                contentAlignment = Alignment.Center) {
                Text("V", color = Color.White, fontWeight = FontWeight.Black, fontSize = 18.sp)
            }
            Text("Vaaniq", fontSize = 21.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (!compact) {
                Box(Modifier.clip(RoundedCornerShape(50)).background(Color(0xFF13251F))
                    .padding(horizontal = 10.dp, vertical = 5.dp)) {
                    Text("● Private", color = VaaniqTeal, fontSize = 12.sp, maxLines = 1)
                }
            }
            listOf("◷" to actions.onHistory, "⚙" to actions.onSettings).forEach { (glyph, click) ->
                Box(Modifier.size(48.dp).clip(CircleShape).background(VaaniqSurface)
                    .semantics { contentDescription = if (glyph == "◷") "History" else "Settings" }
                    .clickable(onClick = click), contentAlignment = Alignment.Center) {
                    Text(glyph, color = Color.White, fontSize = 19.sp, maxLines = 1)
                }
            }
        }
    }
}


@Composable
private fun HudOrb(state: VoiceState, orbSize: androidx.compose.ui.unit.Dp, onOrb: () -> Unit) {
    val transition = rememberInfiniteTransition(label = "hud")
    val rotation by transition.animateFloat(0f, 360f,
        infiniteRepeatable(tween(if (state == VoiceState.LISTENING) 5000 else 16000, easing = LinearEasing)), label = "rot")
    val pulse by transition.animateFloat(0.96f, if (state == VoiceState.LISTENING) 1.08f else 1.02f,
        infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "pulse")
    Box(Modifier.size(orbSize).semantics { contentDescription = "Vaaniq orb, ${state.name.lowercase()}, tap to talk" }
        .clickable(onClick = onOrb), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val c = Offset(size.width / 2f, size.height / 2f)
            val r = size.minDimension / 2f
            drawCircle(Brush.radialGradient(listOf(Color(0x447C6CFF), Color.Transparent), c, r), r, c)
            // 3D depth: offset shadow disc + specular core
            drawCircle(Color(0xFF05050A), r * 0.52f * pulse, Offset(c.x, c.y + r * 0.10f))
            drawCircle(Brush.radialGradient(orbColors(state),
                Offset(c.x - r * 0.22f, c.y - r * 0.28f), r * 0.62f), r * 0.52f * pulse, c)
            drawCircle(Color.White.copy(alpha = 0.9f), r * 0.045f, Offset(c.x - r * 0.20f, c.y - r * 0.24f))
            // Jarvis HUD rings, arcs and ticks
            listOf(0.68f to 3f, 0.82f to 2f, 0.96f to 4f).forEachIndexed { i, (f, w) ->
                drawCircle(if (i == 1) VaaniqTeal.copy(alpha = 0.55f) else VaaniqAccent.copy(alpha = 0.65f),
                    r * f, c, style = Stroke(w))
            }
            for (i in 0 until 3) {
                drawArc(VaaniqTeal, rotation + i * 120f, 58f, false,
                    Offset(c.x - r * 0.89f, c.y - r * 0.89f), Size(r * 1.78f, r * 1.78f), style = Stroke(7f))
                drawArc(VaaniqAccent, -rotation + i * 120f, 34f, false,
                    Offset(c.x - r * 0.75f, c.y - r * 0.75f), Size(r * 1.5f, r * 1.5f), style = Stroke(5f))
            }
            for (i in 0 until 36) {
                val a = Math.toRadians((i * 10 + rotation / 4f).toDouble())
                val inner = if (i % 3 == 0) 0.90f else 0.94f
                drawLine(Color(0xFF8F86FF), Offset(c.x + (r * inner * cos(a)).toFloat(), c.y + (r * inner * sin(a)).toFloat()),
                    Offset(c.x + (r * 0.985f * cos(a)).toFloat(), c.y + (r * 0.985f * sin(a)).toFloat()), 2.5f)
            }
        }
        Text(if (state == VoiceState.LISTENING) "Listening" else "Tap", color = Color.White,
            fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

private fun orbColors(state: VoiceState): List<Color> = when (state) {
    VoiceState.LISTENING -> listOf(Color(0xFF7FF5DF), VaaniqTeal, Color(0xFF1450B4))
    VoiceState.ERROR -> listOf(Color(0xFFFFD28A), Color(0xFFF59E0B), Color(0xFF7C2D12))
    else -> listOf(Color(0xFFD6D0FF), VaaniqAccent, Color(0xFF1D4ED8))
}

@Composable
private fun ModelCard(modelState: ModelState, onDownload: () -> Unit) {
    if (modelState == ModelState.Ready) return
    Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(top = 12.dp)
        .shadow(12.dp, RoundedCornerShape(22.dp)).clip(RoundedCornerShape(22.dp))
        .background(Brush.linearGradient(listOf(Color(0xFF1D1B36), VaaniqSurface))).padding(16.dp)) {
        when (modelState) {
            is ModelState.Downloading -> {
                Text("Downloading Qwen 0.5B · ${modelState.percent}%", color = Color.White, fontWeight = FontWeight.SemiBold)
                LinearProgressIndicator(progress = { modelState.percent / 100f },
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp).height(8.dp).clip(RoundedCornerShape(50)),
                    color = VaaniqTeal, trackColor = Color(0xFF2A2A44))
                Text("${modelState.downloadedMb} MB of 469 MiB · keep Vaaniq open", color = Color(0xFFB9B9CC),
                    modifier = Modifier.padding(top = 7.dp))
            }
            ModelState.Verifying -> Text("Verifying model…", color = Color.White, fontWeight = FontWeight.SemiBold)
            is ModelState.Failed -> {
                Text(modelState.message, color = Color.White, fontWeight = FontWeight.SemiBold)
                Button(onClick = onDownload, modifier = Modifier.padding(top = 10.dp)) { Text("Resume download") }
            }
            else -> {
                Text("Download the on-device model", color = Color.White, fontWeight = FontWeight.SemiBold)
                Text("Qwen 0.5B · 469 MiB · once, then fully offline.", color = Color(0xFFB9B9CC),
                    modifier = Modifier.padding(top = 4.dp))
                Button(onClick = onDownload, modifier = Modifier.padding(top = 10.dp)) { Text("Download model") }
            }
        }
    }
}

@Composable
private fun TranscriptCard(args: HomeArgs) {
    val text = args.partial.ifBlank { args.lastReply }
    if (text.isBlank()) return
    Box(Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(top = 12.dp)
        .clip(RoundedCornerShape(20.dp)).background(VaaniqSurface).padding(15.dp)) {
        Text(text, color = if (args.partial.isNotBlank()) Color(0xFFB9B9CC) else Color.White,
            style = MaterialTheme.typography.bodyLarge, maxLines = 4, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun PackCard(actions: HomeActions) {
    Column(Modifier.fillMaxWidth().padding(top = 12.dp).clip(RoundedCornerShape(20.dp))
        .background(Color(0xFF2A2118)).padding(16.dp)) {
        Text("The offline English voice pack isn't downloaded yet.", color = Color.White, fontWeight = FontWeight.SemiBold)
        Row(Modifier.padding(top = 10.dp)) {
            Button(onClick = actions.onDownloadPack) { Text("Download pack") }
        }
    }
}

@Composable
private fun MicCard(actions: HomeActions) {
    Row(Modifier.fillMaxWidth().padding(top = 12.dp).clip(RoundedCornerShape(20.dp))
        .background(VaaniqSurface).padding(14.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text("Microphone is off.", color = Color.White, modifier = Modifier.weight(1f))
        Button(onClick = actions.onAllowMic) { Text("Allow") }
    }
}

@Composable
private fun SuggestionChips(onChip: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("Open Gmail", "Draft email…", "Remember that…", "What can you do?").forEach { chip ->
            Box(Modifier.clip(RoundedCornerShape(50)).background(VaaniqSurface)
                .clickable { onChip(chip) }.padding(horizontal = 14.dp, vertical = 9.dp)) {
                Text(chip, color = Color(0xFFE6E6F2), fontSize = 13.sp, maxLines = 1)
            }
        }
    }
}

@Composable
private fun Composer(args: HomeArgs, actions: HomeActions, compact: Boolean) {
    Row(Modifier.widthIn(max = 640.dp).fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        OutlinedTextField(value = args.input, onValueChange = actions.onInputChange,
            placeholder = { Text("Ask Vaaniq…", color = Color(0xFF8E8EA3), maxLines = 1) },
            singleLine = true, shape = RoundedCornerShape(50),
            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White,
                unfocusedTextColor = Color.White, focusedBorderColor = VaaniqAccent,
                unfocusedBorderColor = Color(0xFF33334D), focusedContainerColor = VaaniqSurface,
                unfocusedContainerColor = VaaniqSurface), modifier = Modifier.weight(1f))
        Box(Modifier.size(52.dp).shadow(10.dp, CircleShape).clip(CircleShape)
            .background(if (args.state == VoiceState.LISTENING) VaaniqTeal else VaaniqAccent)
            .semantics { contentDescription = "Voice button" }.clickable(onClick = actions.onOrb),
            contentAlignment = Alignment.Center) {
            Text("🎙", fontSize = 20.sp, maxLines = 1)
        }
        if (!compact || args.input.isNotBlank()) {
            Button(onClick = actions.onSend, enabled = args.state != VoiceState.THINKING,
                shape = RoundedCornerShape(50)) { Text("Send", maxLines = 1) }
        }
    }
}
