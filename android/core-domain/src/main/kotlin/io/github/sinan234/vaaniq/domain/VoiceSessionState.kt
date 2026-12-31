package io.github.sinan234.vaaniq.domain

/** Single voice-session state machine (plan §18.7). Pending confirmations never survive process death. */
public sealed interface VoiceSessionState {
    public data object Idle : VoiceSessionState
    public data object Listening : VoiceSessionState
    public data object Transcribing : VoiceSessionState
    public data object Thinking : VoiceSessionState
    public data object Speaking : VoiceSessionState
    public data class AwaitingConfirmation(public val turnId: Long, public val payloadHash: String) : VoiceSessionState
    public data class Error(public val reason: String) : VoiceSessionState
}

/** Type-level split: model can never propose deterministic-only capabilities (plan §18.3). */
public sealed interface VaaniqAction {
    public sealed interface Deterministic : VaaniqAction
    public sealed interface ModelProposed : VaaniqAction
}
