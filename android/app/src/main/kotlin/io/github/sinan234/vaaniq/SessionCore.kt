package io.github.sinan234.vaaniq

/**
 * Session-first core (Plan V2 P1). Pure Kotlin state machine owned by the
 * foreground-service runtime, never by Activity composition. The mic loop
 * asks this core whether to keep listening AFTER each transcript is routed,
 * so the continuous-upgrade race (one-shot job dropping the upgrade intent)
 * cannot recur: upgrading is a synchronous state change inside routing.
 *
 * [SessionCore] is the public facade: shared state and lifecycle live in
 * [SessionCoreState], routing in [SessionCoreRouter], action execution in
 * [SessionCoreActions], spoken replies in [SessionCoreOutput], and
 * diagnostics/history bookkeeping in [SessionCoreJournal].
 */
public data class SessionSettings(
    val continuousListening: Boolean = true,
    val speakReplies: Boolean = true,
    val confirmBeforeActions: Boolean = false,
    val verbosity: Verbosity = Verbosity.NORMAL,
)

public enum class Slot { EMAIL_TO, EMAIL_SUBJECT, EMAIL_BODY, CALL_WHO, SMS_WHO, SMS_BODY, CONTACT_CHOICE, REMEMBER_FACT }

public sealed interface SessionState {
    public data object Idle : SessionState
    public data object Listening : SessionState
    public data object Routing : SessionState
    public data object Thinking : SessionState
    public data object Speaking : SessionState
    public data class AwaitingSlot(val slot: Slot, val prompt: String) : SessionState
    public data class AwaitingConfirm(val action: String, val prompt: String) : SessionState
    public data class Error(val reason: String) : SessionState
}

public data class ChatMessage(val text: String, val mine: Boolean)

/** Compatibility alias for UI code written against the old Msg type. */
public typealias Msg = ChatMessage

public data class DiagEntry(
    val atMs: Long,
    val transcript: String,
    val intent: String,
    val action: String,
    val result: String,
) {
    public fun line(): String = "\"$transcript\" -> $intent -> $action -> $result"
}

public data class ContactOption(val name: String, val number: String)

public sealed interface ExecResult {
    public data class Success(val message: String, val transient: Boolean = false) : ExecResult
    public data class Failure(val message: String, val needsContactsPermission: Boolean = false) : ExecResult
    public data class Ambiguous(
        val prompt: String,
        val options: List<ContactOption>,
        val pending: Intent,
    ) : ExecResult
}

public interface ActionExecutor {
    public fun execute(intent: Intent): ExecResult
}

public interface MemoryStore {
    public fun remember(fact: String)
    public fun recall(query: String): List<String>
    public fun forget(query: String): Int
    public fun allMemories(): List<String>
}

public interface Speaker {
    /** Must call [onDone] exactly once (also when TTS unavailable). */
    public fun speak(text: String, onDone: () -> Unit)
    public fun stop()
}

public fun interface ChatHandler {
    /** Async model reply; call [reply] exactly once. */
    public fun request(text: String, reply: (String) -> Unit)
}

