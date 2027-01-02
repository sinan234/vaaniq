package io.github.sinan234.vaaniq

/**
 * Shared session state plus lifecycle transitions (listening start/stop,
 * speech errors, restore). Routing, actions, output, and diagnostics live
 * in collaborators ([SessionCoreRouter], [SessionCoreActions],
 * [SessionCoreOutput], [SessionCoreJournal]) that operate on this state;
 * [SessionCore] is the public facade wiring them together.
 *
 * Public only because [SessionCore] inherits its lifecycle API from here:
 * the constructor is internal, so it cannot be instantiated or subclassed
 * outside this module and is not a stable API of its own.
 */
public abstract class SessionCoreState internal constructor(
    internal val executor: ActionExecutor,
    internal val memory: MemoryStore,
    internal val speaker: Speaker,
    internal val chat: ChatHandler,
    internal val customRules: () -> List<CustomRule>,
    internal val clock: () -> Long,
) {
    public var settings: SessionSettings = SessionSettings()
    public var state: SessionState = SessionState.Idle
        internal set
    public var status: String = "Tap the orb and talk, or type below."
        internal set
    public var continuous: Boolean = false
        internal set
    public var needsContactsPermission: Boolean = false
        internal set

    internal val mutableMessages = mutableListOf<ChatMessage>()
    public val messages: List<ChatMessage> get() = mutableMessages.toList()
    internal val mutableDiagnostics = mutableListOf<DiagEntry>()
    public val diagnostics: List<DiagEntry> get() = mutableDiagnostics.toList()

    internal var pendingDraft: Intent.DraftEmail? = null
    internal var pendingSms: Intent.SmsDraft? = null
    internal var pendingConfirm: Intent? = null
    internal var ambiguousOptions: List<ContactOption> = emptyList()
    internal var ambiguousPending: Intent? = null
    internal var pendingSlot: Slot? = null
    internal var speakingCount: Int = 0
    public val isSpeaking: Boolean get() = speakingCount > 0

    /**
     * Monotonic turn token. Every new transcript, stop, and fatal error
     * starts a new generation; async completions (model reply/action, TTS
     * done) captured under an older generation are dropped instead of
     * overwriting or acting on behalf of a turn the user already left.
     */
    internal var generation: Long = 0L
    internal var speakingGeneration: Long = -1L

    /** Runtime hooks this to publish StateFlow + persist. */
    public var onChange: (() -> Unit)? = null
    public var onAppChoice: ((String, String) -> Unit)? = null

    /** Diagnostics/message bookkeeping over this state; see [SessionCoreJournal]. */
    internal val journal: SessionCoreJournal = SessionCoreJournal(this)

    internal fun clearPending() {
        pendingDraft = null; pendingSms = null; pendingConfirm = null
        ambiguousPending = null; ambiguousOptions = emptyList(); pendingSlot = null
    }

    internal fun notifyChange() {
        onChange?.invoke()
    }

    public fun restore(messages: List<ChatMessage>, diagnostics: List<DiagEntry>, status: String) {
        mutableMessages.clear(); mutableMessages.addAll(messages.takeLast(SessionCore.MAX_MESSAGES))
        mutableDiagnostics.clear()
        mutableDiagnostics.addAll(
            diagnostics.takeLast(SessionCore.MAX_DIAG).map {
                it.copy(transcript = journal.redactTranscript(it.transcript), result = journal.redactResult(it.result))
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
        speakingCount = 0
        speaker.stop()
        state = SessionState.Idle
        status = reason
        notifyChange()
    }

    public fun onSpeechError(humanMessage: String, fatal: Boolean) {
        journal.diag("(speech error)", "SpeechError", "none", humanMessage)
        if (fatal) {
            // A dead recognizer must not leave a slot/confirm orphaned for
            // a later stray "yes" or typed answer to resume.
            generation += 1
            continuous = false
            clearPending()
            speakingCount = 0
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
}
