package io.github.sinan234.vaaniq

import android.util.Log
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.Executors

/**
 * Owns the observable session flows and ordered persistence for
 * [SessionRuntime]. Holds the runtime only to read its core/data/scope/lock
 * at publish time; it never calls back during construction.
 */
internal class SessionRuntimePublisher(private val runtime: SessionRuntime) {
    // Session persists run on one thread in publish order (never parallel
    // IO launches racing to overwrite each other with stale snapshots).
    private val persistDispatcher =
        Executors.newSingleThreadExecutor { r -> Thread(r, "vaaniq-persist") }
            .asCoroutineDispatcher()
    private var persistSeq: Long = 0L

    private val _snapshot = MutableStateFlow(SessionSnapshot())
    internal val snapshotFlow: StateFlow<SessionSnapshot> = _snapshot.asStateFlow()
    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    internal val messagesFlow: StateFlow<List<ChatMessage>> = _messages.asStateFlow()
    private val _partial = MutableStateFlow("")
    internal val partialFlow: StateFlow<String> = _partial.asStateFlow()
    private val _level = MutableStateFlow(0f)
    internal val levelFlow: StateFlow<Float> = _level.asStateFlow()

    internal fun clearPartial() { _partial.value = "" }

    internal fun setPartial(text: String) { _partial.value = text }

    internal fun setLevel(rms: Float) { _level.value = rms }

    @Suppress("TooGenericExceptionCaught") // executor/model/OEM failures must never crash the session
    internal fun publish() {
        val snap = synchronized(runtime.lock) {
            SessionSnapshot(
                state = runtime.core.state,
                status = runtime.core.status,
                continuous = runtime.core.continuous,
                needsContactsPermission = runtime.core.needsContactsPermission,
                lastReply = runtime.core.messages.lastOrNull { !it.mine }?.text.orEmpty(),
                lastDiagnostic = runtime.core.diagnostics.lastOrNull()?.line().orEmpty(),
            )
        }
        _snapshot.value = snap
        _messages.value = synchronized(runtime.lock) { runtime.core.messages }
        val seq = synchronized(runtime.lock) { ++persistSeq }
        runtime.scope.launch(persistDispatcher) {
            try {
                // Coalesce: a newer publish supersedes queued older ones,
                // and the single thread keeps writes in order.
                if (synchronized(runtime.lock) { seq != persistSeq }) return@launch
                val msgs: List<ChatMessage>
                val diags: List<DiagEntry>
                val status: String
                synchronized(runtime.lock) {
                    msgs = runtime.core.messages; diags = runtime.core.diagnostics; status = runtime.core.status
                }
                runtime.data.saveSession(msgs, diags, status)
            } catch (e: RuntimeException) {
                Log.w("Vaaniq", "Session persist failed", e)
            }
        }
    }
}
