package io.github.sinan234.vaaniq

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.annotation.SuppressLint
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.NoSuchAlgorithmException
import java.util.Locale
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

public class ModelManager(context: Context) {
    private val dir = File(context.noBackupFilesDir, "models").apply { mkdirs() }
    public val modelFile: File get() = File(dir, ModelCatalog.FILE_05B)
    public fun isReady(): Boolean = modelFile.exists() && modelFile.length() == ModelCatalog.BYTES_05B

    public suspend fun verify(): Boolean = withContext(Dispatchers.IO) {
        if (!isReady()) return@withContext false
        val digest = MessageDigest.getInstance("SHA-256")
        modelFile.inputStream().use { input ->
            val buf = ByteArray(BUFFER_SIZE)
            while (true) {
                val n = input.read(buf)
                if (n < 0) { break }
                digest.update(buf, 0, n)
            }
        }
        digest.digest().joinToString("") { "%02x".format(java.util.Locale.US, it) } == ModelCatalog.SHA_05B
    }

    public suspend fun download(onProgress: (Int) -> Unit): Result<File> = withContext(Dispatchers.IO) {
        val staging = File(dir, "model.part")
        try {
            fun connect(target: URL): HttpURLConnection =
                (target.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 30_000; readTimeout = 60_000; instanceFollowRedirects = false
                }
            var url = URL(ModelCatalog.URL_05B)
            check(url.protocol == "https") { "https only" }
            var conn = connect(url)
            var hops = 0
            while (conn.responseCode in 301..308) {
                val loc = conn.getHeaderField("Location") ?: error("redirect without location")
                url = URL(url, loc)
                check(url.protocol == "https") { "https only" }
                conn.disconnect()
                check(++hops <= 5) { "too many redirects" }
                conn = connect(url)
            }
            check(conn.responseCode == 200) { "download HTTP ${conn.responseCode}" }
            val digest = MessageDigest.getInstance("SHA-256")
            var done = 0L
            conn.inputStream.use { input ->
                staging.outputStream().use { out ->
                    val buf = ByteArray(BUFFER_SIZE)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) { break }
                        done += n
                        check(done <= ModelCatalog.BYTES_05B) { "model larger than pinned size" }
                        digest.update(buf, 0, n); out.write(buf, 0, n)
                        onProgress((done * 100 / ModelCatalog.BYTES_05B).toInt())
                    }
                }
            }
            conn.disconnect()
            check(done == ModelCatalog.BYTES_05B) { "model size mismatch" }
            val sha = digest.digest().joinToString("") { "%02x".format(java.util.Locale.US, it) }
            check(sha == ModelCatalog.SHA_05B) { "model SHA-256 mismatch" }
            if (modelFile.exists()) modelFile.delete()
            check(staging.renameTo(modelFile)) { "model rename failed" }
            Result.success(modelFile)
        } catch (e: IOException) {
            staging.delete(); Result.failure(e)
        } catch (e: IllegalStateException) {
            staging.delete(); Result.failure(e)
        } catch (e: NoSuchAlgorithmException) {
            staging.delete(); Result.failure(e)
        } catch (e: SecurityException) {
            staging.delete(); Result.failure(e)
        }
    }
}

/** STT fail-closed: API 33+ probed on-device support; older = unverified, refused (plan §18.1). */
@SuppressLint("NewApi", "MissingPermission")
public class SttEngine(private val context: Context) {
    public suspend fun offlineAvailable(language: String): Boolean {
        if (Build.VERSION.SDK_INT < 33 || !SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) return false
        return suspendCancellableCoroutine { cont ->
            val recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
            recognizer.checkRecognitionSupport(
                intent,
                context.mainExecutor,
                object : RecognitionSupportCallback {
                    override fun onSupportResult(support: RecognitionSupport) {
                        val ok = support.installedOnDeviceLanguages.any {
                            it.equals(language, true) || it.startsWith(language.substringBefore('-'), true)
                        }
                        recognizer.destroy()
                        if (cont.isActive) { cont.resume(ok) }
                    }
                    override fun onError(error: Int) {
                        recognizer.destroy()
                        if (cont.isActive) { cont.resume(false) }
                    }
                },
            )
        }
    }

    public suspend fun listen(language: String, onPartial: (String) -> Unit): Result<String> {
        if (!offlineAvailable(language)) {
            return Result.failure(IllegalStateException("Offline speech pack not installed for $language"))
        }
        return suspendCancellableCoroutine { cont ->
            val recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onResults(results: Bundle?) {
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull().orEmpty()
                    recognizer.destroy()
                    if (cont.isActive) cont.resume(Result.success(text))
                }
                override fun onError(error: Int) {
                    recognizer.destroy()
                    if (cont.isActive) cont.resume(Result.failure(IllegalStateException("Speech error $error")))
                }
                override fun onPartialResults(partial: Bundle?) {
                    partial?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.let(onPartial)
                }
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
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

public class TtsEngine(context: Context) {
    private var ready = false
    private val tts = TextToSpeech(context.applicationContext) { ready = it == TextToSpeech.SUCCESS }

    public fun speak(text: String, language: String) {
        if (!ready) return
        val locale = Locale.forLanguageTag(language)
        val offlineVoice: Voice? = tts.voices?.firstOrNull {
            it.locale.language == locale.language && !it.isNetworkConnectionRequired
        } ?: return // fail-closed: never send private text to network voice
        tts.voice = offlineVoice
        tts.speak(text.take(1000), TextToSpeech.QUEUE_FLUSH, null, "vaaniq")
    }

    public fun stop() { tts.stop() }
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
