package io.github.sinan234.vaaniq

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

/**
 * UI only (Plan V2 P1): observes [SessionRuntime] state, forwards taps and
 * typing. All routing/session state lives in the service-owned core, so
 * backgrounding this Activity (e.g. Gmail in front) loses nothing.
 */
@AndroidEntryPoint
public class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        SessionRuntime.get(this)
        setContent { VaaniqTheme { VaaniqApp() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(VaaniqAssistantSession.EXTRA_START_LISTENING, false)) {
            intent.removeExtra(VaaniqAssistantSession.EXTRA_START_LISTENING)
            val granted = ContextCompat.checkSelfPermission(
                this, Manifest.permission.RECORD_AUDIO,
            ) == PackageManager.PERMISSION_GRANTED
            if (granted) {
                MicForegroundService.start(
                    this, SessionRuntime.get(this).data.language, continuous = false,
                )
            }
        }
    }
}

private fun SessionState.toVoiceState(): VoiceState = when (this) {
    SessionState.Idle -> VoiceState.IDLE
    SessionState.Listening, SessionState.Routing -> VoiceState.LISTENING
    SessionState.Thinking -> VoiceState.THINKING
    SessionState.Speaking -> VoiceState.SPEAKING
    is SessionState.AwaitingSlot, is SessionState.AwaitingConfirm -> VoiceState.WAITING
    is SessionState.Error -> VoiceState.ERROR
}

@Composable
private fun VaaniqApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val runtime = remember { SessionRuntime.get(context) }
    val data = runtime.data
    val models = runtime.models
    val snapshot by runtime.snapshot.collectAsState()
    val messages by runtime.messages.collectAsState()
    val partial by runtime.partial.collectAsState()
    val level by runtime.level.collectAsState()
    val modelState by models.state.collectAsState()

    var input by remember { mutableStateOf("") }
    var packMissing by remember { mutableStateOf(false) }
    var micDenied by remember { mutableStateOf(false) }
    var showPrimer by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { models.refresh() }

    fun startListening() {
        scope.launch {
            when (runtime.stt.packState(data.language)) {
                PackState.INSTALLED -> {
                    packMissing = false
                    micDenied = false
                    // One-shot start; core upgrades to continuous after an
                    // action when the toggle is on (no dropped upgrade).
                    MicForegroundService.start(context, data.language, continuous = false)
                }
                PackState.DOWNLOADABLE -> {
                    packMissing = true
                    runtime.onSpeechError(
                        "Download the English voice pack once, then talk.", fatal = true,
                    )
                }
                PackState.UNSUPPORTED, PackState.UNAVAILABLE -> {
                    packMissing = false
                    runtime.onSpeechError(
                        "Offline English speech isn't available on this phone. Typing still works.",
                        fatal = true,
                    )
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        // Assistant-role invocation opens straight into listening.
        val activity = context as? Activity
        if (activity?.intent?.getBooleanExtra(
                VaaniqAssistantSession.EXTRA_START_LISTENING, false,
            ) == true
        ) {
            activity.intent.removeExtra(VaaniqAssistantSession.EXTRA_START_LISTENING)
            startListening()
        }
    }

    val micPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        if (grants[Manifest.permission.RECORD_AUDIO] == true) {
            micDenied = false
            startListening()
        } else {
            micDenied = true
            runtime.onSpeechError("Microphone is off. Typing still works.", fatal = true)
        }
    }
    val contactsPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        runtime.say(
            if (granted) "Contacts allowed. Ask me to call someone again."
            else "Contacts still off. You can say the number instead.",
        )
    }

    fun downloadModel() {
        if (modelState is ModelState.Downloading || modelState == ModelState.Verifying) return
        scope.launch {
            models.download().onSuccess {
                runtime.say("Model downloaded and verified.")
            }.onFailure { error ->
                Log.w("Vaaniq", "Model download paused", error)
                runtime.say("Download paused. Tap Resume to continue.")
            }
        }
    }

    fun orbTap() {
        val listening = snapshot.state == SessionState.Listening || snapshot.continuous
        if (listening) {
            MicForegroundService.stop(context)
            return
        }
        val granted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) startListening() else showPrimer = true
    }

    if (showPrimer) {
        AlertDialog(
            onDismissRequest = { showPrimer = false },
            title = { Text("Let Vaaniq listen?") },
            text = {
                Text(
                    "Vaaniq listens on this phone only. Your voice is never uploaded. " +
                        "Typing always works without the microphone.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showPrimer = false
                    val activity = context as? Activity
                    val canAsk = activity == null ||
                        ActivityCompat.shouldShowRequestPermissionRationale(
                            activity, Manifest.permission.RECORD_AUDIO,
                        ) || !micDenied
                    if (canAsk) {
                        micPermission.launch(
                            if (Build.VERSION.SDK_INT >= 33) {
                                arrayOf(
                                    Manifest.permission.RECORD_AUDIO,
                                    Manifest.permission.POST_NOTIFICATIONS,
                                )
                            } else {
                                arrayOf(Manifest.permission.RECORD_AUDIO)
                            },
                        )
                    } else {
                        context.startActivity(
                            Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", context.packageName, null),
                            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                }) { Text("Allow microphone") }
            },
            dismissButton = {
                TextButton(onClick = { showPrimer = false }) { Text("Type instead") }
            },
        )
    }

    HomeScreen(
        args = HomeArgs(
            state = snapshot.state.toVoiceState(),
            status = snapshot.status,
            partial = partial,
            lastReply = snapshot.lastReply,
            input = input,
            modelReady = modelState == ModelState.Ready,
            modelState = modelState,
            packMissing = packMissing,
            micDenied = micDenied,
            diagnostic = snapshot.lastDiagnostic,
            contactsMissing = snapshot.needsContactsPermission,
            reduceMotion = data.reduceMotion,
            level = ((level + 2f) / 12f).coerceIn(0f, 1f),
            messages = messages,
        ),
        actions = HomeActions(
            onOrb = { orbTap() },
            onInputChange = { input = it },
            onSend = {
                runtime.submitText(input)
                input = ""
            },
            onChip = { chip ->
                if (chip.endsWith("…")) {
                    input = chip.removeSuffix("…") + " "
                } else {
                    runtime.submitText(chip)
                }
            },
            onDownloadPack = {
                runtime.stt.downloadPack(data.language) { status ->
                    if (status.contains("ready")) packMissing = false
                    // Progress is a status line only — saying every percent
                    // spammed chat rows and TTS. Terminal states are spoken.
                    if (status.contains("%") || status.contains("Checking") ||
                        status.contains("scheduled")
                    ) {
                        runtime.noteStatus(status)
                    } else {
                        runtime.say(status)
                    }
                }
            },
            onUseUsEnglish = {
                data.language = "en-IN"
                packMissing = false
                val granted = ContextCompat.checkSelfPermission(
                    context, Manifest.permission.RECORD_AUDIO,
                ) == PackageManager.PERMISSION_GRANTED
                if (granted) startListening() else showPrimer = true
            },
            onAllowMic = { showPrimer = true },
            onDownloadModel = { downloadModel() },
            onAllowContacts = {
                contactsPermission.launch(Manifest.permission.READ_CONTACTS)
            },
        ),
    )

}
