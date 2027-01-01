package io.github.sinan234.vaaniq

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal data class SettingsArgs(
    val language: String,
    val modelReady: Boolean,
    val modelState: ModelState = ModelState.NotDownloaded,
    val memories: List<String>,
    val ruleCount: Int,
    val trigger: String,
    val ruleValue: String,
    val continuousListening: Boolean = true,
    val speakReplies: Boolean = true,
    val reduceMotion: Boolean = false,
    val confirmBeforeActions: Boolean = false,
)

internal data class SettingsActions(
    val onLanguage: (String) -> Unit,
    val onDownload: () -> Unit,
    val onTriggerChange: (String) -> Unit,
    val onRuleValueChange: (String) -> Unit,
    val onAddRule: (String, String) -> Unit,
    val onDismiss: () -> Unit,
    val onToggle: (String, Boolean) -> Unit = { _, _ -> },
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsSheet(args: SettingsArgs, actions: SettingsActions) {
    ModalBottomSheet(
        onDismissRequest = actions.onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = VaaniqSurface,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp).padding(bottom = 30.dp),
        ) {
            Text("Settings", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Spacer(Modifier.height(16.dp))
            Text("Voice language", color = Color.White, fontWeight = FontWeight.SemiBold)
            Text(
                "English only for now, until speech is perfect.",
                color = Color(0xFFB9B9CC),
                modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
            )
            LanguageChip("English", true) { actions.onLanguage("en-IN") }
            Spacer(Modifier.height(20.dp))
            Text("Model", color = Color.White, fontWeight = FontWeight.SemiBold)
            when (val ms = args.modelState) {
                is ModelState.Downloading -> {
                    Text("Downloading · ${ms.percent}% (${ms.downloadedMb} MB of 469 MiB)",
                        color = Color.White, modifier = Modifier.padding(top = 4.dp))
                    LinearProgressIndicator(progress = { ms.percent / 100f },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).height(8.dp),
                        color = VaaniqTeal, trackColor = Color(0xFF2A2A44))
                }
                ModelState.Verifying -> Text("Verifying model…", color = Color.White,
                    modifier = Modifier.padding(top = 4.dp))
                ModelState.Ready -> Text("Qwen 0.5B ready, fully offline.", color = VaaniqTeal,
                    modifier = Modifier.padding(top = 4.dp))
                is ModelState.Failed -> {
                    Text(ms.message, color = Color(0xFFFFD28A), modifier = Modifier.padding(top = 4.dp, bottom = 8.dp))
                    Button(onClick = actions.onDownload) { Text("Resume download") }
                }
                ModelState.NotDownloaded -> {
                    Text("Qwen 0.5B not downloaded yet.", color = Color(0xFFB9B9CC),
                        modifier = Modifier.padding(top = 4.dp, bottom = 8.dp))
                    Button(onClick = actions.onDownload) { Text("Download Qwen 0.5B (469 MiB)") }
                }
            }
            Spacer(Modifier.height(20.dp))
            Text("Performance & actions", color = Color.White, fontWeight = FontWeight.SemiBold)
            SettingToggle("Keep listening in background", "Continue after opening Gmail or a draft",
                args.continuousListening) { actions.onToggle("continuous", it) }
            SettingToggle("Speak replies", "Read Vaaniq answers aloud",
                args.speakReplies) { actions.onToggle("speak", it) }
            SettingToggle("Reduce motion", "Calmer HUD animation, saves battery",
                args.reduceMotion) { actions.onToggle("motion", it) }
            SettingToggle("Confirm before actions", "Ask before opening apps or links",
                args.confirmBeforeActions) { actions.onToggle("confirm", it) }
            Spacer(Modifier.height(20.dp))
            Text("Memories (${args.memories.size})", color = Color.White, fontWeight = FontWeight.SemiBold)
            args.memories.take(5).forEach { memory ->
                Text("• $memory", color = Color(0xFFD8D8E8), modifier = Modifier.padding(top = 4.dp))
            }
            Spacer(Modifier.height(20.dp))
            Text(
                "Custom actions (${args.ruleCount})",
                color = Color.White,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                "Try: when I say “open mail”, open Gmail. Or paste an https link.",
                color = Color(0xFFB9B9CC),
                modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
            )
            OutlinedTextField(
                value = args.trigger,
                onValueChange = actions.onTriggerChange,
                label = { Text("When I say…") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = args.ruleValue,
                onValueChange = actions.onRuleValueChange,
                label = { Text("Gmail, https link, or text to speak") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            Button(onClick = {
                if (args.trigger.isNotBlank() && args.ruleValue.isNotBlank()) {
                    actions.onAddRule(args.trigger.trim(), args.ruleValue.trim())
                }
            }) { Text("Add custom action") }
        }
    }
}

@Composable
private fun LanguageChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        colors = androidx.compose.material3.ButtonDefaults.buttonColors(
            containerColor = if (selected) VaaniqAccent else Color(0xFF23233A),
            contentColor = Color.White,
        ),
    ) { Text(label) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HistorySheet(messages: List<Msg>, onDismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = VaaniqBackground,
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("History", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color.White)
                TextButton(onClick = onDismiss) { Text("Close") }
            }
            LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp)) {
                items(messages) { message ->
                    MessageBubble(message)
                }
            }
        }
    }
}

@Composable
private fun MessageBubble(message: Msg) {
    Box(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        contentAlignment = if (message.mine) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Text(
            message.text,
            color = Color.White,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.clip(
                RoundedCornerShape(
                    topStart = 20.dp,
                    topEnd = 20.dp,
                    bottomStart = if (message.mine) 20.dp else 6.dp,
                    bottomEnd = if (message.mine) 6.dp else 20.dp,
                ),
            ).background(
                if (message.mine) Color(0xFF37306E) else VaaniqSurface,
            ).padding(horizontal = 14.dp, vertical = 10.dp),
        )
    }
}

@Composable
private fun SettingToggle(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = Color.White)
            Text(subtitle, color = Color(0xFFB9B9CC), fontSize = 13.sp)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
