package io.github.sinan234.vaaniq

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Coverage gate companion: exercises every core path in SessionCore +
 * IntentRouter (the classes the JaCoCo verification rule holds at 100%
 * line/method coverage). Behavioural assertions live in SessionCoreTest /
 * IntentRouterTest; here each branch is driven at least once.
 */
public class CoreCoverageTest {

    private class Exec(vararg results: ExecResult) : ActionExecutor {
        val queue = ArrayDeque(results.toList())
        val done = mutableListOf<Intent>()
        var throwNext: RuntimeException? = null
        override fun execute(intent: Intent): ExecResult {
            throwNext?.let { throwNext = null; throw it }
            done.add(intent)
            return if (queue.isEmpty()) ExecResult.Success("ok done") else queue.removeFirst()
        }
    }

    private class Mem : MemoryStore {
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

    private class Spk(var auto: Boolean = true) : Speaker {
        val spoken = mutableListOf<String>()
        var pending: (() -> Unit)? = null
        override fun speak(text: String, onDone: () -> Unit) {
            spoken.add(text)
            if (auto) onDone() else pending = onDone
        }
        override fun stop() { pending?.invoke(); pending = null }
        fun finish() { pending?.invoke(); pending = null }
    }

    private class H(
        settings: SessionSettings = SessionSettings(),
        rules: List<CustomRule> = emptyList(),
        vararg results: ExecResult,
    ) {
        val exec = Exec(*results)
        val mem = Mem()
        val spk = Spk()
        var chatReply: ((String) -> Unit)? = null
        var changes = 0
        val core = SessionCore(
            executor = exec, memory = mem, speaker = spk,
            chat = ChatHandler { _, reply -> chatReply = reply },
            customRules = { rules }, clock = { 42L },
        ).apply {
            this.settings = settings
            onChange = { changes++ }
        }
    }

    @Test
    public fun describeAndDiagLine() {
        val intents: List<Intent> = listOf(
            Intent.OpenGmail, Intent.DraftEmail("a@b.co", "s", "b", true, true),
            Intent.DraftEmail(), Intent.CallContact("Aman"), Intent.CallContact(),
            Intent.SmsDraft("Aman", "hi"), Intent.SmsDraft(),
            Intent.OpenUrl("https://example.com/x"), Intent.OpenApp("whatsapp"),
            Intent.Remember("fact"), Intent.Remember(), Intent.Recall("q"),
            Intent.Forget("q"), Intent.Custom(CustomRule("t", "k", "v", "r")),
            Intent.Help, Intent.StopListening, Intent.Cancel, Intent.Yes,
            Intent.No, Intent.Chat("hello"),
        )
        intents.forEach { assertTrue(it.describe().isNotBlank()) }
        assertEquals(
            "\"call\" -> CallContact -> execute -> ok",
            DiagEntry(1L, "call", "CallContact", "execute", "ok").line(),
        )
        assertEquals("No commands yet.", H().core.diagnosticsText())
    }

