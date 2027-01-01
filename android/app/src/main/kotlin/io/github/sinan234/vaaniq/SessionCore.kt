package io.github.sinan234.vaaniq

/**
 * Session-first core (Plan V2 P1). Pure Kotlin state machine owned by the
 * foreground-service runtime, never by Activity composition. The mic loop
 * asks this core whether to keep listening AFTER each transcript is routed,
 * so the continuous-upgrade race (one-shot job dropping the upgrade intent)
 * cannot recur: upgrading is a synchronous state change inside routing.
 */
public data class SessionSettings(
    val continuousListening: Boolean = true,
    val speakReplies: Boolean = true,
    val confirmBeforeActions: Boolean = false,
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
    public data class Success(val message: String) : ExecResult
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
    private val executor: ActionExecutor,
    private val memory: MemoryStore,
    private val speaker: Speaker,
    private val chat: ChatHandler,
    private val customRules: () -> List<CustomRule> = { emptyList() },
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    public var settings: SessionSettings = SessionSettings()
    public var state: SessionState = SessionState.Idle
        private set
    public var status: String = "Tap the orb and talk, or type below."
        private set
    public var continuous: Boolean = false
        private set
    public var needsContactsPermission: Boolean = false
        private set

    private val _messages = mutableListOf<ChatMessage>()
    public val messages: List<ChatMessage> get() = _messages.toList()
    private val _diagnostics = mutableListOf<DiagEntry>()
    public val diagnostics: List<DiagEntry> get() = _diagnostics.toList()

    private var pendingDraft: Intent.DraftEmail? = null
    private var pendingSms: Intent.SmsDraft? = null
    private var pendingConfirm: Intent? = null
    private var ambiguousOptions: List<ContactOption> = emptyList()
    private var ambiguousPending: Intent? = null
    private var pendingSlot: Slot? = null
    public var isSpeaking: Boolean = false
        private set

    /**
     * Monotonic turn token. Every new transcript, stop, and fatal error
     * starts a new generation; async completions (model reply/action, TTS
     * done) captured under an older generation are dropped instead of
     * overwriting or acting on behalf of a turn the user already left.
     */
    private var generation: Long = 0L
    private var speakingGeneration: Long = -1L

    public fun currentGeneration(): Long = generation

    private fun clearPending() {
        pendingDraft = null; pendingSms = null; pendingConfirm = null
        ambiguousPending = null; ambiguousOptions = emptyList(); pendingSlot = null
    }

    /** Runtime hooks this to publish StateFlow + persist. */
    public var onChange: (() -> Unit)? = null

    public fun restore(messages: List<ChatMessage>, diagnostics: List<DiagEntry>, status: String) {
        _messages.clear(); _messages.addAll(messages.takeLast(MAX_MESSAGES))
        _diagnostics.clear()
        _diagnostics.addAll(
            diagnostics.takeLast(MAX_DIAG).map {
                it.copy(transcript = redactTranscript(it.transcript), result = redactResult(it.result))
            },
        )
        if (status.isNotBlank()) this.status = status
        // Pending confirmations/slots never survive process death.
        notifyChange()
    }

    public fun awaitingInput(): Boolean =
        state is SessionState.AwaitingSlot || state is SessionState.AwaitingConfirm

    /** The mic loop's single source of truth, read after routing each round. */
    public fun wantsListening(): Boolean = continuous || awaitingInput()

    public fun beginListening(continuousMode: Boolean) {
        // Never dropped: a start while already listening updates the mode.
        if (continuousMode) continuous = true
        if (!awaitingInput()) {
            state = SessionState.Listening
            status = if (continuous) "Listening… I'm staying with you." else "Listening on-device · English"
        }
        notifyChange()
    }

    /** Explicit upgrade (e.g. service start intent) — applied even mid-round. */
    public fun upgradeToContinuous() {
        continuous = true
        notifyChange()
    }

    public fun stopListening(reason: String = "Stopped listening.") {
        generation += 1
        continuous = false
        clearPending()
        isSpeaking = false
        speaker.stop()
        state = SessionState.Idle
        status = reason
        notifyChange()
    }

    public fun onSpeechError(humanMessage: String, fatal: Boolean) {
        diag("(speech error)", "SpeechError", "none", humanMessage)
        if (fatal) {
            // A dead recognizer must not leave a slot/confirm orphaned for
            // a later stray "yes" or typed answer to resume.
            generation += 1
            continuous = false
            clearPending()
            isSpeaking = false
            speaker.stop()
            state = SessionState.Error(humanMessage)
        } else if (wantsListening()) {
            state = if (awaitingInput()) state else SessionState.Listening
        } else {
            state = SessionState.Error(humanMessage)
        }
        status = humanMessage
        notifyChange()
    }

    /**
     * The mic loop ended (error budget exhausted, service stopped, loop
     * died). The UI must not keep claiming Listening/Awaiting afterwards:
     * continuous drops, any dialogue slot is cleared, and the state settles
     * truthfully. Speaking/Thinking are left to their own completion,
     * which now settles to Idle because wantsListening() is false.
     */
    public fun onListeningEnded(message: String? = null) {
        continuous = false
        if (awaitingInput()) clearPending()
        when (state) {
            is SessionState.Speaking, is SessionState.Thinking, is SessionState.Error -> Unit
            else -> {
                state = if (message != null) SessionState.Error(message) else SessionState.Idle
                if (message != null) {
                    status = message
                } else if (status.startsWith("Listening")) {
                    status = "Stopped listening."
                }
            }
        }
        notifyChange()
    }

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
        _messages.add(ChatMessage(text, mine = true))
        trimMessages()
        val awaitingSlot = state is SessionState.AwaitingSlot
        val awaitingConfirm = state is SessionState.AwaitingConfirm
        state = SessionState.Routing
        notifyChange()

        val routed = IntentRouter.route(text)
        when {
            routed is Intent.StopListening -> {
                diag(text, routed.describe(), "stop", "stopped")
                stopListening("Stopped. Tap the orb when you need me.")
                reply("Okay, I'll stop listening.", speak = false)
            }
            routed is Intent.Cancel && (awaitingSlot || pendingDraft != null || pendingSms != null) -> {
                diag(text, routed.describe(), "cancel", "cancelled")
                clearPending()
                reply("Cancelled.")
            }
            awaitingConfirm || pendingConfirm != null -> handleConfirm(text, routed)
            awaitingSlot -> handleSlot(text)
            else -> handleIntent(text, routed)
        }
        notifyChange()
    }

    private fun handleConfirm(text: String, routed: Intent) {
        val pending = pendingConfirm
        if (pending == null) { handleIntent(text, routed); return }
        when (routed) {
            is Intent.Yes -> {
                pendingConfirm = null
                diag(text, "Yes", pending.describe(), "confirmed")
                execute(text, pending)
            }
            is Intent.No, is Intent.Cancel -> {
                pendingConfirm = null
                diag(text, routed.describe(), pending.describe(), "declined")
                reply("Okay, I won't do that.")
            }
            else -> {
                val prompt = "Say yes to ${actionVerb(pending)}, or no to cancel."
                state = SessionState.AwaitingConfirm(pending.describe(), prompt)
                status = prompt
                diag(text, routed.describe(), pending.describe(), "awaiting yes/no")
                speakOnly(prompt)
            }
        }
    }

    private fun handleSlot(text: String) {
        val slot = pendingSlot ?: return
        val lower = IntentRouter.normalize(text).lowercase()
        val skip = lower in setOf("skip", "no", "none", "no subject", "no body", "leave blank", "empty")
        when (slot) {
            Slot.EMAIL_TO -> {
                val draft = pendingDraft ?: Intent.DraftEmail()
                val candidate = IntentRouter.spokenEmail(IntentRouter.normalize(text))
                if (IntentRouter.isEmail(candidate)) {
                    pendingDraft = draft.copy(to = candidate)
                    diag(text, "Slot(EMAIL_TO)", "DraftEmail", "recipient set")
                    continueDraft(text)
                } else {
                    val prompt = "I need an email address, like aman at gmail dot com. " +
                        "What's ${IntentRouter.normalize(text)}'s email? Say cancel to stop."
                    state = SessionState.AwaitingSlot(Slot.EMAIL_TO, prompt)
                    status = prompt
                    diag(text, "Slot(EMAIL_TO)", "DraftEmail", "not an email")
                    speakOnly(prompt)
                }
            }
            Slot.EMAIL_SUBJECT -> {
                val draft = pendingDraft ?: Intent.DraftEmail()
                pendingDraft = draft.copy(
                    subject = if (skip) "" else IntentRouter.normalize(text), subjectSet = true,
                )
                diag(text, "Slot(EMAIL_SUBJECT)", "DraftEmail", "subject set")
                continueDraft(text)
            }
            Slot.EMAIL_BODY -> {
                val draft = pendingDraft ?: Intent.DraftEmail()
                pendingDraft = draft.copy(
                    body = if (skip) "" else IntentRouter.normalize(text), bodySet = true,
                )
                diag(text, "Slot(EMAIL_BODY)", "DraftEmail", "body set")
                continueDraft(text)
            }
            Slot.CALL_WHO -> {
                diag(text, "Slot(CALL_WHO)", "CallContact", "who set")
                maybeConfirm(text, Intent.CallContact(IntentRouter.cleanWho(IntentRouter.normalize(text))))
            }
            Slot.SMS_WHO -> {
                val sms = pendingSms ?: Intent.SmsDraft()
                pendingSms = sms.copy(who = IntentRouter.cleanWho(IntentRouter.normalize(text)))
                diag(text, "Slot(SMS_WHO)", "SmsDraft", "who set")
                continueSms(text)
            }
            Slot.SMS_BODY -> {
                val sms = pendingSms ?: Intent.SmsDraft()
                pendingSms = sms.copy(body = if (skip) "" else IntentRouter.normalize(text))
                diag(text, "Slot(SMS_BODY)", "SmsDraft", "body set")
                continueSms(text)
            }
            Slot.REMEMBER_FACT -> {
                diag(text, "Slot(REMEMBER_FACT)", "Remember", "fact set")
                doRemember(text, IntentRouter.normalize(text))
            }
            Slot.CONTACT_CHOICE -> handleContactChoice(text, lower)
        }
    }

    private fun handleContactChoice(text: String, lower: String) {
        val pending = ambiguousPending
        if (pending == null) { reply("That choice expired. Ask me again."); return }
        val choice = lower.removePrefix("the ").trim()
        val ordinal = when {
            choice.startsWith("first") || choice == "1" || choice.startsWith("one") -> 0
            choice.startsWith("second") || choice == "2" || choice.startsWith("two") -> 1
            choice.startsWith("third") || choice == "3" || choice.startsWith("three") -> 2
            else -> ambiguousOptions.indexOfFirst {
                it.name.lowercase().contains(lower) || lower.contains(it.name.lowercase())
            }
        }
        val chosen = ambiguousOptions.getOrNull(ordinal)
        if (chosen == null) {
            val prompt = "Which one? " + ambiguousOptions.joinToString(", ") { it.name } + ". Say the name."
            state = SessionState.AwaitingSlot(Slot.CONTACT_CHOICE, prompt)
            status = prompt
            diag(text, "Slot(CONTACT_CHOICE)", pending.describe(), "no match")
            speakOnly(prompt)
            return
        }
        ambiguousPending = null
        ambiguousOptions = emptyList()
        val resolved = when (pending) {
            is Intent.CallContact -> Intent.CallContact(chosen.number)
            is Intent.SmsDraft -> pending.copy(who = chosen.number)
            else -> pending
        }
        diag(text, "Slot(CONTACT_CHOICE)", resolved.describe(), "choice made")
        execute(text, resolved)
    }

    private fun handleIntent(text: String, routed: Intent) {
        // User custom rules win over generic routing (except stop/cancel above).
        val customMatch = matchCustom(text)
        if (customMatch != null && routed !is Intent.Yes && routed !is Intent.No) {
            val (custom, input) = customMatch
            diag(text, "Custom(${custom.trigger})", custom.kind, "matched")
            when (custom.kind) {
                // The rule's own value names the app; never hardwire Gmail.
                "open_app" -> {
                    val app = custom.value.trim().lowercase()
                        .removePrefix("app:").trim()
                    if (app == "gmail") maybeConfirm(text, Intent.OpenGmail)
                    else if (app in IntentRouter.KNOWN_APPS) {
                        maybeConfirm(text, Intent.OpenApp(app))
                    } else {
                        reply("I don't know an app called ${custom.value} yet.")
                    }
                }
                "open_url" -> {
                    // "search cats" -> ...?q=cats (URL-encoded remainder).
                    val encoded = java.net.URLEncoder.encode(input, "UTF-8")
                        .replace("+", "%20")
                    val url = custom.value.replace("{input}", encoded)
                    if (IntentRouter.isSafeHttps(url)) maybeConfirm(text, Intent.OpenUrl(url))
                    else reply("That custom link isn't a safe https link, so I blocked it.")
                }
                else -> reply(custom.reply.ifBlank { custom.value })
            }
            return
        }
        when (routed) {
            is Intent.OpenGmail -> maybeConfirm(text, routed)
            is Intent.DraftEmail -> { pendingDraft = routed; continueDraft(text) }
            is Intent.CallContact ->
                if (routed.who.isBlank()) awaitSlot(Slot.CALL_WHO, "Who should I call?", text, routed)
                else maybeConfirm(text, routed)
            is Intent.SmsDraft -> { pendingSms = routed; continueSms(text) }
            is Intent.OpenUrl -> maybeConfirm(text, routed)
            is Intent.OpenApp -> maybeConfirm(text, routed)
            is Intent.Remember ->
                if (routed.fact.isBlank()) {
                    awaitSlot(Slot.REMEMBER_FACT, "What should I remember?", text, routed)
                } else doRemember(text, routed.fact)
            is Intent.Recall -> {
                val found = if (routed.query.isBlank()) memory.allMemories() else memory.recall(routed.query)
                diag(text, routed.describe(), "recall", "${found.size} found")
                reply(
                    if (found.isEmpty()) "I don't have that in memory yet."
                    else found.joinToString(". "),
                )
            }
            is Intent.Forget -> {
                val removed = memory.forget(routed.query)
                diag(text, routed.describe(), "forget", "$removed removed")
                reply(
                    if (removed == 0) "I had nothing matching that."
                    else "Forgot $removed ${if (removed == 1) "memory" else "memories"}.",
                )
            }
            is Intent.Help -> {
                diag(text, routed.describe(), "help", "spoken")
                reply(
                    "I can open Gmail and keep listening, draft emails, call or text people " +
                        "from your contacts, open websites, and remember things. Try: open Gmail, " +
                        "then draft an email, or call Aman.",
                )
            }
            is Intent.Yes, is Intent.No, is Intent.Cancel -> {
                diag(text, routed.describe(), "none", "nothing pending")
                reply("Nothing is waiting for a yes or no. Tell me what to do.")
            }
            is Intent.StopListening -> Unit // handled earlier
            is Intent.Custom -> Unit // handled via matchCustom
            is Intent.Chat -> {
                diag(text, routed.describe(), "chat", "model")
                state = SessionState.Thinking
                status = "Thinking on-device…"
                notifyChange()
                val turn = generation
                chat.request(routed.text) { answer ->
                    if (turn == generation) reply(answer)
                }
            }
        }
    }

    private fun continueDraft(sourceText: String) {
        val draft = pendingDraft ?: return
        when {
            draft.to.isBlank() ->
                awaitSlot(Slot.EMAIL_TO, "Who should I email? Say the email address.", sourceText, draft)
            !IntentRouter.isEmail(draft.to) -> {
                val prompt = "I need ${draft.to}'s email address, like aman at gmail dot com."
                awaitSlot(Slot.EMAIL_TO, prompt, sourceText, draft)
            }
            !draft.subjectSet ->
                awaitSlot(Slot.EMAIL_SUBJECT, "What's the subject? Say skip for none.", sourceText, draft)
            !draft.bodySet ->
                awaitSlot(Slot.EMAIL_BODY, "What should the email say? Say skip for none.", sourceText, draft)
            else -> {
                pendingDraft = null
                maybeConfirm(sourceText, draft)
            }
        }
    }

    private fun continueSms(sourceText: String) {
        val sms = pendingSms ?: return
        when {
            sms.who.isBlank() -> awaitSlot(Slot.SMS_WHO, "Who should I text?", sourceText, sms)
            sms.body.isBlank() ->
                awaitSlot(Slot.SMS_BODY, "What should the message say?", sourceText, sms)
            else -> {
                pendingSms = null
                maybeConfirm(sourceText, sms)
            }
        }
    }

    private fun awaitSlot(slot: Slot, prompt: String, sourceText: String, intent: Intent) {
        pendingSlot = slot
        state = SessionState.AwaitingSlot(slot, prompt)
        status = prompt
        diag(sourceText, intent.describe(), "awaiting $slot", "prompt shown")
        _messages.add(ChatMessage(prompt, mine = false)); trimMessages()
        speakOnly(prompt)
        notifyChange()
    }

    private fun maybeConfirm(sourceText: String, intent: Intent) {
        pendingSlot = null
        if (settings.confirmBeforeActions && intent !is Intent.Remember) {
            pendingConfirm = intent
            val prompt = "Shall I ${actionVerb(intent)}? Say yes or no."
            state = SessionState.AwaitingConfirm(intent.describe(), prompt)
            status = prompt
            diag(sourceText, intent.describe(), "confirm", "awaiting yes/no")
            _messages.add(ChatMessage(prompt, mine = false)); trimMessages()
            speakOnly(prompt)
            notifyChange()
        } else {
            execute(sourceText, intent)
        }
    }

    @Suppress("TooGenericExceptionCaught") // executor/model/OEM failures must never crash the session
    private fun execute(sourceText: String, intent: Intent) {
        state = SessionState.Routing
        val result = try {
            executor.execute(intent)
        } catch (e: RuntimeException) {
            ExecResult.Failure("That didn't work on this phone. ${e.message ?: ""}".trim())
        }
        when (result) {
            is ExecResult.Success -> {
                needsContactsPermission = false
                // Continuous upgrade happens HERE, synchronously, before the
                // mic loop decides whether to run another round.
                if (settings.continuousListening && intent.opensAnotherApp()) {
                    continuous = true
                }
                diag(sourceText, intent.describe(), "execute", "ok: ${result.message}")
                reply(result.message)
            }
            is ExecResult.Failure -> {
                needsContactsPermission = result.needsContactsPermission
                diag(sourceText, intent.describe(), "execute", "failed: ${result.message}")
                reply(result.message, failed = true)
            }
            is ExecResult.Ambiguous -> {
                ambiguousOptions = result.options
                ambiguousPending = result.pending
                pendingSlot = Slot.CONTACT_CHOICE
                state = SessionState.AwaitingSlot(Slot.CONTACT_CHOICE, result.prompt)
                status = result.prompt
                diag(sourceText, intent.describe(), "execute", "ambiguous: ${result.options.size}")
                _messages.add(ChatMessage(result.prompt, mine = false)); trimMessages()
                speakOnly(result.prompt)
                notifyChange()
            }
        }
    }

    /**
     * Model-proposed actions: https only, generation-checked (a stale
     * model turn the user already left cannot act), and ALWAYS confirmed
     * by the user first — model output is untrusted (prompt injection via
     * memories/transcript must not silently open links), regardless of
     * the confirm-before-actions toggle.
     */
    public fun executeModelAction(intent: Intent, generation: Long): Boolean {
        if (generation != this.generation) return false
        val prompt = when {
            intent is Intent.OpenUrl && IntentRouter.isSafeHttps(intent.url) ->
                "The model suggests opening " +
                    "${intent.url.removePrefix("https://").substringBefore("/")}. Say yes or no."
            intent is Intent.Help -> "Shall I ${actionVerb(intent)}? Say yes or no."
            else -> return false
        }
        pendingConfirm = intent
        pendingSlot = null
        state = SessionState.AwaitingConfirm(intent.describe(), prompt)
        status = prompt
        diag("(model)", intent.describe(), "confirm", "awaiting yes/no")
        _messages.add(ChatMessage(prompt, mine = false)); trimMessages()
        speakOnly(prompt)
        notifyChange()
        return true
    }

    private fun doRemember(sourceText: String, fact: String) {
        pendingSlot = null
        memory.remember(fact)
        diag(sourceText, "Remember", "remember", "saved")
        reply("Remembered: $fact")
    }

    /** Matched rule plus the spoken remainder after the trigger ({input}). */
    private fun matchCustom(text: String): Pair<CustomRule, String>? {
        val normalized = IntentRouter.normalize(text)
        val lower = normalized.lowercase()
        val rule = customRules().firstOrNull { candidate ->
            val trigger = candidate.trigger.trim().lowercase()
            trigger.isNotEmpty() && (lower == trigger || lower.startsWith("$trigger "))
        } ?: return null
        val input = normalized.drop(rule.trigger.trim().length).trim()
        return rule to input
    }

    private fun actionVerb(intent: Intent): String = when (intent) {
        is Intent.OpenGmail -> "open Gmail"
        is Intent.DraftEmail -> "open a draft to ${intent.to}"
        is Intent.CallContact -> "call ${intent.who}"
        is Intent.SmsDraft -> "text ${intent.who}"
        is Intent.OpenUrl -> "open ${intent.url.removePrefix("https://").substringBefore("/")}"
        is Intent.OpenApp -> "open ${intent.app}"
        else -> "do that"
    }

    private fun Intent.opensAnotherApp(): Boolean =
        this is Intent.OpenGmail || this is Intent.DraftEmail ||
            this is Intent.CallContact || this is Intent.SmsDraft || this is Intent.OpenUrl ||
            this is Intent.OpenApp

    /** Speak (if toggle on) with truthful Speaking state; then settle. */
    public fun reply(text: String, speak: Boolean = true, failed: Boolean = false) {
        _messages.add(ChatMessage(text, mine = false)); trimMessages()
        status = text
        if (speak && settings.speakReplies) {
            state = SessionState.Speaking
            isSpeaking = true
            val turn = generation
            speakingGeneration = turn
            notifyChange()
            speaker.speak(text) {
                if (speakingGeneration == turn) isSpeaking = false
                if (turn == generation) settle(failed)
            }
        } else {
            settle(failed)
        }
        notifyChange()
    }

    private fun speakOnly(text: String) {
        if (!settings.speakReplies) return
        val awaiting = state
        val turn = generation
        isSpeaking = true
        speakingGeneration = turn
        speaker.speak(text) {
            if (speakingGeneration == turn) isSpeaking = false
            if (turn != generation) return@speak
            // Prompt finished; stay in the awaiting state for the answer.
            if (state == SessionState.Speaking) state = awaiting
            notifyChange()
        }
    }

    private fun settle(failed: Boolean) {
        state = when {
            awaitingInput() -> state
            wantsListening() -> SessionState.Listening
            failed -> SessionState.Error(status)
            else -> SessionState.Idle
        }
        if (state == SessionState.Listening) {
            status = "Listening… tell me what to do, or say stop."
        }
        notifyChange()
    }

    private fun diag(transcript: String, intent: String, action: String, result: String) {
        _diagnostics.add(
            DiagEntry(clock(), redactTranscript(transcript), intent, action, redactResult(result)),
        )
        while (_diagnostics.size > MAX_DIAG) _diagnostics.removeAt(0)
    }

    private fun trimMessages() {
        while (_messages.size > MAX_MESSAGES) _messages.removeAt(0)
    }

    private fun notifyChange() {
        onChange?.invoke()
    }

    /**
     * Diagnostics are persisted and shown on Home, so they must never carry
     * a transcript snippet: emails, phone-like digit runs, and long free
     * text are stripped, leaving only the shape of what happened.
     */
    /** Only the command verb survives ("call", "draft"); never the content. */
    private fun redactTranscript(value: String): String =
        value.trim().split(Regex("\\s+")).firstOrNull().orEmpty().take(24)

    /** Execution results embed names/addresses; keep only the outcome class. */
    private fun redactResult(value: String): String = when {
        value.startsWith("ok:") -> "ok"
        value.startsWith("failed:") -> "failed"
        else -> redact(value)
    }

    private fun redact(value: String): String {
        var out = value
            .replace(Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+"), "<email>")
            .replace(Regex("""\+?\d[\d\s-]{5,}\d"""), "<number>")
        if (out.length > 48) out = out.take(48) + "…"
        return out
    }

    public fun diagnosticsText(): String =
        _diagnostics.joinToString("\n") { it.line() }.ifBlank { "No commands yet." }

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
