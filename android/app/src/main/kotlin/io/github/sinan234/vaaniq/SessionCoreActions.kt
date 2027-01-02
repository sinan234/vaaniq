package io.github.sinan234.vaaniq

/**
 * Action execution for [SessionCoreState]: confirmation prompts, slot
 * prompts, executor dispatch (with the synchronous continuous-listening
 * upgrade), custom-rule matching, and model-proposed actions.
 */
internal class SessionCoreActions(
    private val session: SessionCoreState,
    private val journal: SessionCoreJournal,
    private val output: SessionCoreOutput,
) {

    internal fun awaitSlot(slot: Slot, prompt: String, sourceText: String, intent: Intent) {
        session.pendingSlot = slot
        session.state = SessionState.AwaitingSlot(slot, prompt)
        session.status = prompt
        journal.diag(sourceText, intent.describe(), "awaiting $slot", "prompt shown")
        session.mutableMessages.add(ChatMessage(prompt, mine = false)); journal.trimMessages()
        output.speakOnly(prompt)
        session.notifyChange()
    }

    internal fun maybeConfirm(sourceText: String, intent: Intent) {
        session.pendingSlot = null
        if (session.settings.confirmBeforeActions && intent !is Intent.Remember) {
            session.pendingConfirm = intent
            val prompt = "Shall I ${actionVerb(intent)}? Say yes or no."
            session.state = SessionState.AwaitingConfirm(intent.describe(), prompt)
            session.status = prompt
            journal.diag(sourceText, intent.describe(), "confirm", "awaiting yes/no")
            session.mutableMessages.add(ChatMessage(prompt, mine = false)); journal.trimMessages()
            output.speakOnly(prompt)
            session.notifyChange()
        } else {
            execute(sourceText, intent)
        }
    }

    @Suppress("TooGenericExceptionCaught") // executor/model/OEM failures must never crash the session
    internal fun execute(sourceText: String, intent: Intent) {
        session.state = SessionState.Routing
        // Acknowledge first, in her voice, before the screen changes.
        output.speakOnly(SpeechPhrases.ack(intent))
        val result = try {
            session.executor.execute(intent)
        } catch (e: RuntimeException) {
            ExecResult.Failure("That didn't work on this phone. ${e.message ?: ""}".trim())
        }
        when (result) {
            is ExecResult.Success -> {
                session.needsContactsPermission = false
                // Continuous upgrade happens HERE, synchronously, before the
                // mic loop decides whether to run another round.
                if (session.settings.continuousListening && intent.opensAnotherApp()) {
                    session.continuous = true
                }
                journal.diag(sourceText, intent.describe(), "execute", "ok: ${result.message}")
                // MINIMAL: ack already spoken; NORMAL/CHATTY also confirm result.
                output.reply(
                    if (session.settings.verbosity == Verbosity.CHATTY &&
                        !result.transient
                    ) {
                        result.message + " What next?"
                    } else {
                        result.message
                    },
                    speak = session.settings.verbosity != Verbosity.MINIMAL,
                    transient = result.transient,
                )
            }
            is ExecResult.Failure -> {
                session.needsContactsPermission = result.needsContactsPermission
                journal.diag(sourceText, intent.describe(), "execute", "failed: ${result.message}")
                output.reply(result.message, failed = true)
            }
            is ExecResult.Ambiguous -> {
                session.ambiguousOptions = result.options
                session.ambiguousPending = result.pending
                session.pendingSlot = Slot.CONTACT_CHOICE
                session.state = SessionState.AwaitingSlot(Slot.CONTACT_CHOICE, result.prompt)
                session.status = result.prompt
                journal.diag(sourceText, intent.describe(), "execute", "ambiguous: ${result.options.size}")
                session.mutableMessages.add(ChatMessage(result.prompt, mine = false)); journal.trimMessages()
                output.speakOnly(result.prompt)
                session.notifyChange()
            }
        }
    }

    /** See [SessionCore.executeModelAction] for the safety contract. */
    internal fun executeModelAction(intent: Intent, generation: Long): Boolean {
        val prompt = if (generation == session.generation) modelPrompt(intent) else null
        if (prompt != null) {
            session.pendingConfirm = intent
            session.pendingSlot = null
            session.state = SessionState.AwaitingConfirm(intent.describe(), prompt)
            session.status = prompt
            journal.diag("(model)", intent.describe(), "confirm", "awaiting yes/no")
            session.mutableMessages.add(ChatMessage(prompt, mine = false)); journal.trimMessages()
            output.speakOnly(prompt)
            session.notifyChange()
        }
        return prompt != null
    }

    /** Confirmation prompt for an allowed model action; null = blocked. */
    private fun modelPrompt(intent: Intent): String? = when {
        intent is Intent.OpenUrl && IntentRouter.isSafeHttps(intent.url) ->
            "The model suggests opening " +
                "${intent.url.removePrefix("https://").substringBefore("/")}. Say yes or no."
        intent is Intent.Help -> "Shall I ${actionVerb(intent)}? Say yes or no."
        else -> null
    }

    internal fun doRemember(sourceText: String, fact: String) {
        session.pendingSlot = null
        session.memory.remember(fact)
        journal.diag(sourceText, "Remember", "remember", "saved")
        output.reply("Remembered: $fact")
    }

    /** Matched rule plus the spoken remainder after the trigger ({input}). */
    internal fun matchCustom(text: String): Pair<CustomRule, String>? {
        val normalized = IntentRouter.normalize(text)
        val lower = normalized.lowercase()
        val rule = session.customRules().firstOrNull { candidate ->
            val trigger = candidate.trigger.trim().lowercase()
            trigger.isNotEmpty() && (lower == trigger || lower.startsWith("$trigger "))
        } ?: return null
        val input = normalized.drop(rule.trigger.trim().length).trim()
        return rule to input
    }

    internal fun actionVerb(intent: Intent): String = when (intent) {
        is Intent.OpenGmail -> "open Gmail"
        is Intent.DraftEmail -> "open a draft to ${intent.to}"
        is Intent.CallContact -> "call ${intent.who}"
        is Intent.SmsDraft -> "text ${intent.who}"
        is Intent.OpenUrl -> "open ${intent.url.removePrefix("https://").substringBefore("/")}"
        is Intent.OpenApp -> "open ${intent.app}"
        is Intent.WhatsAppDraft -> "WhatsApp ${intent.who}"
        is Intent.SetAlarm -> "set that alarm"
        is Intent.SetTimer -> "set that timer"
        is Intent.Directions -> "open directions to ${intent.query}"
        is Intent.Flashlight -> "turn the flashlight ${if (intent.on) "on" else "off"}"
        is Intent.Volume -> "change the volume"
        is Intent.WebSearch -> "search for ${intent.query}"
        is Intent.ShareText -> "share that"
        is Intent.AccessibilityCommand -> SpeechPhrases.ack(intent).removeSuffix(".").lowercase()
        is Intent.ListApps -> "list your apps"
        else -> "do that"
    }

    private fun Intent.opensAnotherApp(): Boolean =
        this is Intent.OpenGmail || this is Intent.DraftEmail ||
            this is Intent.CallContact || this is Intent.SmsDraft || this is Intent.OpenUrl ||
            this is Intent.OpenApp || this is Intent.WhatsAppDraft ||
            this is Intent.Directions || this is Intent.WebSearch ||
            this is Intent.ShareText || this is Intent.AccessibilityCommand
}