    @Test
    public fun lifecycleStates() {
        val h = H()
        h.core.restore(
            listOf(ChatMessage("hi", true)), listOf(
                DiagEntry(1L, "call aman@example.com 9876543210", "X", "execute", "ok: secret"),
                DiagEntry(2L, "draft", "Y", "execute", "failed: secret"),
                DiagEntry(3L, "chat", "Z", "chat", "mail aman@example.com or 98765 43210 " + "x".repeat(60)),
            ), "Restored.",
        )
        assertEquals("Restored.", h.core.status)
        h.core.restore(emptyList(), emptyList(), "")
        h.core.setStatus("Pack downloading")
        assertEquals("Pack downloading", h.core.status)
        h.core.beginListening(continuousMode = false)
        assertEquals(SessionState.Listening, h.core.state)
        h.core.beginListening(continuousMode = true)
        assertTrue(h.core.continuous)
        h.core.upgradeToContinuous()
        h.core.onTranscript("")
        h.core.stopListening()
        assertEquals(SessionState.Idle, h.core.state)
        h.core.onTranscript("   ")
        assertEquals(SessionState.Idle, h.core.state)
        // Awaiting slot: beginListening must not clobber the prompt state.
        h.core.onTranscript("call")
        assertTrue(h.core.awaitingInput())
        h.core.beginListening(continuousMode = true)
        assertTrue(h.core.state is SessionState.AwaitingSlot)
        // Non-fatal speech error while awaiting keeps the slot.
        h.core.onSpeechError("No match.", fatal = false)
        assertTrue(h.core.state is SessionState.AwaitingSlot)
        // Fatal error clears everything.
        h.core.onSpeechError("Mic denied.", fatal = true)
        assertTrue(h.core.state is SessionState.Error)
        assertFalse(h.core.continuous)
        // Non-fatal, not listening -> Error; non-fatal while continuous -> Listening.
        h.core.onSpeechError("Oops.", fatal = false)
        h.core.beginListening(continuousMode = true)
        h.core.onSpeechError("No match.", fatal = false)
        assertEquals(SessionState.Listening, h.core.state)
        // Listening ended variants.
        h.core.onListeningEnded("Loop died.")
        assertTrue(h.core.state is SessionState.Error)
        h.core.beginListening(continuousMode = true)
        h.core.onListeningEnded()
        assertEquals(SessionState.Idle, h.core.state)
        h.core.beginListening(continuousMode = false)
        h.core.onListeningEnded()
        assertEquals("Stopped listening.", h.core.status)
        // Awaiting slot + ended clears pending; speaking state untouched.
        h.core.onTranscript("call")
        h.core.onListeningEnded("gone")
        assertFalse(h.core.awaitingInput())
        val h2 = H()
        h2.spk.auto = false
        h2.core.reply("speaking now")
        assertEquals(SessionState.Speaking, h2.core.state)
        h2.core.onListeningEnded("ignored")
        assertEquals(SessionState.Speaking, h2.core.state)
        h2.spk.finish()
        val h3 = H()
        h3.core.onTranscript("tell me a joke")
        assertEquals(SessionState.Thinking, h3.core.state)
        h3.core.onListeningEnded()
        assertEquals(SessionState.Thinking, h3.core.state)
        h3.chatReply?.invoke("answer")
        assertTrue(h3.changes > 0)
    }

    @Test
    public fun draftSlotFlowAllBranches() {
        val h = H()
        h.core.beginListening(continuousMode = true)
        h.core.onTranscript("draft an email")
        h.core.onTranscript("Aman") // not an email -> re-prompt
        assertTrue(h.core.state is SessionState.AwaitingSlot)
        h.core.onTranscript("aman at gmail dot com")
        h.core.onTranscript("skip") // no subject
        h.core.onTranscript("hello body")
        assertEquals(1, h.exec.done.size)
        // Named recipient needs address prompt; skip body.
        val h2 = H()
        h2.core.onTranscript("draft an email to Sara")
        h2.core.onTranscript("sara@test.in")
        h2.core.onTranscript("meeting")
        h2.core.onTranscript("none")
        assertEquals(1, h2.exec.done.size)
        // Cancel mid-draft, and cancel with nothing pending.
        val h3 = H()
        h3.core.onTranscript("draft an email to aman@example.com")
        h3.core.onTranscript("cancel")
        assertEquals(0, h3.exec.done.size)
        h3.core.onTranscript("cancel that")
        // Stop mid-slot.
        val h4 = H()
        h4.core.onTranscript("call")
        h4.core.onTranscript("stop")
        assertFalse(h4.core.wantsListening())
    }

    @Test
    public fun callSmsRememberSlots() {
        val h = H()
        h.core.onTranscript("call")
        h.core.onTranscript("Aman")
        h.core.onTranscript("text Sara")
        h.core.onTranscript("hello Sara")
        h.core.onTranscript("remember")
        h.core.onTranscript("my keys are in the drawer")
        assertEquals(2, h.exec.done.size)
        assertEquals(1, h.mem.facts.size)
        val hSms = H()
        hSms.core.onTranscript("text")
        hSms.core.onTranscript("Sara")
        hSms.core.onTranscript("hello Sara")
        assertEquals(1, hSms.exec.done.size)
        val h2 = H()
        h2.core.onTranscript("send sms to Aman")
        h2.core.onTranscript("on my way")
        assertEquals(1, h2.exec.done.size)
    }

