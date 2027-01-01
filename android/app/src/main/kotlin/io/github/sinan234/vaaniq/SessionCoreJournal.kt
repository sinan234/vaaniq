package io.github.sinan234.vaaniq

/**
 * Diagnostics and chat-history bookkeeping for [SessionCoreState].
 *
 * Diagnostics are persisted and shown on Home, so they must never carry
 * a transcript snippet: emails, phone-like digit runs, and long free
 * text are stripped, leaving only the shape of what happened.
 */
internal class SessionCoreJournal(private val session: SessionCoreState) {

    internal fun diag(transcript: String, intent: String, action: String, result: String) {
        session.mutableDiagnostics.add(
            DiagEntry(session.clock(), redactTranscript(transcript), intent, action, redactResult(result)),
        )
        while (session.mutableDiagnostics.size > SessionCore.MAX_DIAG) session.mutableDiagnostics.removeAt(0)
    }

    internal fun trimMessages() {
        while (session.mutableMessages.size > SessionCore.MAX_MESSAGES) session.mutableMessages.removeAt(0)
    }

    internal fun diagnosticsText(): String =
        session.mutableDiagnostics.joinToString("\n") { it.line() }.ifBlank { "No commands yet." }

    /** Only the command verb survives ("call", "draft"); never the content. */
    internal fun redactTranscript(value: String): String =
        value.trim().split(Regex("\\s+")).firstOrNull().orEmpty().take(24)

    /** Execution results embed names/addresses; keep only the outcome class. */
    internal fun redactResult(value: String): String = when {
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
}
