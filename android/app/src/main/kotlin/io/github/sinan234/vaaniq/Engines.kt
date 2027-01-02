package io.github.sinan234.vaaniq

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.content.edit
import androidx.core.net.toUri
import android.annotation.SuppressLint
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.speech.ModelDownloadListener
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.NoSuchAlgorithmException
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

private const val BUFFER_SIZE: Int = 65536

public object ModelCatalog {
    public const val URL_05B: String =
        "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf"
    public const val BYTES_05B: Long = 491_400_032L
    public const val SHA_05B: String =
        "74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db"
    public const val FILE_05B: String = "qwen2.5-0.5b-instruct-q4_k_m.gguf"
}

public sealed interface ModelState {
    public data object NotDownloaded : ModelState
    public data class Downloading(val percent: Int, val downloadedMb: Long) : ModelState
    public data object Verifying : ModelState
    public data object Ready : ModelState
    public data class Failed(val message: String) : ModelState
}

public object DownloadProgress {
    public fun percent(done: Long, total: Long): Int =
        if (total <= 0L) 0 else ((done * 100L) / total).toInt().coerceIn(0, 100)
    public fun shouldEmit(lastPercent: Int, lastAtMs: Long, percent: Int, nowMs: Long): Boolean =
        percent != lastPercent && (nowMs - lastAtMs >= 250L || percent >= 100)
}