    @Test
    public fun confirmFlowAllVerbs() {
        val settings = SessionSettings(confirmBeforeActions = true)
        val commands = listOf(
            "open gmail", "draft an email to aman@example.com subject s body b",
            "call Aman", "text Aman saying hi", "open youtube.com",
        )
        for (cmd in commands) {
            val h = H(settings)
            h.core.onTranscript(cmd)
            assertTrue(cmd, h.core.state is SessionState.AwaitingConfirm)
            h.core.onTranscript("maybe later") // neither yes nor no -> re-prompt
            assertTrue(h.core.state is SessionState.AwaitingConfirm)
            h.core.onTranscript("yes")
            assertEquals(cmd, 1, h.exec.done.size)
        }
        // OpenApp verb via custom rule + decline path.
        val h = H(settings, listOf(CustomRule("open chat", "open_app", "whatsapp", "")))
        h.core.onTranscript("open chat")
        h.core.onTranscript("no")
        assertEquals(0, h.exec.done.size)
        val h2 = H(settings, listOf(CustomRule("open chat", "open_app", "whatsapp", "")))
        h2.core.onTranscript("open chat")
        h2.core.onTranscript("cancel")
        assertEquals(0, h2.exec.done.size)
        // Remember is never confirm-gated.
        val h3 = H(settings)
        h3.core.onTranscript("remember that tea is ready")
        assertEquals(1, h3.mem.facts.size)
    }

    @Test
    public fun customRulesAllKinds() {
        val rules = listOf(
            CustomRule("open mail", "open_app", "gmail", ""),
            CustomRule("open chat", "open_app", "app: whatsapp", ""),
            CustomRule("open mystery", "open_app", "unknownapp", ""),
            CustomRule("search", "open_url", "https://duckduckgo.com/?q={input}", ""),
            CustomRule("bad link", "open_url", "https://192.168.1.1/{input}", ""),
            CustomRule("greet", "speak", "hello there", ""),
            CustomRule("wave", "speak", "ignored", "waving back"),
            CustomRule("", "speak", "never", ""),
        )
        val h = H(rules = rules)
        h.core.onTranscript("open mail")
        h.core.onTranscript("open chat")
        h.core.onTranscript("open mystery")
        h.core.onTranscript("search cute cats")
        h.core.onTranscript("bad link now")
        h.core.onTranscript("greet")
        h.core.onTranscript("wave")
        // Generic catalog: even an unknown custom app name is attempted.
        assertEquals(4, h.exec.done.size)
        assertTrue(h.core.messages.any { it.text == "hello there" })
        assertTrue(h.core.messages.any { it.text == "waving back" })
        // Custom rules never swallow yes/no.
        val h2 = H(rules = listOf(CustomRule("yes", "speak", "custom yes", "")))
        h2.core.onTranscript("yes")
        assertTrue(h2.core.messages.none { it.text == "custom yes" })
    }

    @Test
    public fun memoryHelpChatAndNothingPending() {
        val h = H()
        h.core.onTranscript("help")
        h.core.onTranscript("what do you remember")
        h.core.onTranscript("remember that my keys are in the drawer")
        h.core.onTranscript("remember that my passport is in the safe")
        h.core.onTranscript("what do you remember about keys")
        h.core.onTranscript("forget keys")
        h.core.onTranscript("forget nothinghere")
        h.core.onTranscript("yes")
        h.core.onTranscript("no")
        // Stale chat reply after stop is dropped.
        h.core.onTranscript("tell me a joke")
        val stale = h.chatReply
        h.core.stopListening()
        stale?.invoke("late answer")
        assertTrue(h.core.messages.none { it.text == "late answer" })
        // Fresh chat reply lands.
        h.core.onTranscript("tell me a joke")
        h.chatReply?.invoke("fresh answer")
        assertTrue(h.core.messages.any { it.text == "fresh answer" })
    }

