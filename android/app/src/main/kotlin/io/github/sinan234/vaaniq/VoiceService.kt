package io.github.sinan234.vaaniq

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.Manifest
import android.content.pm.PackageManager
import android.os.IBinder
import androidx.core.content.ContextCompat
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Results from the mic foreground service back to the UI controller. */
public object VoiceBus {
    public val results: MutableSharedFlow<Result<String>> =
        MutableSharedFlow(extraBufferCapacity = 4)
    public val partials: MutableSharedFlow<String> = MutableSharedFlow(extraBufferCapacity = 16)
    public val levels: MutableSharedFlow<Float> = MutableSharedFlow(extraBufferCapacity = 16)
}

/**
 * Microphone foreground service: keeps Vaaniq listening after an action
 * (for example opening Gmail) moves another app to the front.
 * Started only from the foreground UI after mic permission is granted.
 */
public class MicForegroundService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var listenJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when {
            intent?.action == ACTION_STOP -> {
                listenJob?.cancel()
                stopSelf()
            }
            !micGranted() -> {
                VoiceBus.results.tryEmit(
                    Result.failure(
                        IllegalStateException("Microphone is off. Allow it, or type instead."),
                    ),
                )
                stopSelf()
            }
            !tryStartForeground() -> stopSelf()
            listenJob?.isActive == true -> Unit
            else -> launchListening(intent)
        }
        return START_NOT_STICKY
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
        VoiceBus.results.tryEmit(
            Result.failure(IllegalStateException("Microphone couldn't start. Type instead.")),
        )
        false
    } catch (e: IllegalStateException) {
        Log.w("Vaaniq", "Mic foreground start blocked", e)
        false
    }

    private fun launchListening(intent: Intent?) {
        val language = intent?.getStringExtra(EXTRA_LANGUAGE) ?: DEFAULT_LANGUAGE
        val continuous = intent?.getBooleanExtra(EXTRA_CONTINUOUS, false) == true
        listenJob = scope.launch {
            try {
                val engine = SttEngine(this@MicForegroundService)
                var rounds = 0
                while (rounds < MAX_ROUNDS) {
                    rounds += 1
                    val result = withTimeoutOrNull(LISTEN_TIMEOUT_MS) {
                        engine.listen(
                            language,
                            onPartial = { VoiceBus.partials.tryEmit(it) },
                            onLevel = { VoiceBus.levels.tryEmit(it) },
                        )
                    } ?: Result.failure(
                        IllegalStateException("I didn't hear anything. Tap the orb and speak."),
                    )
                    if (result.isSuccess || !continuous) VoiceBus.results.tryEmit(result)
                    if (continuous && result.isFailure) kotlinx.coroutines.delay(600L)
                    if (!continuous) {
                        break
                    }
                }
            } catch (e: IllegalStateException) {
                Log.w("Vaaniq", "Listening failed", e)
                VoiceBus.results.tryEmit(
                    Result.failure(IllegalStateException("Speech didn't work. Type instead.")),
                )
            } catch (e: SecurityException) {
                Log.w("Vaaniq", "Listening denied", e)
                VoiceBus.results.tryEmit(
                    Result.failure(
                        IllegalStateException("Microphone is off. Allow it, or type instead."),
                    ),
                )
            } finally {
                if (continuous) VoiceBus.results.tryEmit(Result.failure(IllegalStateException("Listening stopped. Tap the orb to talk again.")))
                stopSelf()
            }
        }
    }

    override fun onDestroy() {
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
        private const val MAX_ROUNDS = 200
        private const val LISTEN_TIMEOUT_MS = 25_000L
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
            } catch (e: SecurityException) {
                Log.w("Vaaniq", "Mic service start denied", e)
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