public class ModelManager(context: Context) {
    private val dir = File(context.noBackupFilesDir, "models").apply { mkdirs() }
    private val prefs = context.getSharedPreferences("vaaniq-model", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow<ModelState>(initialState())
    private val downloading = AtomicBoolean(false)
    public val state: StateFlow<ModelState> = _state.asStateFlow()
    public val modelFile: File get() = File(dir, ModelCatalog.FILE_05B)
    private fun initialState(): ModelState = when {
        isReady() -> ModelState.Ready
        File(dir, "model.part").length() > 0L -> ModelState.Failed("Download paused. Tap Resume.")
        else -> ModelState.NotDownloaded
    }
    public fun isReady(): Boolean = modelFile.exists() && modelFile.length() == ModelCatalog.BYTES_05B
    public fun refresh() {
        // Never leave a wedged Downloading state behind a dead download.
        if (_state.value is ModelState.Downloading && !downloading.get()) {
            _state.value = initialState()
        } else if (_state.value !is ModelState.Downloading) {
            _state.value = initialState()
        }
    }

    public suspend fun verify(): Boolean = try { withContext(Dispatchers.IO) {
        if (!isReady()) { _state.value = initialState(); return@withContext false }
        if (prefs.getString("verified_sha", null) == ModelCatalog.SHA_05B &&
            prefs.getLong("verified_bytes", 0L) == ModelCatalog.BYTES_05B) {
            _state.value = ModelState.Ready; return@withContext true
        }
        _state.value = ModelState.Verifying
        val digest = MessageDigest.getInstance("SHA-256")
        modelFile.inputStream().use { input ->
            val buf = ByteArray(BUFFER_SIZE)
            var n = input.read(buf)
            while (n >= 0) { digest.update(buf, 0, n); n = input.read(buf) }
        }
        val ok = digest.digest().joinToString("") { "%02x".format(Locale.US, it) } == ModelCatalog.SHA_05B
        if (ok) {
            prefs.edit {
                putString("verified_sha", ModelCatalog.SHA_05B)
                putLong("verified_bytes", ModelCatalog.BYTES_05B)
            }
            _state.value = ModelState.Ready
        } else {
            prefs.edit { remove("verified_sha"); remove("verified_bytes") }
            _state.value = ModelState.Failed("Model file is damaged. Download it again.")
        }
        ok
    } } catch (e: IOException) {
        Log.w("Vaaniq", "Model verify failed", e)
        _state.value = ModelState.Failed("Model file is damaged. Download it again.")
        false
    }

    public suspend fun download(onProgress: (Int) -> Unit = {}): Result<File> = withContext(Dispatchers.IO) {
        if (isReady() && verify()) return@withContext Result.success(modelFile)
        if (!downloading.compareAndSet(false, true)) {
            return@withContext Result.failure(IllegalStateException("download already running"))
        }
        val staging = File(dir, "model.part")
        if (staging.length() >= ModelCatalog.BYTES_05B) staging.delete()
        var resumeFrom = staging.length()
        try {
            fun connect(target: URL): HttpURLConnection =
                (target.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 30_000; readTimeout = 60_000; instanceFollowRedirects = false
                    if (resumeFrom > 0L) setRequestProperty("Range", "bytes=$resumeFrom-")
                }
            var url = URL(ModelCatalog.URL_05B)
            check(url.protocol == "https") { "https only" }
            var conn = connect(url); var hops = 0
            while (conn.responseCode in 301..308) {
                val loc = conn.getHeaderField("Location") ?: error("redirect without location")
                url = URL(url, loc); check(url.protocol == "https") { "https only" }
                conn.disconnect(); check(++hops <= 5) { "too many redirects" }; conn = connect(url)
            }
            check(conn.responseCode == 200 || conn.responseCode == 206) { "download HTTP ${conn.responseCode}" }
            if (conn.responseCode == 200 && resumeFrom > 0L) { resumeFrom = 0L; staging.delete() }
            var done = resumeFrom
            var lastPercent = -1; var lastAt = 0L
            _state.value = ModelState.Downloading(DownloadProgress.percent(done, ModelCatalog.BYTES_05B), done / 1_048_576L)
            conn.inputStream.use { input ->
                java.io.FileOutputStream(staging, resumeFrom > 0L).use { out ->
                    val buf = ByteArray(BUFFER_SIZE)
                    while (true) {
                        ensureActive() // cancellation exits promptly, finally resets state
                        val n = input.read(buf); if (n < 0) break
                        done += n; check(done <= ModelCatalog.BYTES_05B) { "model larger than pinned size" }
                        out.write(buf, 0, n)
                        val percent = DownloadProgress.percent(done, ModelCatalog.BYTES_05B)
                        val now = System.currentTimeMillis()
                        if (DownloadProgress.shouldEmit(lastPercent, lastAt, percent, now)) {
                            lastPercent = percent; lastAt = now
                            _state.value = ModelState.Downloading(percent, done / 1_048_576L)
                            onProgress(percent)
                        }
                    }
                }
            }
            conn.disconnect()
            check(done == ModelCatalog.BYTES_05B) { "model size mismatch" }
            _state.value = ModelState.Verifying
            val digest = MessageDigest.getInstance("SHA-256")
            staging.inputStream().use { input ->
                val buf = ByteArray(BUFFER_SIZE)
                var n = input.read(buf)
                while (n >= 0) { digest.update(buf, 0, n); n = input.read(buf) }
            }
            val sha = digest.digest().joinToString("") { "%02x".format(Locale.US, it) }
            check(sha == ModelCatalog.SHA_05B) { "model SHA-256 mismatch" }
            if (modelFile.exists()) modelFile.delete()
            check(staging.renameTo(modelFile)) { "model rename failed" }
            prefs.edit {
                putString("verified_sha", ModelCatalog.SHA_05B)
                putLong("verified_bytes", ModelCatalog.BYTES_05B)
            }
            _state.value = ModelState.Ready; onProgress(100)
            Result.success(modelFile)
        } catch (e: CancellationException) {
            // Cancellation must not wedge the manager in Downloading with
            // the flag stuck on: reset to a resumable paused state, rethrow.
            _state.value = ModelState.Failed("Download paused. Tap Resume to continue.")
            throw e
        } catch (e: IOException) { fail(e) } catch (e: IllegalStateException) { fail(e) }
        catch (e: NoSuchAlgorithmException) { fail(e) } catch (e: SecurityException) { fail(e) }
        finally {
            downloading.set(false)
        }
    }
    private fun fail(e: Exception): Result<File> {
        if (e.message?.contains("SHA-256") == true || e.message?.contains("416") == true) File(dir, "model.part").delete()
        _state.value = ModelState.Failed("Download paused. Check connection and tap Resume.")
        return Result.failure(e)
    }
}

/** Human copy for every SpeechRecognizer error. Raw codes never reach the user. */
@SuppressLint("InlinedApi")
public object SpeechErrors {
    public fun human(code: Int, language: String): String = when (code) {
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech timed out. Tap the orb and try again."
        SpeechRecognizer.ERROR_NETWORK -> "Speech needs the offline pack. Download it in Settings, or type instead."
        SpeechRecognizer.ERROR_AUDIO -> "I couldn't hear clearly. Check the microphone and try again."
        SpeechRecognizer.ERROR_SERVER -> "Speech service had a problem. Tap the orb and try again."
        SpeechRecognizer.ERROR_CLIENT -> "Speech was interrupted. Tap the orb and try again."
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "I didn't hear anything. Tap the orb and speak."
        SpeechRecognizer.ERROR_NO_MATCH -> "I didn't catch that. Tap the orb and try again."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech is busy for a moment. Try again."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
            "Microphone permission is off. Allow it, or type instead."
        SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> "Too many speech requests. Wait a moment and try again."
        SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> "Speech disconnected. Tap the orb and try again."
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ->
            "Offline speech for $language isn't supported on this phone. Type instead."
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
            "The offline English voice pack isn't downloaded yet. Tap Download pack, or type instead."
        else -> "Speech didn't work that time. Tap the orb and try again."
    }

