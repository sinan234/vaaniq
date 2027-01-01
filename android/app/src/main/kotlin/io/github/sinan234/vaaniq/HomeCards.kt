package io.github.sinan234.vaaniq

/**
 * Home-tab cards (model download, transcript, and fix-it prompts),
 * split out of HomeUi.kt. Same package; used only by HomeTab.
 */

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun ModelCard(modelState: ModelState, onDownload: () -> Unit) {
    if (modelState == ModelState.Ready) return
    GlassPanel(Modifier.padding(top = 14.dp)) {
        when (modelState) {
            is ModelState.Downloading -> {
                Text("Downloading Qwen 0.5B · ${modelState.percent}%",
                    color = VaaniqInk, fontWeight = FontWeight.SemiBold)
                LinearProgressIndicator(
                    progress = { modelState.percent / 100f },
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp).height(8.dp)
                        .clip(RoundedCornerShape(50)),
                    color = VaaniqTeal, trackColor = VaaniqPanelEdge,
                )
                Text("${modelState.downloadedMb} MB of 469 MiB · keep Vaaniq open",
                    color = VaaniqMuted, modifier = Modifier.padding(top = 7.dp))
            }
            ModelState.Verifying -> Text("Verifying model…", color = VaaniqInk,
                fontWeight = FontWeight.SemiBold)
            is ModelState.Failed -> {
                Text(modelState.message, color = VaaniqInk, fontWeight = FontWeight.SemiBold)
                Button(onClick = onDownload, modifier = Modifier.padding(top = 10.dp)) {
                    Text("Resume download")
                }
            }
            else -> {
                Text("Download the on-device model", color = VaaniqInk,
                    fontWeight = FontWeight.SemiBold)
                Text("Qwen 0.5B · 469 MiB · once, then fully offline.", color = VaaniqMuted,
                    modifier = Modifier.padding(top = 4.dp))
                Button(onClick = onDownload, modifier = Modifier.padding(top = 10.dp)) {
                    Text("Download model")
                }
            }
        }
    }
}

@Composable
internal fun TranscriptCard(args: HomeArgs) {
    if (args.partial.isBlank() && args.lastReply.isBlank()) return
    GlassPanel(Modifier.padding(top = 14.dp)) {
        if (args.partial.isNotBlank()) {
            Text("YOU", color = VaaniqCyan, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Text(args.partial, color = VaaniqInk, fontSize = 15.sp,
                modifier = Modifier.padding(top = 3.dp), maxLines = 4,
                overflow = TextOverflow.Ellipsis)
        }
        if (args.lastReply.isNotBlank()) {
            if (args.partial.isNotBlank()) Spacer(Modifier.height(10.dp))
            Text("VAANIQ", color = VaaniqTeal, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Text(args.lastReply, color = VaaniqMuted, fontSize = 15.sp,
                modifier = Modifier.padding(top = 3.dp), maxLines = 4,
                overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun PackCard(actions: HomeActions) {
    GlassPanel(Modifier.padding(top = 14.dp)) {
        Text("The offline English voice pack isn't downloaded yet.", color = VaaniqInk,
            fontWeight = FontWeight.SemiBold)
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = actions.onDownloadPack) { Text("Download pack") }
            Button(onClick = actions.onUseUsEnglish) { Text("Use English (India)") }
        }
    }
}

@Composable
internal fun MicCard(actions: HomeActions) {
    GlassPanel(Modifier.padding(top = 14.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text("Microphone is off.", color = VaaniqInk, modifier = Modifier.weight(1f))
            Button(onClick = actions.onAllowMic) { Text("Allow") }
        }
    }
}

@Composable
internal fun ContactsCard(actions: HomeActions) {
    GlassPanel(Modifier.padding(top = 14.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text("Vaaniq needs contacts access to call people by name.",
                color = VaaniqInk, modifier = Modifier.weight(1f).padding(end = 10.dp))
            Button(onClick = actions.onAllowContacts) { Text("Allow") }
        }
    }
}

@Composable
internal fun DiagnosticCard(diagnostic: String) {
    GlassPanel(Modifier.padding(top = 14.dp)) {
        Text("LAST ACTION", color = VaaniqCyan, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        Text(diagnostic, color = VaaniqMuted, fontSize = 12.sp,
            modifier = Modifier.padding(top = 4.dp), maxLines = 3,
            overflow = TextOverflow.Ellipsis)
    }
}