    @Test
    public fun executeResultsAndModelAction() {
        val h = H(results = arrayOf(
            ExecResult.Failure("No contacts permission.", needsContactsPermission = true),
            ExecResult.Failure("Plain failure."),
        ))
        h.core.onTranscript("call Aman")
        assertTrue(h.core.needsContactsPermission)
        h.core.onTranscript("call Sara")
        assertFalse(h.core.needsContactsPermission)
        // Executor throwing is caught.
        val h2 = H()
        h2.exec.throwNext = RuntimeException("boom")
        h2.core.onTranscript("open gmail")
        val h3 = H()
        h3.exec.throwNext = RuntimeException()
        h3.core.onTranscript("open gmail")
        // Model action: stale, unsafe, non-url, then valid + confirm.
        val h4 = H()
        val gen = h4.core.currentGeneration()
        assertFalse(h4.core.executeModelAction(Intent.OpenUrl("https://example.com"), gen + 9))
        assertFalse(h4.core.executeModelAction(Intent.OpenUrl("https://127.0.0.1"), gen))
        assertFalse(h4.core.executeModelAction(Intent.OpenGmail, gen))
        assertTrue(h4.core.executeModelAction(Intent.Help, gen))
        h4.core.onTranscript("maybe")
        h4.core.onTranscript("no")
        assertTrue(h4.core.executeModelAction(Intent.OpenUrl("https://example.com/x"), h4.core.currentGeneration()))
        h4.core.onTranscript("yes")
        assertEquals(1, h4.exec.done.size)
    }

    @Test
    public fun ambiguousContactChoice() {
        fun ambiguous(pending: Intent): ExecResult = ExecResult.Ambiguous(
            "Which Aman?",
            listOf(ContactOption("Aman Nizar", "1111111"), ContactOption("Aman Kumar", "2222222")),
            pending,
        )
        for (choice in listOf("first", "the second", "2", "one", "Aman Kumar", "third", "nobody")) {
            val h = H(results = arrayOf(ambiguous(Intent.CallContact("Aman"))))
            h.core.onTranscript("call Aman")
            h.core.onTranscript(choice)
            if (choice == "third" || choice == "nobody") {
                h.core.onTranscript("first")
            }
            assertTrue(choice, h.exec.done.isNotEmpty())
        }
        // SMS pending resolves with chosen number; other pending passes through.
        val h = H(results = arrayOf(ambiguous(Intent.SmsDraft("Aman", "hi"))))
        h.core.onTranscript("text Aman saying hi")
        h.core.onTranscript("second")
        assertEquals("2222222", (h.exec.done.last() as Intent.SmsDraft).who)
        val h2 = H(results = arrayOf(ambiguous(Intent.OpenGmail)))
        h2.core.onTranscript("open gmail")
        h2.core.onTranscript("1")
        assertEquals(Intent.OpenGmail, h2.exec.done.last())
    }

    @Test
    public fun speakingTogglesAndSettle() {
        // Speak off: reply settles without TTS; prompts silent too.
        val quiet = H(SessionSettings(speakReplies = false))
        quiet.core.onTranscript("call")
        assertTrue(quiet.spk.spoken.isEmpty())
        quiet.core.onTranscript("Aman")
        assertEquals(1, quiet.exec.done.size)
        // Continuous off + app-opening action does not upgrade.
        val h = H(SessionSettings(continuousListening = false))
        h.core.onTranscript("open gmail")
        assertFalse(h.core.continuous)
        // Manual reply with speak=false.
        h.core.reply("silent note", speak = false)
        // Failed reply settles to Error when not listening.
        val h2 = H(results = arrayOf(ExecResult.Failure("nope")))
        h2.core.onTranscript("call Aman")
        assertTrue(h2.core.state is SessionState.Error)
        // Trimming: many messages/diagnostics stay capped.
        val h3 = H()
        repeat(80) { h3.core.reply("note $it", speak = false) }
        assertTrue(h3.core.messages.size <= SessionCore.MAX_MESSAGES)
        repeat(60) { h3.core.onTranscript("help") }
        assertTrue(h3.core.diagnostics.size <= SessionCore.MAX_DIAG)
        assertTrue(h3.core.diagnosticsText().isNotBlank())
    }