    public fun normalize(tag: String): String = tag.replace('_', '-').lowercase(Locale.US)

    public fun isInstalled(installed: List<String>, language: String): Boolean =
        installed.any { normalize(it) == normalize(language) }
}

public enum class PackState { INSTALLED, DOWNLOADABLE, UNSUPPORTED, UNAVAILABLE }

/** Recognizer failure with its platform error code (RestartPolicy input). */
public class SpeechFailure(public val code: Int, message: String) : IllegalStateException(message)

/** STT fail-closed: API 33+ probed on-device support; older = unverified, refused (plan §18.1). */
@SuppressLint("NewApi", "MissingPermission", "InlinedApi")
public class SttEngine(private val context: Context) {
    private var downloadRecognizer: SpeechRecognizer? = null
    private var lastPackPercent: Int = -1
    private var downloadJob: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private fun englishOnly(language: String): Boolean =
        language == "en-IN"
    public suspend fun packState(language: String): PackState = when {
        !englishOnly(language) -> PackState.UNSUPPORTED
        Build.VERSION.SDK_INT < 33 || !SpeechRecognizer.isOnDeviceRecognitionAvailable(context) ->
            PackState.UNAVAILABLE
        else -> suspendCancellableCoroutine { cont ->
            val recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
            recognizer.checkRecognitionSupport(
                intent,
                context.mainExecutor,
                object : RecognitionSupportCallback {
                    override fun onSupportResult(support: RecognitionSupport) {
                        val state = when {
                            SpeechErrors.isInstalled(support.installedOnDeviceLanguages, language) ->
                                PackState.INSTALLED
                            SpeechErrors.isInstalled(support.pendingOnDeviceLanguages, language) ||
                                SpeechErrors.isInstalled(support.supportedOnDeviceLanguages, language) ->
                                PackState.DOWNLOADABLE
                            else -> PackState.UNSUPPORTED
                        }
                        recognizer.destroy()
                        if (cont.isActive) { cont.resume(state) }
                    }
                    override fun onError(error: Int) {
                        Log.w("Vaaniq", "Recognition support check failed: $error")
                        recognizer.destroy()
                        if (cont.isActive) { cont.resume(PackState.UNAVAILABLE) }
                    }
                },
            )
            cont.invokeOnCancellation { recognizer.destroy() }
        }
    }

    public suspend fun offlineAvailable(language: String): Boolean =
        packState(language) == PackState.INSTALLED

    /** Ask Android to download the offline pack. Progress is reported as human status text. */
    public fun downloadPack(language: String, onStatus: (String) -> Unit) {
        if (Build.VERSION.SDK_INT < 33 || !SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
            onStatus("Offline speech isn't available on this phone. Typing still works.")
        } else if (!englishOnly(language)) {
            onStatus("English only for now.")
        } else {
            startDownload(language, onStatus)
        }
    }

    @Suppress("TooGenericExceptionCaught") // OEM services throw arbitrary runtime exceptions
    private fun startDownload(language: String, onStatus: (String) -> Unit) {
        downloadJob?.cancel()
        lastPackPercent = -1
        downloadRecognizer?.destroy()
        downloadRecognizer = null
        val recognizer = try {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        } catch (e: RuntimeException) {
            Log.w("Vaaniq", "Pack download unavailable", e)
            null
        }
        if (recognizer == null) {
            onStatus("Offline speech isn't available on this phone. Typing still works.")
        } else {
            downloadRecognizer = recognizer
            triggerDownload(recognizer, language, onStatus)
        }
    }

