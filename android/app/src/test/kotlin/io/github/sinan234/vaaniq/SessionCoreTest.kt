package io.github.sinan234.vaaniq

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fake-STT end-to-end logic tests (Plan V2 gate 7.3): scripted transcripts
 * drive the exact state machine + loop policy the mic service uses.
 */
public class SessionCoreTest {

    private class FakeExecutor : ActionExecutor {
        val executed = mutableListOf<Intent>()
        var ambiguousFor: String? = null
        var failNext: ExecResult.Failure? = null
        override fun execute(intent: Intent): ExecResult {
            val failure = failNext
            val who = when (intent) {
                is Intent.CallContact -> intent.who
                is Intent.SmsDraft -> intent.who
                else -> null
            }
            return when {
                failure != null -> {
                    failNext = null
                    failure
                }
                who != null && who == ambiguousFor -> ExecResult.Ambiguous(
                    prompt = "I found 2 people matching $who: Aman Nizar, Aman Kumar. Which one?",
                    options = listOf(
                        ContactOption("Aman Nizar", "1111111"),
                        ContactOption("Aman Kumar", "2222222"),
                    ),
                    pending = intent,
                )
                else -> {
                    executed.add(intent)
                    ExecResult.Success("Done: ${intent.describe()}")
                }
            }
        }
    }

    private class FakeMemory : MemoryStore {
        val facts = mutableListOf<String>()
        override fun remember(fact: String) { facts.add(fact) }
        override fun recall(query: String): List<String> =
            facts.filter { it.contains(query, ignoreCase = true) }
        override fun forget(query: String): Int {
            val before = facts.size
            facts.removeAll { it.contains(query, ignoreCase = true) }
            return before - facts.size
        }
        override fun allMemories(): List<String> = facts.toList()
    }

    private class FakeSpeaker(var autoDone: Boolean = true) : Speaker {
        val spoken = mutableListOf<String>()
        private val pendingDone = ArrayDeque<() -> Unit>()
        override fun speak(text: String, onDone: () -> Unit) {
            spoken.add(text)
            if (autoDone) onDone() else pendingDone.addLast(onDone)
        }
        override fun stop() { while (pendingDone.isNotEmpty()) pendingDone.removeFirst().invoke() }
        fun finishSpeaking() { if (pendingDone.isNotEmpty()) pendingDone.removeFirst().invoke() }
    }

    private class Harness(settings: SessionSettings = SessionSettings()) {
        val executor = FakeExecutor()
        val memory = FakeMemory()
        val speaker = FakeSpeaker()
        val core = SessionCore(
            executor = executor,
            memory = memory,
            speaker = speaker,
            chat = ChatHandler { text, reply -> reply("Chat answer to: $text") },
            customRules = {
                listOf(
                    CustomRule("open youtube", "open_url", "https://www.youtube.com", "Opening YouTube."),
                    CustomRule("search", "open_url", "https://duckduckgo.com/?q={input}", "Searching."),
                    CustomRule("open chat", "open_app", "whatsapp", "Opening WhatsApp."),
                )
            },
            clock = { 1_000L },
        ).apply { this.settings = settings }

        /** Mirrors MicForegroundService.listenLoop round decisions. */
        fun fakeSttSession(script: List<String>): List<SessionState> {
            val states = mutableListOf<SessionState>()
            core.beginListening(continuousMode = false)
            var index = 0
            while (index < script.size && (states.isEmpty() || core.wantsListening())) {
                core.onTranscript(script[index])
                states.add(core.state)
                index += 1
            }
            return states
        }
    }

    @Test
    public fun gmailThenDraftThenCallKeepsListening() {
        // The exact v0.5 failure script.
        val h = Harness()
        val states = h.fakeSttSession(
            listOf(
                "open gmail",
                "draft an email to aman@example.com subject hello body see you",
                "call Aman",
                "stop",
            ),
        )
        assertEquals(
            listOf<Intent>(
                Intent.OpenGmail,
                Intent.DraftEmail("aman@example.com", "hello", "see you", true, true),
                Intent.CallContact("Aman"),
            ),
            h.executor.executed,
        )
        // After each app-opening action the session stayed listening.
        assertEquals(SessionState.Listening, states[0])
        assertEquals(SessionState.Listening, states[1])
        assertEquals(SessionState.Listening, states[2])
        assertEquals(SessionState.Idle, h.core.state)
        assertFalse(h.core.continuous)
    }

