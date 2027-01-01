package io.github.sinan234.vaaniq

/**
 * PLAN-V2 P3 home + real navigation shell.
 *
 * The five tabs (Home / Actions / Memory / History / Settings) are the
 * only Settings/History surfaces (no duplicate sheets). Pages use the
 * SessionRuntime's single VaaniqData instance — never a second store —
 * and every toggle/rule/memory change refreshes the session core.
 * Optional HomeArgs fields
 * (level, messages, reduceMotion, diagnostic) let the core agent wire live
 * session state through later without another UI change — defaults
 * keep the current call site compiling and behaving.
 */

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal enum class VoiceState(val label: String) {
    IDLE("Tap to talk"), LISTENING("Listening… speak now"), THINKING("Thinking on-device…"),
    SPEAKING("Vaaniq"), WAITING("Your turn"), ERROR("Let's fix that"),
}

internal data class HomeArgs(
    val state: VoiceState, val status: String, val partial: String, val lastReply: String,
    val input: String, val modelReady: Boolean, val packMissing: Boolean, val micDenied: Boolean,
    val modelState: ModelState = ModelState.NotDownloaded,
    /** 0f..1f mic level for hero reactivity (core: SessionRuntime.level). */
    val level: Float = 0f,
    /** Session messages for the History page; empty falls back to the sheet. */
    val messages: List<Msg> = emptyList(),
    /** Stored preference from core; OR-ed with the store + system setting. */
    val reduceMotion: Boolean = false,
    /** Last transcript -> intent -> result line (core diagnostics). */
    val diagnostic: String = "",
    /** True when a call needs READ_CONTACTS; shows the allow-contacts card. */
    val contactsMissing: Boolean = false,
)

internal data class HomeActions(
    val onOrb: () -> Unit,
    val onInputChange: (String) -> Unit, val onSend: () -> Unit, val onChip: (String) -> Unit,
    val onDownloadPack: () -> Unit, val onUseUsEnglish: () -> Unit, val onAllowMic: () -> Unit,
    val onDownloadModel: () -> Unit = {},
    val onAllowContacts: () -> Unit = {},
)