    @Suppress("TooGenericExceptionCaught") // OEM services throw arbitrary runtime exceptions
    private fun triggerDownload(
        recognizer: SpeechRecognizer,
        language: String,
        onStatus: (String) -> Unit,
    ) {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
        fun release() {
            recognizer.destroy()
            if (downloadRecognizer === recognizer) { downloadRecognizer = null }
        }
        try {
            if (Build.VERSION.SDK_INT < 34) {
                // Listener overload is API 34+. On API 33 keep the recognizer alive
                // (destroy would drop the queued request) and poll until installed.
                recognizer.triggerModelDownload(intent)
                onStatus("English voice pack download requested. Checking until it is ready...")
                downloadJob = scope.launch { pollPack(recognizer, language, onStatus) }
            } else {
                recognizer.triggerModelDownload(
                    intent,
                    context.mainExecutor,
                    object : ModelDownloadListener {
                        override fun onProgress(completedPercent: Int) {
                            if (downloadRecognizer === recognizer) {
                                val percent = completedPercent.coerceIn(0, 100)
                                // Decile steps only: per-percent callbacks
                                // must not spam status/speech downstream.
                                if (percent / 10 != lastPackPercent / 10 || percent == 100) {
                                    lastPackPercent = percent
                                    onStatus("Downloading English voice pack $percent%")
                                }
                            }
                        }
                        override fun onSuccess() {
                            if (downloadRecognizer === recognizer) {
                                onStatus("English voice pack ready. Tap the orb and speak.")
                                release()
                            }
                        }
                        override fun onScheduled() {
                            if (downloadRecognizer === recognizer) {
                                // No further callbacks after onScheduled: release it.
                                onStatus("English voice pack download scheduled.")
                                release()
                            }
                        }
                        override fun onError(error: Int) {
                            if (downloadRecognizer === recognizer) {
                                Log.w("Vaaniq", "Pack download failed: $error")
                                onStatus(SpeechErrors.human(error, language))
                                release()
                            }
                        }
                    },
                )
            }
        } catch (e: RuntimeException) {
            Log.w("Vaaniq", "Pack download failed to start", e)
            release()
            onStatus("Speech pack download didn't start. Tap Download pack again, or type instead.")
        }
    }

    @Suppress("TooGenericExceptionCaught") // OEM services throw arbitrary runtime exceptions
    private suspend fun pollPack(
        recognizer: SpeechRecognizer,
        language: String,
        onStatus: (String) -> Unit,
    ) {
        var installed = false
        var attempts = 0
        while (!installed && attempts < 24 && downloadRecognizer === recognizer) {
            delay(5_000)
            attempts++
            installed = downloadRecognizer === recognizer && try {
                packState(language) == PackState.INSTALLED
            } catch (e: CancellationException) {
                throw e
            } catch (e: RuntimeException) {
                Log.w("Vaaniq", "Pack state check failed", e)
                false
            }
        }
        if (downloadRecognizer === recognizer) {
            if (installed) {
                onStatus("English voice pack ready. Tap the orb and speak.")
            } else {
                onStatus("English voice pack is still downloading. Try speaking again later.")
            }
            recognizer.destroy()
            downloadRecognizer = null
        }
    }

    public suspend fun listen(
        language: String,
        onPartial: (String) -> Unit,
        onLevel: (Float) -> Unit = {},
    ): Result<String> = withContext(Dispatchers.Main) {
        if (!offlineAvailable(language)) {
            return@withContext Result.failure(
                SpeechFailure(
                    SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
                    SpeechErrors.human(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE, language),
                ),
            )
        }
        suspendCancellableCoroutine { cont ->
            val recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onResults(results: Bundle?) {
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull().orEmpty()
                    recognizer.destroy()
                    if (cont.isActive) { cont.resume(Result.success(text)) }
                }
                override fun onError(error: Int) {
                    Log.w("Vaaniq", "Speech recognition error: $error")
                    recognizer.destroy()
                    if (cont.isActive) {
                        cont.resume(Result.failure(SpeechFailure(error, SpeechErrors.human(error, language))))
                    }
                }
                override fun onPartialResults(partial: Bundle?) {
                    partial?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.let(onPartial)
                }
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) { onLevel(rmsdB) }
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
                .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            recognizer.startListening(intent)
            cont.invokeOnCancellation { recognizer.cancel(); recognizer.destroy() }
        }
    }
}

private data class PendingSpeech(
    val text: String,
    val language: String,
    val preferred: String,
    val onDone: () -> Unit,
)

public class TtsEngine(context: Context) {
    private var ready = false
    private val callbacks = mutableMapOf<String, () -> Unit>()
    private val pending = ArrayDeque<PendingSpeech>()
    private var utteranceSeq = 0
    private val tts = TextToSpeech(context.applicationContext) { status ->
        ready = status == TextToSpeech.SUCCESS
        if (ready) {
            val queued = synchronized(pending) {
                val copy = pending.toList(); pending.clear(); copy
            }
            queued.forEach { speak(it.text, it.language, it.preferred, it.onDone) }
        }
    }

