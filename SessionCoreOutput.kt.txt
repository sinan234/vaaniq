package io.github.sinan234.vaaniq

/**
 * Spoken/written replies for [SessionCoreState]: truthful Speaking state
 * while TTS runs, then settling back to Listening/Idle/Error.
 */
internal class SessionCoreOutput(
    private val session: SessionCoreState,
    private val journal: SessionCoreJournal,
) {

    /** Speak (if toggle on) with truthful Speaking state; then settle. */
    internal fun reply(text: String, speak: Boolean = true, failed: Boolean = false) {
        session.mutableMessages.add(ChatMessage(text, mine = false)); journal.trimMessages()
        session.status = text
        if (speak && session.settings.speakReplies) {
            session.state = SessionState.Speaking
            session.isSpeaking = true
            val turn = session.generation
            session.speakingGeneration = turn
            session.notifyChange()
            session.speaker.speak(text) {
                if (session.speakingGeneration == turn) session.isSpeaking = false
                if (turn == session.generation) settle(failed)
            }
        } else {
            settle(failed)
        }
        session.notifyChange()
    }

    internal fun speakOnly(text: String) {
        if (!session.settings.speakReplies) return
        val awaiting = session.state
        val turn = session.generation
        session.isSpeaking = true
        session.speakingGeneration = turn
        session.speaker.speak(text) {
            if (session.speakingGeneration == turn) session.isSpeaking = false
            if (turn != session.generation) return@speak
            // Prompt finished; stay in the awaiting state for the answer.
            if (session.state == SessionState.Speaking) session.state = awaiting
            session.notifyChange()
        }
    }

    private fun settle(failed: Boolean) {
        session.state = when {
            session.awaitingInput() -> session.state
            session.wantsListening() -> SessionState.Listening
            failed -> SessionState.Error(session.status)
            else -> SessionState.Idle
        }
        if (session.state == SessionState.Listening) {
            session.status = "Listening… tell me what to do, or say stop."
        }
        session.notifyChange()
    }
}