@Composable
internal fun HomeScreen(args: HomeArgs, actions: HomeActions) {
    val context = LocalContext.current
    // Single shared instance from the runtime: a second VaaniqData here
    // meant Settings toggles never reached the session core.
    val runtime = remember(context) { SessionRuntime.get(context) }
    val data = runtime.data
    var tabName by rememberSaveable { mutableStateOf(VaaniqTab.HOME.name) }
    val tab = VaaniqTab.entries.firstOrNull { it.name == tabName } ?: VaaniqTab.HOME
    var refresh by remember { mutableIntStateOf(0) }

    // Store reads are fail-closed in VaaniqData; UI must never crash on a
    // corrupt sealed file, so pages degrade to empty/defaults instead.
    val storedReduceMotion = remember(refresh, tab) {
        runCatching { data.reduceMotion }.getOrDefault(false)
    }
    val reduceMotion = rememberReduceMotion(args.reduceMotion || storedReduceMotion)
    val memories = remember(refresh, tab) {
        runCatching { data.memories() }.getOrDefault(emptyList())
    }
    val rules = remember(refresh, tab) {
        runCatching { data.rules() }.getOrDefault(emptyList())
    }

    Surface(modifier = Modifier.fillMaxSize(), color = VaaniqBackground) {
        Box(Modifier.fillMaxSize()) {
            NebulaBackground(args.state, reduceMotion)
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val compact = maxHeight < 700.dp || maxWidth < 360.dp
                val heroSize = minOf(maxWidth * 0.84f, maxHeight * 0.44f, 340.dp)
                    .coerceAtLeast(180.dp)
                Column(
                    Modifier.fillMaxSize().statusBarsPadding().imePadding()
                        .padding(horizontal = if (compact) 14.dp else 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    when (tab) {
                        VaaniqTab.HOME -> HomeTab(
                            args, actions, compact, heroSize, reduceMotion,
                        )
                        VaaniqTab.ACTIONS -> ActionsPage(
                            rules = rules,
                            onChip = { chip ->
                                tabName = VaaniqTab.HOME.name
                                actions.onChip(chip)
                            },
                            onAddRule = { trigger, value ->
                                runCatching {
                                    data.addRule(
                                        CustomRule(trigger, ruleKind(value), value, "Done."),
                                    )
                                }
                                runtime.refreshSettings()
                                refresh++
                            },
                        )
                        VaaniqTab.MEMORY -> MemoryPage(
                            memories = memories,
                            onChip = { chip ->
                                tabName = VaaniqTab.HOME.name
                                actions.onChip(chip)
                            },
                            onForget = { memory ->
                                runCatching { data.forget(memory) }
                                runtime.refreshSettings()
                                refresh++
                            },
                        )
                        VaaniqTab.HISTORY -> HistoryPage(
                            messages = args.messages,
                            lastReply = args.lastReply,
                            partial = args.partial,
                        )
                        VaaniqTab.SETTINGS -> SettingsPage(
                            args = SettingsArgs(
                                language = runCatching { data.language }
                                    .getOrDefault("en-IN"),
                                modelState = args.modelState,
                                continuousListening = runCatching {
                                    data.continuousListening
                                }.getOrDefault(true),
                                speakReplies = runCatching { data.speakReplies }
                                    .getOrDefault(true),
                                reduceMotion = storedReduceMotion,
                                confirmBeforeActions = runCatching {
                                    data.confirmBeforeActions
                                }.getOrDefault(false),
                            ),
                            actions = SettingsActions(
                                onLanguage = { lang ->
                                    runCatching { data.language = lang }
                                    runtime.refreshSettings()
                                    refresh++
                                },
                                onDownload = actions.onDownloadModel,
                                onToggle = { key, value ->
                                    runCatching {
                                        when (key) {
                                            "continuous" -> data.continuousListening = value
                                            "speak" -> data.speakReplies = value
                                            "motion" -> data.reduceMotion = value
                                            "confirm" -> data.confirmBeforeActions = value
                                        }
                                    }
                                    // Core must see toggle changes immediately.
                                    runtime.refreshSettings()
                                    refresh++
                                },
                            ),
                        )
                    }
                }
            }
            VaaniqBottomNav(
                selected = tab,
                onTab = { selected ->
                    tabName = selected.name
                    refresh++
                },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

private fun ruleKind(value: String): String = when {
    value.trim().lowercase() in IntentRouter.KNOWN_APPS -> "open_app"
    value.startsWith("https://") -> "open_url"
    else -> "speak"
}

@Composable
private fun HomeTab(
    args: HomeArgs,
    actions: HomeActions,
    compact: Boolean,
    heroSize: androidx.compose.ui.unit.Dp,
    reduceMotion: Boolean,
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        TopBar(compact)
        JarvisHero(
            state = args.state,
            audioLevel = args.level,
            reduceMotion = reduceMotion,
            heroSize = heroSize,
            onOrb = actions.onOrb,
        )
        Text(
            args.state.label,
            fontSize = if (compact) 23.sp else 29.sp,
            fontWeight = FontWeight.Bold,
            color = VaaniqInk,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            args.status,
            style = MaterialTheme.typography.bodyMedium,
            color = VaaniqMuted,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 5.dp).widthIn(max = 560.dp),
        )
        ModelCard(args.modelState, actions.onDownloadModel)
        TranscriptCard(args)
        if (args.packMissing) PackCard(actions)
        if (args.micDenied) MicCard(actions)
        if (args.contactsMissing) ContactsCard(actions)
        if (args.diagnostic.isNotBlank()) DiagnosticCard(args.diagnostic)
        Spacer(Modifier.height(16.dp))
        SuggestionChips(actions.onChip)
        Composer(args, actions, compact)
        // Clearance so scrollable content never hides under the bottom nav.
        Spacer(Modifier.height(112.dp))
    }
}

@Composable
private fun TopBar(compact: Boolean) {
    Row(
        Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(top = 10.dp),
        Arrangement.SpaceBetween, Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SoundwaveMark(38.dp)
            Column {
                Text("Vaaniq", color = VaaniqInk, fontSize = 21.sp,
                    fontWeight = FontWeight.Bold, maxLines = 1)
                Text("ON-DEVICE ASSISTANT", color = VaaniqMuted, fontSize = 9.sp,
                    fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
        if (!compact) {
            Box(
                Modifier.clip(RoundedCornerShape(50)).background(Color(0xFF0B2A26))
                    .padding(horizontal = 11.dp, vertical = 6.dp),
            ) {
                Text("● Private · English", color = VaaniqTeal, fontSize = 12.sp, maxLines = 1)
            }
        }
    }
}

@Composable
private fun ModelCard(modelState: ModelState, onDownload: () -> Unit) {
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
private fun TranscriptCard(args: HomeArgs) {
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
private fun PackCard(actions: HomeActions) {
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
private fun MicCard(actions: HomeActions) {
    GlassPanel(Modifier.padding(top = 14.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text("Microphone is off.", color = VaaniqInk, modifier = Modifier.weight(1f))
            Button(onClick = actions.onAllowMic) { Text("Allow") }
        }
    }
}

@Composable
private fun ContactsCard(actions: HomeActions) {
    GlassPanel(Modifier.padding(top = 14.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text("Vaaniq needs contacts access to call people by name.",
                color = VaaniqInk, modifier = Modifier.weight(1f).padding(end = 10.dp))
            Button(onClick = actions.onAllowContacts) { Text("Allow") }
        }
    }
}

@Composable
private fun DiagnosticCard(diagnostic: String) {
    GlassPanel(Modifier.padding(top = 14.dp)) {
        Text("LAST ACTION", color = VaaniqCyan, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        Text(diagnostic, color = VaaniqMuted, fontSize = 12.sp,
            modifier = Modifier.padding(top = 4.dp), maxLines = 3,
            overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SuggestionChips(onChip: (String) -> Unit) {
    Row(
        Modifier.widthIn(max = 640.dp).fillMaxWidth()
            .horizontalScroll(rememberScrollState()).padding(bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        listOf("Open Gmail", "Draft email…", "Call…", "Remember that…", "What can you do?")
            .forEach { chip ->
                Box(
                    Modifier.clip(RoundedCornerShape(50))
                        .background(VaaniqSurface.copy(alpha = 0.85f))
                        .semantics { contentDescription = chip }
                        .clickable { onChip(chip) }
                        .padding(horizontal = 15.dp, vertical = 10.dp),
                ) {
                    Text(chip, color = VaaniqInk, fontSize = 13.sp, maxLines = 1)
                }
            }
    }
}

@Composable
private fun Composer(args: HomeArgs, actions: HomeActions, compact: Boolean) {
    Row(
        Modifier.widthIn(max = 640.dp).fillMaxWidth(),
        Arrangement.spacedBy(9.dp), Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = args.input,
            onValueChange = actions.onInputChange,
            placeholder = { Text("Ask Vaaniq…", color = VaaniqMuted, maxLines = 1) },
            singleLine = true,
            shape = RoundedCornerShape(50),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = VaaniqInk, unfocusedTextColor = VaaniqInk,
                focusedBorderColor = VaaniqCyan, unfocusedBorderColor = VaaniqPanelEdge,
                focusedContainerColor = VaaniqSurface.copy(alpha = 0.85f),
                unfocusedContainerColor = VaaniqSurface.copy(alpha = 0.85f),
            ),
            modifier = Modifier.weight(1f),
        )
        Box(
            Modifier.size(54.dp).clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        if (args.state == VoiceState.LISTENING) {
                            listOf(VaaniqTeal, Color(0xFF0B6B5C))
                        } else {
                            listOf(VaaniqCyan, Color(0xFF1450B4))
                        },
                    ),
                )
                .semantics {
                    contentDescription = "Voice button"
                    role = Role.Button
                }
                .clickable(onClick = actions.onOrb),
            contentAlignment = Alignment.Center,
        ) {
            MicIcon()
        }
        if (!compact || args.input.isNotBlank()) {
            Button(
                onClick = actions.onSend,
                enabled = args.state != VoiceState.THINKING,
                shape = RoundedCornerShape(50),
            ) { Text("Send", maxLines = 1) }
        }
    }
}

/** Drawn mic (no emoji/glyph): capsule + arc + stem. */
@Composable
private fun MicIcon() {
    Canvas(Modifier.size(24.dp)) {
        val w = size.width
        val h = size.height
        drawRoundRect(
            Color.White,
            topLeft = Offset(w * 0.38f, h * 0.08f),
            size = Size(w * 0.24f, h * 0.46f),
            cornerRadius = CornerRadius(w * 0.12f),
        )
        drawArc(
            Color.White, 0f, 180f, false,
            topLeft = Offset(w * 0.20f, h * 0.28f),
            size = Size(w * 0.60f, h * 0.48f),
            style = Stroke(width = w * 0.09f, cap = StrokeCap.Round),
        )
        drawLine(
            Color.White, Offset(w * 0.5f, h * 0.76f), Offset(w * 0.5f, h * 0.94f),
            strokeWidth = w * 0.09f, cap = StrokeCap.Round,
        )
    }
}
