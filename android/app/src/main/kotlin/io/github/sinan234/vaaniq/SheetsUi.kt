package io.github.sinan234.vaaniq

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
    val memories: List<String>,
    val ruleCount: Int,
    val trigger: String,
    val ruleValue: String,
)

internal data class SettingsActions(
    val onLanguage: (String) -> Unit,
    val onDownload: () -> Unit,
    val onTriggerChange: (String) -> Unit,
    val onRuleValueChange: (String) -> Unit,
    val onAddRule: (String, String) -> Unit,
    val onDismiss: () -> Unit,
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
            modifier = Modifier.fillMaxWidth().padding(horizontal = 22.dp).padding(bottom = 30.dp),
        ) {
            Text("Settings", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Spacer(Modifier.height(16.dp))
            Text("Voice language", color = Color.White, fontWeight = FontWeight.SemiBold)
            Text(
                "English only for now, until speech is perfect.",
                color = Color(0xFFB9B9CC),
                modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LanguageChip("English (India)", args.language == "en-IN") { actions.onLanguage("en-IN") }
                LanguageChip("English (US)", args.language == "en-US") { actions.onLanguage("en-US") }
            }
            Spacer(Modifier.height(20.dp))
            Text("Model", color = Color.White, fontWeight = FontWeight.SemiBold)
            Text(
                if (args.modelReady) "Qwen 0.5B ready, fully offline." else "Qwen 0.5B not downloaded yet.",
                color = Color(0xFFB9B9CC),
                modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
            )
            if (!args.modelReady) {
                Button(onClick = actions.onDownload) { Text("Download Qwen 0.5B (469 MiB)") }
            }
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
