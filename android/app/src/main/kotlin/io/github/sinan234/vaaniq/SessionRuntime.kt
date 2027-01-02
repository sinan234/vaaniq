package io.github.sinan234.vaaniq

import android.content.Context
import android.util.Log
import io.github.sinan234.vaaniq.engine.llama.LlamaEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow

public data class SessionSnapshot(
    val state: SessionState = SessionState.Idle,
    val status: String = "Tap the orb and talk, or type below.",
    val continuous: Boolean = false,
    val needsContactsPermission: Boolean = false,
    val lastReply: String = "",
    val lastDiagnostic: String = "",
)

/**
 * Application-scoped owner of the voice session (Plan V2 P1). The mic
 * foreground service drives listening rounds into [core]; the Activity only
 * observes [snapshot]/[messages] and forwards taps/typing. Backgrounding or
 * recreating the UI cannot lose a command.
 *
 * Observable flows/persistence live in [SessionRuntimePublisher], model
 * chat in [SessionRuntimeModel], and recognizer signals in
 * SessionRuntimeExtensions.kt; this class owns lifecycle and locking.
 * [lock], [scope], [llama], and [publisher] are internal for those
 * collaborators only.
 */
@Suppress("TooGenericExceptionCaught") // restore/model/persist failures must never crash the session
public class SessionRuntime private constructor(context: Context) {
    private val appContext: Context = context.applicationContext
    public val data: VaaniqData = VaaniqData(SecureStore(appContext))
    public val models: ModelManager = ModelManager(appContext)
    public val stt: SttEngine = SttEngine(appContext)
    private val tts = TtsEngine(appContext)
    @Volatile private var lastSpoken: String = ""
    internal val llama: LlamaEngine = LlamaEngine()
    internal val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    internal val lock: Any = Any()
    internal val publisher: SessionRuntimePublisher = SessionRuntimePublisher(this)
    private val model: SessionRuntimeModel = SessionRuntimeModel(this)

    public val core: SessionCore = SessionCore(
        executor = AndroidActionExecutor(appContext, data),
        memory = object : MemoryStore {
            override fun remember(fact: String) = data.remember(fact)
            override fun recall(query: String): List<String> = data.recall(query)
            override fun forget(query: String): Int = data.forget(query)
            override fun allMemories(): List<String> = data.memories()
        },
        speaker = object : Speaker {
            override fun speak(text: String, onDone: () -> Unit) {
                lastSpoken = text
                tts.speak(text, data.language, data.voiceName) {
                    synchronized(lock) { onDone() }
                    publisher.publish()
                }
            }
            override fun stop() = tts.stop()
        },
        chat = ChatHandler { text, reply -> model.answerWithModel(text, reply) },
        customRules = { data.rules() },
    )

    public val snapshot: StateFlow<SessionSnapshot> = publisher.snapshotFlow
    public val messages: StateFlow<List<ChatMessage>> = publisher.messagesFlow
    public val partial: StateFlow<String> = publisher.partialFlow
    public val level: StateFlow<Float> = publisher.levelFlow

    init {
        refreshSettings()
        try {
            val saved = data.savedMessages()
            core.restore(
                messages = saved.ifEmpty {
                    listOf(ChatMessage("Hi, I'm Vaaniq. Tap the orb and talk, or type below.", false))
                },
                diagnostics = data.savedDiagnostics(),
                status = data.savedStatus(),
            )
        } catch (e: RuntimeException) {
            Log.w("Vaaniq", "Session restore failed", e)
        }
        core.onChange = { publisher.publish() }
        core.onAppChoice = { spoken, pkg -> data.rememberAppChoice(spoken, pkg) }
        publisher.publish()
    }

    public fun refreshSettings() {
        synchronized(lock) {
            core.settings = SessionSettings(
                continuousListening = data.continuousListening,
                speakReplies = data.speakReplies,
                confirmBeforeActions = data.confirmBeforeActions,
                verbosity = runCatching { Verbosity.valueOf(data.verbosity) }
                    .getOrDefault(Verbosity.NORMAL),
            )
        }
        publisher.publish()
    }

    public fun submitText(text: String) {
        if (text.isBlank()) return
        synchronized(lock) { core.onTranscript(text) }
        publisher.publish()
    }

    /** Called by the mic service for every recognizer result. */
    public fun onSpeechResult(text: String) {
        publisher.clearPartial()
        // Echo guard: never obey her own TTS picked up by the mic.
        if (SpeechPhrases.isEcho(text, lastSpoken)) return
        synchronized(lock) { core.onTranscript(text) }
        publisher.publish()
    }

    public fun onSpeechError(message: String, fatal: Boolean) {
        publisher.clearPartial()
        synchronized(lock) { core.onSpeechError(message, fatal) }
        publisher.publish()
    }

    public fun beginListening(continuousMode: Boolean) {
        synchronized(lock) { core.beginListening(continuousMode) }
        publisher.publish()
    }

    public fun upgradeToContinuous() {
        synchronized(lock) { core.upgradeToContinuous() }
        publisher.publish()
    }

    public fun stopListening(reason: String = "Stopped listening.") {
        publisher.clearPartial()
        synchronized(lock) { core.stopListening(reason) }
        publisher.publish()
    }

    public fun onListeningEnded(message: String? = null) {
        publisher.clearPartial()
        synchronized(lock) { core.onListeningEnded(message) }
        publisher.publish()
    }

    /** Progress/status line only: no chat message, no speech (pack %). */
    public fun noteStatus(text: String) {
        synchronized(lock) { core.setStatus(text) }
        publisher.publish()
    }

    /** Cycle to the next installed English voice and preview it (P1 picker). */
    public fun cycleVoice(): String {
        val all = tts.englishVoices()
        val female = all.filter { VoiceSelection.isFemaleNamed(it) }
        val voices = female.ifEmpty { all }
        if (voices.isEmpty()) return "No offline English voice found on this phone."
        val current = voices.indexOfFirst { it.name == data.voiceName }
        val next = voices[(current + 1) % voices.size]
        data.voiceName = next.name
        tts.speak("Hi, I'm Vaaniq.", data.language, next.name) {}
        return "Voice: ${next.name}"
    }

    public fun say(text: String) {
        synchronized(lock) { core.reply(text) }
        publisher.publish()
    }

    public companion object {
        @Volatile private var instance: SessionRuntime? = null

        public fun get(context: Context): SessionRuntime =
            instance ?: synchronized(this) {
                instance ?: SessionRuntime(context).also { instance = it }
            }
    }
}