    @Test
    public fun continuousUpgradeDuringOneShotIsNotDropped() {
        val h = Harness()
        h.core.beginListening(continuousMode = false)
        assertFalse(h.core.continuous)
        h.core.onTranscript("open gmail")
        // Upgrade applied synchronously inside routing, before loop decision.
        assertTrue(h.core.continuous)
        assertTrue(h.core.wantsListening())
        // Explicit service-style upgrade mid-session also sticks.
        val h2 = Harness()
        h2.core.beginListening(continuousMode = false)
        h2.core.upgradeToContinuous()
        h2.core.beginListening(continuousMode = false)
        assertTrue(h2.core.continuous)
    }

    @Test
    public fun continuousToggleOffStopsAfterAction() {
        val h = Harness(SessionSettings(continuousListening = false))
        h.fakeSttSession(listOf("open gmail", "call Aman"))
        assertEquals(listOf<Intent>(Intent.OpenGmail), h.executor.executed)
        assertEquals(SessionState.Idle, h.core.state)
    }

    @Test
    public fun draftSlotFillingDialogue() {
        val h = Harness()
        h.core.beginListening(continuousMode = false)
        h.core.onTranscript("draft an email")
        assertTrue(h.core.state is SessionState.AwaitingSlot)
        assertEquals(Slot.EMAIL_TO, (h.core.state as SessionState.AwaitingSlot).slot)
        assertTrue(h.core.wantsListening())
        h.core.onTranscript("aman at gmail dot com")
        assertEquals(Slot.EMAIL_SUBJECT, (h.core.state as SessionState.AwaitingSlot).slot)
        h.core.onTranscript("meeting tomorrow")
        assertEquals(Slot.EMAIL_BODY, (h.core.state as SessionState.AwaitingSlot).slot)
        h.core.onTranscript("skip")
        assertEquals(
            listOf<Intent>(Intent.DraftEmail("aman@gmail.com", "meeting tomorrow", "", true, true)),
            h.executor.executed,
        )
    }

    @Test
    public fun draftNameRecipientAsksForEmail() {
        val h = Harness()
        h.core.onTranscript("draft an email to Aman subject hi body hello")
        val state = h.core.state as SessionState.AwaitingSlot
        assertEquals(Slot.EMAIL_TO, state.slot)
        assertTrue(state.prompt.contains("Aman"))
        h.core.onTranscript("aman@example.com")
        assertEquals("aman@example.com", (h.executor.executed.single() as Intent.DraftEmail).to)
    }

    @Test
    public fun cancelDuringSlotsAbortsDraft() {
        val h = Harness()
        h.core.onTranscript("draft an email")
        h.core.onTranscript("cancel")
        assertTrue(h.executor.executed.isEmpty())
        assertFalse(h.core.state is SessionState.AwaitingSlot)
    }

    @Test
    public fun confirmToggleEnforced() {
        val h = Harness(SessionSettings(confirmBeforeActions = true))
        h.core.beginListening(continuousMode = false)
        h.core.onTranscript("call Aman")
        assertTrue(h.core.state is SessionState.AwaitingConfirm)
        assertTrue(h.executor.executed.isEmpty())
        assertTrue(h.core.wantsListening())
        h.core.onTranscript("yes")
        assertEquals(listOf<Intent>(Intent.CallContact("Aman")), h.executor.executed)

        val h2 = Harness(SessionSettings(confirmBeforeActions = true))
        h2.core.onTranscript("open gmail")
        h2.core.onTranscript("no")
        assertTrue(h2.executor.executed.isEmpty())
    }