    @Test
    public fun restartPolicyAll() {
        assertTrue(RestartPolicy.isFatal(RestartPolicy.ERROR_NETWORK))
        assertTrue(RestartPolicy.isFatal(RestartPolicy.ERROR_INSUFFICIENT_PERMISSIONS))
        assertTrue(RestartPolicy.isFatal(RestartPolicy.ERROR_LANGUAGE_NOT_SUPPORTED))
        assertTrue(RestartPolicy.isFatal(RestartPolicy.ERROR_LANGUAGE_UNAVAILABLE))
        assertFalse(RestartPolicy.isFatal(RestartPolicy.ERROR_NO_MATCH))
        assertEquals(-1L, RestartPolicy.delayMs(RestartPolicy.ERROR_NETWORK, 1))
        assertEquals(-1L, RestartPolicy.delayMs(RestartPolicy.ERROR_NO_MATCH, 8))
        assertEquals(900L, RestartPolicy.delayMs(RestartPolicy.ERROR_RECOGNIZER_BUSY, 1))
        assertEquals(5_000L, RestartPolicy.delayMs(RestartPolicy.ERROR_TOO_MANY_REQUESTS, 1))
        assertEquals(350L, RestartPolicy.delayMs(RestartPolicy.ERROR_NO_MATCH, 1))
        assertEquals(350L, RestartPolicy.delayMs(RestartPolicy.ERROR_SPEECH_TIMEOUT, 2))
        assertEquals(700L, RestartPolicy.delayMs(RestartPolicy.ERROR_AUDIO, 1))
        assertEquals(2_800L, RestartPolicy.delayMs(RestartPolicy.ERROR_SERVER, 7))
        assertEquals(700L, RestartPolicy.delayMs(RestartPolicy.ERROR_CLIENT, 0))
        assertEquals(1_400L, RestartPolicy.delayMs(RestartPolicy.ERROR_NETWORK_TIMEOUT, 2))
        assertEquals(2_100L, RestartPolicy.delayMs(RestartPolicy.ERROR_SERVER_DISCONNECTED, 3))
    }

