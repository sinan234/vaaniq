package io.github.sinan234.vaaniq

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Microphone foreground service: drives listening rounds into the
 * application-scoped [SessionRuntime]/[SessionCore], which owns state and
 * routing. Started only from the foreground UI after mic permission.
 *
 * Continuous-upgrade race fix (Plan V2 §3.1.1): a start intent arriving
 * while a round is active is NEVER dropped — it upgrades the session mode
 * immediately, and the loop re-reads `core.wantsListening()` after routing
 * each transcript (routing itself upgrades continuous mode synchronously
 * when an action opens another app).
 */
public class MicForegroundService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var listenJob: Job? = null
    @Volatile private var language: String = DEFAULT_LANGUAGE
    @Volatile private var stopRequested: Boolean = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val runtime = SessionRuntime.get(this)
        when {
            intent?.action == ACTION_STOP -> {
                stopRequested = true
                listenJob?.cancel()
                listenJob = null
                runtime.stopListening()
                stopSelf()
            }
            !micGranted() -> {
                runtime.onSpeechError("Microphone is off. Allow it, or type instead.", fatal = true)
                stopSelf()
            }
            !tryStartForeground() -> stopSelf()
            else -> {
                stopRequested = false
                intent?.getStringExtra(EXTRA_LANGUAGE)?.let { language = it }
                val continuous = intent?.getBooleanExtra(EXTRA_CONTINUOUS, false) == true
                if (listenJob?.isActive == true) {
                    // Upgrade in place; the running loop picks it up next round.
                    if (continuous) runtime.upgradeToContinuous()
                    runtime.beginListening(continuous)
                } else {
                    runtime.beginListening(continuous)
                    listenJob = scope.launch { listenLoop(runtime) }
                }
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun listenLoop(runtime: SessionRuntime) {
        var consecutiveErrors = 0
        var terminalMessage: String? = null
        try {
            while (scope.isActive) {
                // Echo guard: never listen while Vaaniq is speaking.
                var waitedMs = 0L
                while (runtime.isSpeaking() && waitedMs < MAX_SPEAK_WAIT_MS) {
                    delay(120L)
                    waitedMs += 120L
                }
                val result = withTimeoutOrNull(LISTEN_TIMEOUT_MS) {
                    runtime.stt.listen(
                        language,
                        onPartial = { runtime.onPartial(it) },
                        onLevel = { runtime.onLevel(it) },
                    )
                } ?: Result.failure(
                    SpeechFailure(
                        RestartPolicy.ERROR_SPEECH_TIMEOUT,
                        "I didn't hear anything. Tap the orb and speak.",
                    ),
                )
                result.onSuccess { text ->
                    consecutiveErrors = 0
                    if (text.isNotBlank()) {
                        runtime.onSpeechResult(text)
                    } else if (!runtime.wantsListening()) {
                        runtime.onSpeechError("I didn't catch that. Tap the orb and try again.", fatal = false)
                    }
                }.onFailure { error ->
                    consecutiveErrors += 1
                    val code = (error as? SpeechFailure)?.code ?: RestartPolicy.ERROR_CLIENT
                    val message = error.message ?: "Speech didn't work. Type instead."
                    val backoff = RestartPolicy.delayMs(code, consecutiveErrors)
                    if (!runtime.wantsListening() || backoff < 0L) {
                        // Loop is ending: fatal classes clear pending slots
                        // in the core; the finally block settles the UI so
                        // it never claims Listening after the loop died.
                        terminalMessage = message
                        runtime.onSpeechError(message, fatal = RestartPolicy.isFatal(code))
                        return
                    }
                    // Transient error in a continuous/dialogue session: back
                    // off by error class and keep listening, no status spam.
                    delay(backoff)
                }
                if (!runtime.wantsListening()) break
                delay(ROUND_GAP_MS)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            Log.w("Vaaniq", "Listening failed", e)
            terminalMessage = "Speech didn't work. Type instead."
            runtime.onSpeechError(terminalMessage, fatal = false)
        } catch (e: SecurityException) {
            Log.w("Vaaniq", "Listening denied", e)
            terminalMessage = "Microphone is off. Allow it, or type instead."
            runtime.onSpeechError(terminalMessage, fatal = true)
        } finally {
            // Only the current loop may settle state / stop the service; a
            // superseded loop finishing late must not clobber a new session.
            val isCurrent = listenJob == currentCoroutineContext()[Job]
            if (isCurrent) listenJob = null
            if (isCurrent && !stopRequested) {
                // Loop died or finished on its own: settle state truthfully
                // (no Listening/Awaiting lie, no orphaned dialogue slot).
                runtime.onListeningEnded(terminalMessage)
            }
            if (isCurrent) stopSelf()
        }
    }

    private fun micGranted(): Boolean = ContextCompat.checkSelfPermission(
        this,
        Manifest.permission.RECORD_AUDIO,
    ) == PackageManager.PERMISSION_GRANTED

    private fun tryStartForeground(): Boolean = try {
        startForeground(NOTIFICATION_ID, notification(), foregroundType())
        true
    } catch (e: SecurityException) {
        Log.w("Vaaniq", "Mic foreground start denied", e)
        SessionRuntime.get(this)
            .onSpeechError("Microphone couldn't start. Type instead.", fatal = true)
        false
    } catch (e: IllegalStateException) {
        Log.w("Vaaniq", "Mic foreground start blocked", e)
        false
    }

    override fun onDestroy() {
        if (!stopRequested && listenJob?.isActive == true) {
            SessionRuntime.get(this).onListeningEnded("Listening stopped. Tap the orb to talk again.")
        }
        listenJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private fun foregroundType(): Int =
        if (Build.VERSION.SDK_INT >= 30) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else {
            0
        }

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Vaaniq listening", NotificationManager.IMPORTANCE_LOW),
        )
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, MicForegroundService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Vaaniq is listening")
            .setContentText("On-device only. Tap to open Vaaniq, or stop listening.")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(openApp)
            .addAction(
                Notification.Action.Builder(null, "Stop", stop).build(),
            )
            .setOngoing(true)
            .build()
    }

    public companion object {
        private const val CHANNEL_ID = "vaaniq-listening"
        private const val NOTIFICATION_ID = 42
        private const val EXTRA_LANGUAGE = "language"
        private const val EXTRA_CONTINUOUS = "continuous"
        private const val LISTEN_TIMEOUT_MS = 25_000L
        private const val MAX_SPEAK_WAIT_MS = 20_000L
        private const val ROUND_GAP_MS = 250L
        private const val DEFAULT_LANGUAGE = "en-IN"
        public const val ACTION_STOP: String = "io.github.sinan234.vaaniq.STOP_LISTENING"

        public fun start(context: Context, language: String, continuous: Boolean = false) {
            val intent = Intent(context, MicForegroundService::class.java)
                .putExtra(EXTRA_LANGUAGE, language)
                .putExtra(EXTRA_CONTINUOUS, continuous)
            try {
                context.startForegroundService(intent)
            } catch (e: IllegalStateException) {
                Log.w("Vaaniq", "Mic service start blocked", e)
                SessionRuntime.get(context)
                    .onSpeechError("Listening couldn't start. Type instead.", fatal = true)
            } catch (e: SecurityException) {
                Log.w("Vaaniq", "Mic service start denied", e)
                SessionRuntime.get(context)
                    .onSpeechError("Microphone is off. Allow it, or type instead.", fatal = true)
            }
        }

        public fun stop(context: Context) {
            try {
                context.startService(
                    Intent(context, MicForegroundService::class.java).setAction(ACTION_STOP),
                )
            } catch (e: IllegalStateException) {
                Log.w("Vaaniq", "Mic stop blocked", e)
                context.stopService(Intent(context, MicForegroundService::class.java))
            }
        }
    }
}