    @Test
    public fun speakToggleEnforcedAndSpeakingStateTruthful() {
        val quiet = Harness(SessionSettings(speakReplies = false))
        quiet.core.onTranscript("open gmail")
        assertTrue(quiet.speaker.spoken.isEmpty())

        val h = Harness()
        h.speaker.autoDone = false
        h.core.onTranscript("open gmail")
        assertEquals(SessionState.Speaking, h.core.state)
        assertTrue(h.core.isSpeaking)
        // Ack + result are two queued utterances; both must finish.
        h.speaker.finishSpeaking()
        assertTrue(h.core.isSpeaking)
        h.speaker.finishSpeaking()
        assertEquals(SessionState.Listening, h.core.state)
        assertFalse(h.core.isSpeaking)
    }

    @Test
    public fun ambiguousContactDisambiguation() {
        val h = Harness()
        h.executor.ambiguousFor = "Aman"
        h.core.beginListening(continuousMode = false)
        h.core.onTranscript("call Aman")
        val state = h.core.state as SessionState.AwaitingSlot
        assertEquals(Slot.CONTACT_CHOICE, state.slot)
        h.core.onTranscript("Aman Kumar")
        assertEquals(listOf<Intent>(Intent.CallContact("2222222")), h.executor.executed)

        val h2 = Harness()
        h2.executor.ambiguousFor = "Aman"
        h2.core.onTranscript("text Aman saying hi")
        h2.core.onTranscript("the first one")
        assertEquals(listOf<Intent>(Intent.SmsDraft("1111111", "hi")), h2.executor.executed)
    }

    @Test
    public fun smsAndUrlAndRememberFlows() {
        val h = Harness()
        h.core.onTranscript("text Aman")
        assertEquals(Slot.SMS_BODY, (h.core.state as SessionState.AwaitingSlot).slot)
        h.core.onTranscript("I am on my way")
        assertEquals(Intent.SmsDraft("Aman", "I am on my way"), h.executor.executed.last())

        h.core.onTranscript("open youtube.com")
        assertEquals(Intent.OpenUrl("https://youtube.com"), h.executor.executed.last())

        h.core.onTranscript("remember that my keys are in the drawer")
        assertEquals(listOf("my keys are in the drawer"), h.memory.facts)
        h.core.onTranscript("what do you remember about keys")
        assertTrue(h.core.messages.last().text.contains("drawer"))
        h.core.onTranscript("forget keys")
        assertTrue(h.memory.facts.isEmpty())
    }

    @Test
    public fun customRuleAndChatFallback() {
        val h = Harness()
        h.core.onTranscript("open youtube")
        assertEquals(Intent.OpenUrl("https://www.youtube.com"), h.executor.executed.single())
        h.core.onTranscript("tell me a joke")
        assertTrue(h.core.messages.last().text.startsWith("Chat answer"))
    }

    @Test
    public fun failureSpeaksSpecificReasonAndDiagnosticsRecorded() {
        val h = Harness()
        h.executor.failNext = ExecResult.Failure(
            "I need contacts permission to find Aman.", needsContactsPermission = true,
        )
        h.core.onTranscript("call Aman")
        assertTrue(h.core.needsContactsPermission)
        assertTrue(h.core.status.contains("contacts permission"))
        val diag = h.core.diagnostics.last()
        // Diagnostics carry no transcript snippet / contact name.
        assertEquals("call", diag.transcript)
        assertTrue(diag.intent.contains("CallContact"))
        assertTrue(diag.result.contains("failed"))
        assertFalse(h.core.diagnosticsText().contains("Aman"))
    }

    @Test
    public fun modelActionValidation() {
        val h = Harness()
        val gen = h.core.currentGeneration()
        assertFalse(h.core.executeModelAction(Intent.OpenUrl("http://example.com"), gen))
        assertFalse(h.core.executeModelAction(Intent.OpenUrl("https://192.168.1.1/admin"), gen))
        assertFalse(h.core.executeModelAction(Intent.CallContact("Aman"), gen))
        // Stale generation cannot act.
        assertFalse(h.core.executeModelAction(Intent.OpenUrl("https://example.com"), gen + 99))
        // Valid model action always needs user confirmation first.
        assertTrue(h.core.executeModelAction(Intent.OpenUrl("https://example.com"), gen))
        assertTrue(h.core.state is SessionState.AwaitingConfirm)
        assertTrue(h.executor.executed.isEmpty())
        h.core.onTranscript("yes")
        assertEquals(listOf<Intent>(Intent.OpenUrl("https://example.com")), h.executor.executed)
    }

