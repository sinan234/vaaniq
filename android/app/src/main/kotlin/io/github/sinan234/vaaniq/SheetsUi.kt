package io.github.sinan234.vaaniq

/**
 * PLAN-V2 P3: Actions / Memory / History / Settings are real navigation
 * pages (see VaaniqBottomNav). They are the single surface for each —
 * the old duplicate Settings/History bottom sheets were removed.
 */

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal data class SettingsArgs(
    val language: String,
    val modelState: ModelState = ModelState.NotDownloaded,
    val continuousListening: Boolean = true,
    val speakReplies: Boolean = true,
    val reduceMotion: Boolean = false,
    val confirmBeforeActions: Boolean = false,
    val verbosity: String = "NORMAL",
    val accessibilityConsent: Boolean = false,
    val allowWhatsApp: Boolean = false,
    val allowGmail: Boolean = false,
    val allowInstagram: Boolean = false,
    val allowMaps: Boolean = false,
)

internal data class SettingsActions(
    val onLanguage: (String) -> Unit,
    val onDownload: () -> Unit,
    val onToggle: (String, Boolean) -> Unit = { _, _ -> },
)

// ---------------------------------------------------------------- pages

@Composable
internal fun PageTitle(title: String, subtitle: String) {
    Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(top = 10.dp, bottom = 14.dp)) {
        Text(title, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = VaaniqInk, maxLines = 1)
        Text(subtitle, color = VaaniqMuted, fontSize = 13.sp,
            modifier = Modifier.padding(top = 3.dp), maxLines = 2,
            overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun ActionsPage(
    rules: List<CustomRule>,
    onChip: (String) -> Unit,
    onAddRule: (String, String) -> Unit,
) {
    var trigger by remember { mutableStateOf("") }
    var value by remember { mutableStateOf("") }
    Column(
        Modifier.widthIn(max = 640.dp).fillMaxWidth()
            .verticalScroll(rememberScrollState()),
    ) {
        PageTitle("Actions", "Tap one, or say it. Vaaniq keeps listening after it acts.")
        GlassPanel {
            Text("TRY NOW", color = VaaniqCyan, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            listOf("Open Gmail", "Draft email…", "Call…", "Remember that…", "What can you do?")
                .forEach { chip ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                            .background(VaaniqSurfaceMuted)
                            .semantics { contentDescription = chip }
                            .clickable { onChip(chip) }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        Arrangement.SpaceBetween, Alignment.CenterVertically,
                    ) {
                        Text(chip, color = VaaniqInk, fontSize = 15.sp, maxLines = 1)
                        Text("›", color = VaaniqCyan, fontSize = 18.sp, maxLines = 1)
                    }
                    Spacer(Modifier.height(8.dp))
                }
        }
        Spacer(Modifier.height(14.dp))
        GlassPanel {
            Text("YOUR CUSTOM ACTIONS (${rules.size})", color = VaaniqTeal,
                fontSize = 10.sp, fontWeight = FontWeight.Bold)
            if (rules.isEmpty()) {
                Text("None yet. Add one below — for example, when you say " +
                    "“open mail”, Vaaniq opens Gmail.",
                    color = VaaniqMuted, modifier = Modifier.padding(top = 8.dp))
            } else {
                rules.forEach { rule ->
                    Column(Modifier.padding(top = 10.dp)) {
                        Text("“${rule.trigger}”", color = VaaniqInk,
                            fontWeight = FontWeight.SemiBold, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                        Text(rule.value, color = VaaniqMuted, fontSize = 13.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            VaaniqField(trigger, { trigger = it }, "When I say…")
            Spacer(Modifier.height(8.dp))
            VaaniqField(value, { value = it }, "App name, https link, or text to speak")
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = {
                    if (trigger.isNotBlank() && value.isNotBlank()) {
                        onAddRule(trigger.trim(), value.trim())
                        trigger = ""
                        value = ""
                    }
                },
                enabled = trigger.isNotBlank() && value.isNotBlank(),
            ) { Text("Add custom action") }
        }
        Spacer(Modifier.height(110.dp))
    }
}

@Composable
internal fun MemoryPage(
    memories: List<String>,
    onChip: (String) -> Unit,
    onForget: (String) -> Unit,
) {
    Column(
        Modifier.widthIn(max = 640.dp).fillMaxWidth()
            .verticalScroll(rememberScrollState()),
    ) {
        PageTitle("Memory", "Stored encrypted on this phone only. Never uploaded.")
        GlassPanel {
            Text("REMEMBERED (${memories.size})", color = VaaniqCyan,
                fontSize = 10.sp, fontWeight = FontWeight.Bold)
            if (memories.isEmpty()) {
                Text("Nothing remembered yet. Say “Remember that…” and Vaaniq " +
                    "keeps it here, on-device.",
                    color = VaaniqMuted, modifier = Modifier.padding(top = 8.dp))
            } else {
                memories.forEach { memory ->
                    Row(
                        Modifier.fillMaxWidth().padding(top = 10.dp),
                        Arrangement.SpaceBetween, Alignment.CenterVertically,
                    ) {
                        Text(memory, color = VaaniqInk,
                            modifier = Modifier.weight(1f).padding(end = 10.dp))
                        TextButton(onClick = { onForget(memory) }) { Text("Forget") }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Button(onClick = { onChip("Remember that…") }) { Text("Remember something") }
        }
        Spacer(Modifier.height(110.dp))
    }
}

@Composable
internal fun HistoryPage(
    messages: List<Msg>,
    lastReply: String,
    partial: String,
) {
    Column(Modifier.widthIn(max = 640.dp).fillMaxWidth()) {
        PageTitle("History", "This session's conversation with Vaaniq.")
        if (messages.isEmpty()) {
            GlassPanel {
                val latest = partial.ifBlank { lastReply }
                if (latest.isBlank()) {
                    Text("No conversation yet. Tap the core on Home and speak, " +
                        "or type below it.",
                        color = VaaniqMuted)
                } else {
                    Text("LATEST", color = VaaniqCyan, fontSize = 10.sp,
                        fontWeight = FontWeight.Bold)
                    Text(latest, color = VaaniqInk, modifier = Modifier.padding(top = 6.dp))
                }
            }
        } else {
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                items(messages) { message -> MessageBubble(message) }
            }
        }
        Spacer(Modifier.height(110.dp))
    }
}

@Composable
internal fun SettingsPage(args: SettingsArgs, actions: SettingsActions) {
    Column(
        Modifier.widthIn(max = 640.dp).fillMaxWidth()
            .verticalScroll(rememberScrollState()),
    ) {
        PageTitle("Settings", "Voice, model, motion and actions — all on-device.")
        GlassPanel {
            SettingsContent(args, actions)
        }
        Spacer(Modifier.height(14.dp))
        GlassPanel { AttributionContent() }
        Spacer(Modifier.height(110.dp))
    }
}

@Composable
internal fun AttributionContent() {
    Text("ABOUT", color = VaaniqCyan, fontSize = 10.sp, fontWeight = FontWeight.Bold)
    Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        SoundwaveMark(44.dp)
        Column(Modifier.padding(start = 12.dp)) {
            Text("Vaaniq", color = VaaniqInk, fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text("On-device assistant · English", color = VaaniqMuted, fontSize = 12.sp)
        }
    }
    Text(
        "Hero animation: “Orb Ai Assistant” by AsadShiekh and “AI-orb” by " +
            "Stefano, via LottieFiles, used under the Lottie Simple License. " +
            "Full notices ship in THIRD_PARTY_NOTICES.md.",
        color = VaaniqMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 12.dp),
    )
}

@Composable
private fun SettingsContent(
    args: SettingsArgs,
    actions: SettingsActions,
) {
    Text("Voice language", color = VaaniqInk, fontWeight = FontWeight.SemiBold)
    Text(
        "English only for now, until speech is perfect.",
        color = VaaniqMuted,
        modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
    )
    Button(
        onClick = { actions.onLanguage("en-IN") },
        shape = RoundedCornerShape(50),
        colors = ButtonDefaults.buttonColors(
            containerColor = Color(0xFF1B2A52), contentColor = VaaniqCyan,
        ),
    ) { Text(if (args.language == "en-IN") "English (India)" else "English") }
    Spacer(Modifier.height(20.dp))
    Text("Model", color = VaaniqInk, fontWeight = FontWeight.SemiBold)
    when (val ms = args.modelState) {
        is ModelState.Downloading -> {
            Text("Downloading · ${ms.percent}% (${ms.downloadedMb} MB of 469 MiB)",
                color = VaaniqInk, modifier = Modifier.padding(top = 4.dp))
            LinearProgressIndicator(
                progress = { ms.percent / 100f },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).height(8.dp)
                    .clip(RoundedCornerShape(50)),
                color = VaaniqTeal, trackColor = VaaniqPanelEdge,
            )
        }
        ModelState.Verifying -> Text("Verifying model…", color = VaaniqInk,
            modifier = Modifier.padding(top = 4.dp))
        ModelState.Ready -> Text("Qwen 0.5B ready, fully offline.", color = VaaniqTeal,
            modifier = Modifier.padding(top = 4.dp))
        is ModelState.Failed -> {
            Text(ms.message, color = VaaniqAmber,
                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp))
            Button(onClick = actions.onDownload) { Text("Resume download") }
        }
        ModelState.NotDownloaded -> {
            Text("Qwen 0.5B not downloaded yet.", color = VaaniqMuted,
                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp))
            Button(onClick = actions.onDownload) { Text("Download Qwen 0.5B (469 MiB)") }
        }
    }
    Spacer(Modifier.height(20.dp))
    Text("Performance & actions", color = VaaniqInk, fontWeight = FontWeight.SemiBold)
    SettingToggle("Keep listening in background", "Continue after opening Gmail or a draft",
        args.continuousListening) { actions.onToggle("continuous", it) }
    SettingToggle("Speak replies", "Read Vaaniq answers aloud",
        args.speakReplies) { actions.onToggle("speak", it) }
    SettingToggle("Reduce motion", "Pauses the hero animation, saves battery",
        args.reduceMotion) { actions.onToggle("motion", it) }
    SettingToggle("Confirm before actions", "Ask before opening apps or links",
        args.confirmBeforeActions) { actions.onToggle("confirm", it) }
    Spacer(Modifier.height(20.dp))
    Text("Voice agent", color = VaaniqInk, fontWeight = FontWeight.SemiBold)
    Text(
        "Vaaniq speaks before and after every action, in a female voice " +
            "picked from your phone. Verbosity: ${args.verbosity.lowercase()}.",
        color = VaaniqMuted, modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
    )
    Button(onClick = { actions.onToggle("verbosity", true) }) {
        Text("Change verbosity")
    }
    Spacer(Modifier.height(8.dp))
    Button(onClick = { actions.onToggle("voice", true) }) {
        Text("Change / preview female voice")
    }
    Spacer(Modifier.height(12.dp))
    Text("Cross-app control", color = VaaniqInk, fontWeight = FontWeight.SemiBold)
    Text(
        "Off by default. When on, Vaaniq can tap, scroll, type and read " +
            "only in apps you allow below, only when you ask. Banking, " +
            "password and settings screens are always refused.",
        color = VaaniqMuted, modifier = Modifier.padding(top = 2.dp, bottom = 4.dp),
    )
    SettingToggle("Allow cross-app control",
        "Opens Android Accessibility settings to enable Vaaniq",
        args.accessibilityConsent) { actions.onToggle("accessibility", it) }
    SettingToggle("Allow WhatsApp", "Tap, type and read in WhatsApp",
        args.allowWhatsApp) { actions.onToggle("allow:com.whatsapp", it) }
    SettingToggle("Allow Gmail", "Tap, type and read in Gmail",
        args.allowGmail) { actions.onToggle("allow:com.google.android.gm", it) }
    SettingToggle("Allow Instagram", "Tap, scroll and read in Instagram",
        args.allowInstagram) { actions.onToggle("allow:com.instagram.android", it) }
    SettingToggle("Allow Maps", "Tap, scroll and read in Google Maps",
        args.allowMaps) { actions.onToggle("allow:com.google.android.apps.maps", it) }
    Spacer(Modifier.height(12.dp))
    Button(onClick = { actions.onToggle("assistantRole", true) }) {
        Text("Make Vaaniq my assistant")
    }
}

@Composable
private fun MessageBubble(message: ChatMessage) {
    Box(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        contentAlignment = if (message.mine) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Text(
            message.text,
            color = VaaniqInk,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.widthIn(max = 520.dp).clip(
                RoundedCornerShape(
                    topStart = 20.dp, topEnd = 20.dp,
                    bottomStart = if (message.mine) 20.dp else 6.dp,
                    bottomEnd = if (message.mine) 6.dp else 20.dp,
                ),
            ).background(
                if (message.mine) Color(0xFF1B2A52) else VaaniqSurface,
            ).padding(horizontal = 14.dp, vertical = 10.dp),
        )
    }
}

@Composable
internal fun VaaniqField(value: String, onChange: (String) -> Unit, label: String) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label, color = VaaniqMuted, maxLines = 1) },
        singleLine = true,
        shape = RoundedCornerShape(16.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = VaaniqInk, unfocusedTextColor = VaaniqInk,
            focusedBorderColor = VaaniqCyan, unfocusedBorderColor = VaaniqPanelEdge,
            focusedContainerColor = VaaniqSurfaceMuted,
            unfocusedContainerColor = VaaniqSurfaceMuted,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun SettingToggle(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(top = 10.dp),
        Arrangement.SpaceBetween, Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = VaaniqInk)
            Text(subtitle, color = VaaniqMuted, fontSize = 13.sp)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