public class SessionCore(
    executor: ActionExecutor,
    memory: MemoryStore,
    speaker: Speaker,
    chat: ChatHandler,
    customRules: () -> List<CustomRule> = { emptyList() },
    clock: () -> Long = { System.currentTimeMillis() },
) : SessionCoreState(executor, memory, speaker, chat, customRules, clock) {

    private val output = SessionCoreOutput(this, journal)
    private val actions = SessionCoreActions(this, journal, output)
    private val router = SessionCoreRouter(this, journal, output, actions)

    public fun currentGeneration(): Long = generation

    /** Status-only update (e.g. pack download progress): no chat row, no speech. */
    public fun setStatus(text: String) {
        status = text
        notifyChange()
    }

    public fun onTranscript(raw: String) {
        generation += 1
        val text = raw.trim()
        if (text.isEmpty()) {
            status = "I didn't catch that. Tap the orb and try again."
            if (!wantsListening()) state = SessionState.Idle
            notifyChange()
            return
        }
        mutableMessages.add(ChatMessage(text, mine = true))
        journal.trimMessages()
        val awaitingSlot = state is SessionState.AwaitingSlot
        val awaitingConfirm = state is SessionState.AwaitingConfirm
        state = SessionState.Routing
        notifyChange()

        val compound = compoundParts(text, awaitingSlot, awaitingConfirm)
        if (compound != null) {
            journal.diag(text, "Compound", "queue", "${compound.size} steps")
            for (part in compound) {
                onTranscript(part)
                // A step awaiting yes/no or a slot owns the next utterance;
                // never feed the next compound part in as its answer.
                if (awaitingInput() || pendingConfirm != null) break
            }
            notifyChange()
            return
        }
        val routed = IntentRouter.route(text)
        when {
            routed is Intent.StopListening -> {
                journal.diag(text, routed.describe(), "stop", "stopped")
                stopListening("Stopped. Tap the orb when you need me.")
                reply("Okay, I'll stop listening.", speak = false)
            }
            routed is Intent.Cancel && (awaitingSlot || pendingDraft != null || pendingSms != null) -> {
                journal.diag(text, routed.describe(), "cancel", "cancelled")
                clearPending()
                reply("Cancelled.")
            }
            awaitingConfirm || pendingConfirm != null -> router.handleConfirm(text, routed)
            awaitingSlot -> router.handleSlot(text)
            else -> router.handleIntent(text, routed)
        }
        notifyChange()
    }

    /**
     * Model-proposed actions: https only, generation-checked (a stale
     * model turn the user already left cannot act), and ALWAYS confirmed
     * by the user first — model output is untrusted (prompt injection via
     * memories/transcript must not silently open links), regardless of
     * the confirm-before-actions toggle.
     */
    private fun compoundParts(
        text: String,
        awaitingSlot: Boolean,
        awaitingConfirm: Boolean,
    ): List<String>? {
        val parts = if (awaitingSlot || awaitingConfirm) {
            emptyList()
        } else {
            Regex("\\s+(?:and then|then|and)\\s+", RegexOption.IGNORE_CASE)
                .split(IntentRouter.normalize(text))
        }
        if (parts.size < 2) return null
        val routed = parts.map { IntentRouter.route(it) }
        val allActions = routed.withIndex().all { (index, intent) ->
            intent !is Intent.Chat && intent !is Intent.Yes && intent !is Intent.No &&
                intent !is Intent.AccessibilityCommand &&
                (index == routed.lastIndex ||
                    (intent !is Intent.DraftEmail && intent !is Intent.SmsDraft &&
                        intent !is Intent.WhatsAppDraft))
        }
        return if (allActions) parts else null
    }

    public fun executeModelAction(intent: Intent, generation: Long): Boolean =
        actions.executeModelAction(intent, generation)

    /** Speak (if toggle on) with truthful Speaking state; then settle. */
    public fun reply(text: String, speak: Boolean = true, failed: Boolean = false) {
        output.reply(text, speak, failed)
    }

    public fun diagnosticsText(): String = journal.diagnosticsText()

    public companion object {
        public const val MAX_MESSAGES: Int = 60
        public const val MAX_DIAG: Int = 50
    }
}

/** Recognizer restart policy: backoff by error class, fatal classes stop. */
public object RestartPolicy {
    // SpeechRecognizer error codes (mirrored to stay pure/JVM-testable).
    public const val ERROR_NETWORK_TIMEOUT: Int = 1
    public const val ERROR_NETWORK: Int = 2
    public const val ERROR_AUDIO: Int = 3
    public const val ERROR_SERVER: Int = 4
    public const val ERROR_CLIENT: Int = 5
    public const val ERROR_SPEECH_TIMEOUT: Int = 6
    public const val ERROR_NO_MATCH: Int = 7
    public const val ERROR_RECOGNIZER_BUSY: Int = 8
    public const val ERROR_INSUFFICIENT_PERMISSIONS: Int = 9
    public const val ERROR_TOO_MANY_REQUESTS: Int = 10
    public const val ERROR_SERVER_DISCONNECTED: Int = 11
    public const val ERROR_LANGUAGE_NOT_SUPPORTED: Int = 12
    public const val ERROR_LANGUAGE_UNAVAILABLE: Int = 13

    public fun isFatal(code: Int): Boolean = code in setOf(
        ERROR_NETWORK, ERROR_INSUFFICIENT_PERMISSIONS,
        ERROR_LANGUAGE_NOT_SUPPORTED, ERROR_LANGUAGE_UNAVAILABLE,
    )

    /** Delay before next round; -1 = stop the loop. */
    public fun delayMs(code: Int, consecutiveErrors: Int): Long = when {
        isFatal(code) -> -1L
        consecutiveErrors >= 8 -> -1L
        code == ERROR_RECOGNIZER_BUSY -> 900L
        code == ERROR_TOO_MANY_REQUESTS -> 5_000L
        code == ERROR_NO_MATCH || code == ERROR_SPEECH_TIMEOUT -> 350L
        else -> 700L * consecutiveErrors.coerceIn(1, 4)
    }
}