    @Test
    public fun searchInputAndOpenAppCustomRules() {
        val h = Harness()
        h.core.onTranscript("search cute cats")
        assertEquals(
            Intent.OpenUrl("https://duckduckgo.com/?q=cute%20cats"),
            h.executor.executed.last(),
        )
        h.core.onTranscript("open chat")
        // open_app uses the rule's app, never hardwired Gmail.
        assertEquals(Intent.OpenApp("whatsapp"), h.executor.executed.last())
    }

    @Test
    public fun fatalErrorClearsOrphanSlotsAndLoopEndSettles() {
        val h = Harness()
        h.core.onTranscript("draft an email")
        assertTrue(h.core.state is SessionState.AwaitingSlot)
        h.core.onSpeechError("Voice pack missing.", fatal = true)
        assertTrue(h.core.state is SessionState.Error)
        // A later stray answer must not resume the orphaned draft.
        h.core.onTranscript("aman@example.com")
        assertTrue(h.executor.executed.none { it is Intent.DraftEmail })

        val h2 = Harness()
        h2.core.beginListening(continuousMode = true)
        h2.core.onListeningEnded("Speech gave up. Type instead.")
        assertFalse(h2.core.continuous)
        assertTrue(h2.core.state is SessionState.Error)
        assertFalse(h2.core.wantsListening())
    }

    @Test
    public fun staleChatReplyIsDropped() {
        val executor = FakeExecutor()
        var pendingReply: ((String) -> Unit)? = null
        val core = SessionCore(
            executor = executor,
            memory = FakeMemory(),
            speaker = FakeSpeaker(),
            chat = ChatHandler { _, reply -> pendingReply = reply },
            clock = { 1_000L },
        )
        core.onTranscript("tell me a joke")
        assertEquals(SessionState.Thinking, core.state)
        core.stopListening()
        pendingReply?.invoke("late answer")
        assertTrue(core.messages.none { it.text == "late answer" })
        assertEquals(SessionState.Idle, core.state)
    }

    @Test
    public fun restartPolicyByErrorClass() {
        assertEquals(-1L, RestartPolicy.delayMs(RestartPolicy.ERROR_LANGUAGE_UNAVAILABLE, 1))
        assertEquals(-1L, RestartPolicy.delayMs(RestartPolicy.ERROR_INSUFFICIENT_PERMISSIONS, 1))
        assertEquals(900L, RestartPolicy.delayMs(RestartPolicy.ERROR_RECOGNIZER_BUSY, 1))
        assertEquals(5_000L, RestartPolicy.delayMs(RestartPolicy.ERROR_TOO_MANY_REQUESTS, 1))
        assertEquals(350L, RestartPolicy.delayMs(RestartPolicy.ERROR_NO_MATCH, 1))
        assertEquals(-1L, RestartPolicy.delayMs(RestartPolicy.ERROR_NO_MATCH, 8))
        assertTrue(RestartPolicy.isFatal(RestartPolicy.ERROR_NETWORK))
        assertFalse(RestartPolicy.isFatal(RestartPolicy.ERROR_NO_MATCH))
    }

    @Test
    public fun speechErrorRecoveryKeepsDialogue() {
        val h = Harness()
        h.core.onTranscript("draft an email")
        h.core.onSpeechError("I didn't catch that.", fatal = false)
        assertTrue(h.core.state is SessionState.AwaitingSlot)
        assertTrue(h.core.wantsListening())
        h.core.onSpeechError("Voice pack missing.", fatal = true)
        assertFalse(h.core.continuous)
        assertTrue(h.core.state is SessionState.Error)
    }
}