    init {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) { finishOne(utteranceId) }
            @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
            override fun onError(utteranceId: String?) { finishOne(utteranceId) }
            override fun onError(utteranceId: String?, errorCode: Int) {
                finishOne(utteranceId)
            }
        })
    }

    private fun finishOne(utteranceId: String?) {
        val callback = synchronized(callbacks) {
            if (utteranceId == null) null else callbacks.remove(utteranceId)
        }
        callback?.invoke()
    }

    /** Installed offline English voices for the Settings picker. */
    public fun englishVoices(): List<VoiceInfo> =
        tts.voices.orEmpty()
            .filter { it.locale.language == "en" && !it.isNetworkConnectionRequired }
            .map { VoiceInfo(it.name, it.locale.toLanguageTag(), it.quality, false) }
            .sortedBy { it.name }

    /**
     * Speaks queued (ack then result, never flushed mid-sentence) with a
     * female voice: user pick, else female-named, else best offline
     * English with raised pitch. [onDone] fires exactly once.
     */
    public fun speak(
        text: String,
        language: String,
        preferredVoice: String = "",
        onDone: () -> Unit = {},
    ) {
        if (!ready) {
            synchronized(pending) {
                pending.addLast(PendingSpeech(text, language, preferredVoice, onDone))
            }
            return
        }
        val infos = tts.voices.orEmpty().map {
            VoiceInfo(
                it.name, it.locale.toLanguageTag(), it.quality,
                it.isNetworkConnectionRequired,
            )
        }
        val picked = VoiceSelection.pick(infos, preferredVoice, language)
        val voice: Voice? = picked?.let { info ->
            tts.voices?.firstOrNull { it.name == info.name }
        }
        if (voice == null) { onDone(); return } // fail-closed: no network voice
        tts.voice = voice
        tts.setPitch(if (VoiceSelection.isFemaleNamed(picked)) 1.0f else 1.12f)
        utteranceSeq += 1
        val utteranceId = "vaaniq-$utteranceSeq"
        synchronized(callbacks) { callbacks[utteranceId] = onDone }
        val result = tts.speak(
            text.take(1000), TextToSpeech.QUEUE_ADD, null, utteranceId,
        )
        if (result != TextToSpeech.SUCCESS) finishOne(utteranceId)
    }

    public fun hasOfflineVoice(language: String): Boolean {
        if (!ready) { return false }
        val locale = Locale.forLanguageTag(language)
        return tts.voices?.any {
            it.locale.language == locale.language && !it.isNetworkConnectionRequired
        } == true
    }

    public fun stop() {
        tts.stop()
        val pendingCallbacks = synchronized(callbacks) {
            val copy = callbacks.values.toList()
            callbacks.clear()
            copy
        }
        val queued = synchronized(pending) {
            val copy = pending.map { it.onDone }; pending.clear(); copy
        }
        (pendingCallbacks + queued).forEach { it.invoke() }
    }
}

public fun openHttps(context: Context, url: String): Boolean {
    val uri = url.toUri()
    if (uri.scheme != "https" || uri.userInfo != null) return false
    return try {
        context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: ActivityNotFoundException) {
        Log.w("Vaaniq", "No app can open link", e); false
    } catch (e: SecurityException) {
        Log.w("Vaaniq", "Link open blocked", e); false
    }
}

/** Open the Gmail app if present, else Gmail on the web. Launcher-only, no deep links. */
public fun openGmail(context: Context): Boolean {
    val launch = context.packageManager.getLaunchIntentForPackage("com.google.android.gm")
    if (launch != null) {
        return try {
            context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (e: ActivityNotFoundException) {
            Log.w("Vaaniq", "Gmail launch failed", e); openHttps(context, "https://mail.google.com")
        } catch (e: SecurityException) {
            Log.w("Vaaniq", "Gmail launch blocked", e); false
        }
    }
    return openHttps(context, "https://mail.google.com")
}

/** Open a Gmail compose draft (never sends). Falls back to any mail app. */
public fun openGmailDraft(context: Context, to: String, subject: String, body: String): Boolean {
    val intent = Intent(Intent.ACTION_SENDTO, "mailto:${android.net.Uri.encode(to)}".toUri()).apply {
        putExtra(Intent.EXTRA_SUBJECT, subject)
        putExtra(Intent.EXTRA_TEXT, body)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val gmail = Intent(intent).setPackage("com.google.android.gm")
    return try { context.startActivity(gmail); true } catch (e: ActivityNotFoundException) {
        Log.w("Vaaniq", "Gmail not available for draft, trying other mail apps", e)
        try { context.startActivity(intent); true } catch (e2: ActivityNotFoundException) {
            Log.w("Vaaniq", "No mail app for draft", e2); false
        } catch (e2: SecurityException) { Log.w("Vaaniq", "Draft blocked", e2); false }
    } catch (e: SecurityException) { Log.w("Vaaniq", "Gmail draft blocked", e); false }
}