    @Test
    public fun routerEdgeBranches() {
        assertTrue(IntentRouter.route("") is Intent.Chat)
        assertTrue(IntentRouter.route("   ") is Intent.Chat)
        assertEquals("open gmail", IntentRouter.normalize("  Please,  open   gmail. "))
        // Email slot edges.
        assertEquals(Intent.DraftEmail(), IntentRouter.parseEmailSlots(""))
        assertEquals("Aman", IntentRouter.parseEmailSlots("Aman").to)
        val aboutFirst = IntentRouter.parseEmailSlots("about the trip body see you")
        assertEquals("the trip", aboutFirst.subject)
        val lateTo = IntentRouter.parseEmailSlots("subject hi to aman@example.com")
        assertEquals("aman@example.com", lateTo.to)
        val subjectContent = IntentRouter.parseEmailSlots("to aman@example.com subject trip to Goa")
        assertEquals("trip to Goa", subjectContent.subject)
        val dup = IntentRouter.parseEmailSlots(
            "to aman@example.com subject one subject two body first body second",
        )
        assertEquals("one subject two", dup.subject)
        assertTrue(dup.body.startsWith("first"))
        assertEquals("Aman to Sara", IntentRouter.parseEmailSlots("Aman to Sara").to)
        assertEquals("", (IntentRouter.route("text") as Intent.SmsDraft).who)
        val headRecipient = IntentRouter.parseEmailSlots("Aman subject hello")
        assertEquals("Aman", headRecipient.to)
        val rejectedFirst = IntentRouter.parseEmailSlots("about lunch subject hello to aman@example.com")
        assertTrue(rejectedFirst.to.isNotBlank() || rejectedFirst.subject.isNotBlank())
        // Spoken email transforms.
        assertEquals("a_b-c@gmail.com", IntentRouter.spokenEmail("a underscore b hyphen c at gmail dot com"))
        assertEquals("a-b@gmail.com", IntentRouter.spokenEmail("a dash b at gmail dot com"))
        assertTrue(IntentRouter.isEmail("a@b.co"))
        assertFalse(IntentRouter.isEmail("not-an-email"))
        // Call / sms edges.
        assertEquals("", (IntentRouter.route("dial") as Intent.CallContact).who)
        assertEquals("", (IntentRouter.route("phone") as Intent.CallContact).who)
        val smsPhone = IntentRouter.route("text 9876543210") as Intent.SmsDraft
        assertEquals("9876543210", smsPhone.who)
        assertEquals("", smsPhone.body)
        val smsColon = IntentRouter.route("message Aman: hello") as Intent.SmsDraft
        assertEquals("hello", smsColon.body)
        // URL edges.
        assertTrue(IntentRouter.route("open example") !is Intent.OpenUrl)
        assertEquals(Intent.OpenApp("youtube"), IntentRouter.route("open youtube"))
        assertTrue(IntentRouter.route("open https://192.168.0.1") !is Intent.OpenUrl)
        // isSafeHttps branch sweep.
        listOf(
            "http://example.com", "https://nodot", "https://a..b.com",
            "https://exa mple.com", "https://-bad.com", "https://bad-.com",
            "https://a.-b.com", "https://a.b-.com", "https://.example.com",
            "https://example.c", "https://example.123", "https://host.lan",
            "https://host.corp", "https://host.home", "https://host.intranet",
            "https://0x7f000001", "https://user@example.com",
        ).forEach { assertFalse(it, IntentRouter.isSafeHttps(it)) }
        assertTrue(IntentRouter.isSafeHttps("https://sub.example.co.in/path?q=1#frag"))
        assertTrue(IntentRouter.isSafeHttps("https://example.com."))
        // Remember / recall / forget edges.
        assertEquals("", (IntentRouter.route("remember") as Intent.Remember).fact)
        assertEquals("", (IntentRouter.route("note this") as Intent.Remember).fact)
        assertTrue(
            IntentRouter.route("my very long favourite food item name is biryani") is Intent.Chat,
        )
        assertEquals("keys", (IntentRouter.route("do you remember keys") as Intent.Recall).query)
        assertEquals("keys", (IntentRouter.route("recall keys") as Intent.Recall).query)
        assertEquals("food", (IntentRouter.route("what's my food") as Intent.Recall).query)
        assertEquals("", (IntentRouter.route("show memories") as Intent.Recall).query)
        assertEquals("", (IntentRouter.route("my memories") as Intent.Recall).query)
        assertTrue(IntentRouter.route("forget it") is Intent.Cancel)
        // Who / number helpers.
        assertEquals("Aman", IntentRouter.cleanWho("to Aman."))
        assertTrue(IntentRouter.isPhoneNumber("+91 98765 43210"))
        assertFalse(IntentRouter.isPhoneNumber("Aman"))
        assertFalse(IntentRouter.isPhoneNumber("123"))
        assertEquals(
            "+919876543",
            IntentRouter.spokenNumber("plus nine one nine eight seven six five four three"),
        )
        assertEquals(null, IntentRouter.spokenNumber("one two three"))
        assertEquals(null, IntentRouter.spokenNumber("one two three four five six seven banana"))
        assertEquals(
            "0123456",
            IntentRouter.spokenNumber("oh one two three four five six"),
        )
    }

    @Test
    public fun defaultClockAndRules() {
        val core = SessionCore(
            executor = Exec(), memory = Mem(), speaker = Spk(),
            chat = ChatHandler { _, _ -> },
        )
        core.beginListening(continuousMode = false)
        core.onTranscript("open gmail")
        assertTrue(core.diagnosticsText().isNotBlank())
    }
}
