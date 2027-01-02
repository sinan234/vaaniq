package io.github.sinan234.vaaniq

/**
 * Transcript routing for [SessionCoreState]: fresh intents, confirmation
 * answers, and slot-filling dialogue (email/SMS/contact choice).
 */
internal class SessionCoreRouter(
    private val session: SessionCoreState,
    private val journal: SessionCoreJournal,
    private val output: SessionCoreOutput,
    private val actions: SessionCoreActions,
) {

    internal fun handleIntent(text: String, routed: Intent) {
        if (!handleCustom(text, routed)) {
            handleRouted(text, routed)
        }
    }

    /** User custom rules win over generic routing; true when one matched. */
    private fun handleCustom(text: String, routed: Intent): Boolean {
        val customMatch = actions.matchCustom(text)
        return if (customMatch != null && routed !is Intent.Yes && routed !is Intent.No) {
            val (custom, input) = customMatch
            journal.diag(text, "Custom(${custom.trigger})", custom.kind, "matched")
            when (custom.kind) {
                // The rule's own value names the app; never hardwire Gmail.
                "open_app" -> {
                    val app = custom.value.trim().lowercase()
                        .removePrefix("app:").trim()
                    if (app == "gmail") actions.maybeConfirm(text, Intent.OpenGmail)
                    else actions.maybeConfirm(text, Intent.OpenApp(app))
                }
                "open_url" -> {
                    // "search cats" -> ...?q=cats (URL-encoded remainder).
                    val encoded = java.net.URLEncoder.encode(input, "UTF-8")
                        .replace("+", "%20")
                    val url = custom.value.replace("{input}", encoded)
                    if (IntentRouter.isSafeHttps(url)) actions.maybeConfirm(text, Intent.OpenUrl(url))
                    else output.reply("That custom link isn't a safe https link, so I blocked it.")
                }
                else -> output.reply(custom.reply.ifBlank { custom.value })
            }
            true
        } else false
    }

    private fun handleRouted(text: String, routed: Intent) {
        when (routed) {
            is Intent.OpenGmail -> actions.maybeConfirm(text, routed)
            is Intent.DraftEmail -> { session.pendingDraft = routed; continueDraft(text) }
            is Intent.CallContact ->
                if (routed.who.isBlank()) actions.awaitSlot(Slot.CALL_WHO, "Who should I call?", text, routed)
                else actions.maybeConfirm(text, routed)
            is Intent.SmsDraft -> { session.pendingSms = routed; continueSms(text) }
            is Intent.OpenUrl -> actions.maybeConfirm(text, routed)
            is Intent.OpenApp -> actions.maybeConfirm(text, routed)
            is Intent.ListApps -> actions.maybeConfirm(text, routed)
            is Intent.WhatsAppDraft -> actions.maybeConfirm(text, routed)
            is Intent.SetAlarm -> actions.maybeConfirm(text, routed)
            is Intent.SetTimer -> actions.maybeConfirm(text, routed)
            is Intent.Directions -> actions.maybeConfirm(text, routed)
            is Intent.Flashlight -> actions.maybeConfirm(text, routed)
            is Intent.Volume -> actions.maybeConfirm(text, routed)
            is Intent.WebSearch -> actions.maybeConfirm(text, routed)
            is Intent.ShareText -> actions.maybeConfirm(text, routed)
            is Intent.AccessibilityCommand ->
                if (AccessibilityPolicy.needsConfirmation(routed)) {
                    session.pendingConfirm = routed
                    val prompt = "Tap ${routed.arg}? Say yes or no."
                    session.state = SessionState.AwaitingConfirm(routed.describe(), prompt)
                    session.status = prompt
                    journal.diag(text, routed.describe(), "confirm", "awaiting yes/no")
                    session.mutableMessages.add(ChatMessage(prompt, mine = false))
                    journal.trimMessages()
                    output.speakOnly(prompt)
                    session.notifyChange()
                } else {
                    actions.maybeConfirm(text, routed)
                }
            is Intent.Remember ->
                if (routed.fact.isBlank()) {
                    actions.awaitSlot(Slot.REMEMBER_FACT, "What should I remember?", text, routed)
                } else actions.doRemember(text, routed.fact)
            is Intent.Recall -> {
                val found = if (routed.query.isBlank()) session.memory.allMemories() else session.memory.recall(routed.query)
                journal.diag(text, routed.describe(), "recall", "${found.size} found")
                output.reply(
                    if (found.isEmpty()) "I don't have that in memory yet."
                    else found.joinToString(". "),
                )
            }
            is Intent.Forget -> {
                val removed = session.memory.forget(routed.query)
                journal.diag(text, routed.describe(), "forget", "$removed removed")
                output.reply(
                    if (removed == 0) "I had nothing matching that."
                    else "Forgot $removed ${if (removed == 1) "memory" else "memories"}.",
                )
            }
            is Intent.Help -> {
                journal.diag(text, routed.describe(), "help", "spoken")
                output.reply(
                    "I can open any app and keep listening, draft emails, call, text or " +
                        "WhatsApp people, set alarms and timers, give directions, and remember " +
                        "things. Try: open Instagram, then draft an email, or call Aman.",
                )
            }
            is Intent.Yes, is Intent.No, is Intent.Cancel -> {
                journal.diag(text, routed.describe(), "none", "nothing pending")
                output.reply("Nothing is waiting for a yes or no. Tell me what to do.")
            }
            is Intent.StopListening -> Unit // handled earlier
            is Intent.Custom -> Unit // handled via matchCustom
            is Intent.Chat -> {
                journal.diag(text, routed.describe(), "chat", "model")
                session.state = SessionState.Thinking
                session.status = "Thinking on-device…"
                session.notifyChange()
                val turn = session.generation
                session.chat.request(routed.text) { answer ->
                    if (turn == session.generation) output.reply(answer)
                }
            }
        }
    }

    internal fun handleConfirm(text: String, routed: Intent) {
        val pending = session.pendingConfirm
        if (pending == null) { handleIntent(text, routed); return }
        when (routed) {
            is Intent.Yes -> {
                session.pendingConfirm = null
                journal.diag(text, "Yes", pending.describe(), "confirmed")
                actions.execute(text, pending)
            }
            is Intent.No, is Intent.Cancel -> {
                session.pendingConfirm = null
                journal.diag(text, routed.describe(), pending.describe(), "declined")
                output.reply("Okay, I won't do that.")
            }
            else -> {
                val prompt = "Say yes to ${actions.actionVerb(pending)}, or no to cancel."
                session.state = SessionState.AwaitingConfirm(pending.describe(), prompt)
                session.status = prompt
                journal.diag(text, routed.describe(), pending.describe(), "awaiting yes/no")
                output.speakOnly(prompt)
            }
        }
    }

    internal fun handleSlot(text: String) {
        val slot = session.pendingSlot ?: return
        val lower = IntentRouter.normalize(text).lowercase()
        val skip = lower in setOf("skip", "no", "none", "no subject", "no body", "leave blank", "empty")
        when (slot) {
            Slot.EMAIL_TO -> {
                val draft = session.pendingDraft ?: Intent.DraftEmail()
                val candidate = IntentRouter.spokenEmail(IntentRouter.normalize(text))
                if (IntentRouter.isEmail(candidate)) {
                    session.pendingDraft = draft.copy(to = candidate)
                    journal.diag(text, "Slot(EMAIL_TO)", "DraftEmail", "recipient set")
                    continueDraft(text)
                } else {
                    val prompt = "I need an email address, like aman at gmail dot com. " +
                        "What's ${IntentRouter.normalize(text)}'s email? Say cancel to stop."
                    session.state = SessionState.AwaitingSlot(Slot.EMAIL_TO, prompt)
                    session.status = prompt
                    journal.diag(text, "Slot(EMAIL_TO)", "DraftEmail", "not an email")
                    output.speakOnly(prompt)
                }
            }
            Slot.EMAIL_SUBJECT -> {
                val draft = session.pendingDraft ?: Intent.DraftEmail()
                session.pendingDraft = draft.copy(
                    subject = if (skip) "" else IntentRouter.normalize(text), subjectSet = true,
                )
                journal.diag(text, "Slot(EMAIL_SUBJECT)", "DraftEmail", "subject set")
                continueDraft(text)
            }
            Slot.EMAIL_BODY -> {
                val draft = session.pendingDraft ?: Intent.DraftEmail()
                session.pendingDraft = draft.copy(
                    body = if (skip) "" else IntentRouter.normalize(text), bodySet = true,
                )
                journal.diag(text, "Slot(EMAIL_BODY)", "DraftEmail", "body set")
                continueDraft(text)
            }
            Slot.CALL_WHO -> {
                journal.diag(text, "Slot(CALL_WHO)", "CallContact", "who set")
                actions.maybeConfirm(text, Intent.CallContact(IntentRouter.cleanWho(IntentRouter.normalize(text))))
            }
            Slot.SMS_WHO -> {
                val sms = session.pendingSms ?: Intent.SmsDraft()
                session.pendingSms = sms.copy(who = IntentRouter.cleanWho(IntentRouter.normalize(text)))
                journal.diag(text, "Slot(SMS_WHO)", "SmsDraft", "who set")
                continueSms(text)
            }
            Slot.SMS_BODY -> {
                val sms = session.pendingSms ?: Intent.SmsDraft()
                session.pendingSms = sms.copy(body = if (skip) "" else IntentRouter.normalize(text))
                journal.diag(text, "Slot(SMS_BODY)", "SmsDraft", "body set")
                continueSms(text)
            }
            Slot.REMEMBER_FACT -> {
                journal.diag(text, "Slot(REMEMBER_FACT)", "Remember", "fact set")
                actions.doRemember(text, IntentRouter.normalize(text))
            }
            Slot.CONTACT_CHOICE -> handleContactChoice(text, lower)
        }
    }

    internal fun handleContactChoice(text: String, lower: String) {
        val pending = session.ambiguousPending
        if (pending == null) { output.reply("That choice expired. Ask me again."); return }
        val choice = lower.removePrefix("the ").trim()
        val ordinal = when {
            choice.startsWith("first") || choice == "1" || choice.startsWith("one") -> 0
            choice.startsWith("second") || choice == "2" || choice.startsWith("two") -> 1
            choice.startsWith("third") || choice == "3" || choice.startsWith("three") -> 2
            else -> session.ambiguousOptions.indexOfFirst {
                it.name.lowercase().contains(lower) || lower.contains(it.name.lowercase())
            }
        }
        val chosen = session.ambiguousOptions.getOrNull(ordinal)
        if (chosen == null) {
            val prompt = "Which one? " + session.ambiguousOptions.joinToString(", ") { it.name } + ". Say the name."
            session.state = SessionState.AwaitingSlot(Slot.CONTACT_CHOICE, prompt)
            session.status = prompt
            journal.diag(text, "Slot(CONTACT_CHOICE)", pending.describe(), "no match")
            output.speakOnly(prompt)
            return
        }
        session.ambiguousPending = null
        session.ambiguousOptions = emptyList()
        val resolved = when (pending) {
            is Intent.CallContact -> Intent.CallContact(chosen.number)
            is Intent.SmsDraft -> pending.copy(who = chosen.number)
            is Intent.WhatsAppDraft -> pending.copy(who = chosen.number)
            is Intent.OpenApp -> pending.copy(app = chosen.name, packageName = chosen.number)
            else -> pending
        }
        if (pending is Intent.OpenApp) {
            session.onAppChoice?.invoke(pending.app, chosen.number)
        }
        journal.diag(text, "Slot(CONTACT_CHOICE)", resolved.describe(), "choice made")
        actions.execute(text, resolved)
    }

    internal fun continueDraft(sourceText: String) {
        val draft = session.pendingDraft ?: return
        when {
            draft.to.isBlank() ->
                actions.awaitSlot(Slot.EMAIL_TO, "Who should I email? Say the email address.", sourceText, draft)
            !IntentRouter.isEmail(draft.to) -> {
                val prompt = "I need ${draft.to}'s email address, like aman at gmail dot com."
                actions.awaitSlot(Slot.EMAIL_TO, prompt, sourceText, draft)
            }
            !draft.subjectSet ->
                actions.awaitSlot(Slot.EMAIL_SUBJECT, "What's the subject? Say skip for none.", sourceText, draft)
            !draft.bodySet ->
                actions.awaitSlot(Slot.EMAIL_BODY, "What should the email say? Say skip for none.", sourceText, draft)
            else -> {
                session.pendingDraft = null
                actions.maybeConfirm(sourceText, draft)
            }
        }
    }

    internal fun continueSms(sourceText: String) {
        val sms = session.pendingSms ?: return
        when {
            sms.who.isBlank() -> actions.awaitSlot(Slot.SMS_WHO, "Who should I text?", sourceText, sms)
            sms.body.isBlank() ->
                actions.awaitSlot(Slot.SMS_BODY, "What should the message say?", sourceText, sms)
            else -> {
                session.pendingSms = null
                actions.maybeConfirm(sourceText, sms)
            }
        }
    }
}
