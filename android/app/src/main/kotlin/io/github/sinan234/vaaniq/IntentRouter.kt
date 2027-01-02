package io.github.sinan234.vaaniq

/**
 * Deterministic intent router (Plan V2 P1). Pure Kotlin, no Android deps:
 * transcript -> typed intent + slots. The LLM never owns these actions;
 * anything unmatched falls through to [Intent.Chat].
 */
public sealed interface Intent {
    public fun describe(): String

    public data object OpenGmail : Intent {
        override fun describe(): String = "OpenGmail"
    }

    public data class DraftEmail(
        val to: String = "",
        val subject: String = "",
        val body: String = "",
        val subjectSet: Boolean = subject.isNotEmpty(),
        val bodySet: Boolean = body.isNotEmpty(),
    ) : Intent {
        override fun describe(): String =
            "DraftEmail(toSet=${to.isNotBlank()}, subjectSet=$subjectSet, bodySet=$bodySet)"
    }

    public data class CallContact(val who: String = "") : Intent {
        override fun describe(): String = "CallContact(whoSet=${who.isNotBlank()})"
    }

    public data class SmsDraft(val who: String = "", val body: String = "") : Intent {
        override fun describe(): String =
            "SmsDraft(whoSet=${who.isNotBlank()}, bodySet=${body.isNotBlank()})"
    }

    public data class OpenUrl(val url: String) : Intent {
        override fun describe(): String = "OpenUrl(host=${url.substringAfter("://").substringBefore("/")})"
    }

    /** Open any installed app by spoken name; package set once resolved. */
    public data class OpenApp(val app: String, val packageName: String = "") : Intent {
        override fun describe(): String = "OpenApp($app)"
    }

    public data class WhatsAppDraft(val who: String = "", val body: String = "") : Intent {
        override fun describe(): String = "WhatsAppDraft(whoSet=${who.isNotBlank()})"
    }

    public data class SetAlarm(val hour: Int, val minute: Int, val label: String = "") : Intent {
        override fun describe(): String = "SetAlarm($hour:$minute)"
    }

    public data class SetTimer(val seconds: Int, val label: String = "") : Intent {
        override fun describe(): String = "SetTimer(${seconds}s)"
    }

    public data class Directions(val query: String) : Intent {
        override fun describe(): String = "Directions(querySet=${query.isNotBlank()})"
    }

    public data class Flashlight(val on: Boolean) : Intent {
        override fun describe(): String = "Flashlight(on=$on)"
    }

    /** direction: up, down, mute, unmute, max. */
    public data class Volume(val direction: String) : Intent {
        override fun describe(): String = "Volume($direction)"
    }

    public data class WebSearch(val query: String) : Intent {
        override fun describe(): String = "WebSearch(chars=${query.length})"
    }

    public data class ShareText(val text: String) : Intent {
        override fun describe(): String = "ShareText(chars=${text.length})"
    }

    /** Deterministic in-app control; kind: tap/scroll_down/scroll_up/back/home/recents/type/read/find. */
    public data class AccessibilityCommand(val kind: String, val arg: String = "") : Intent {
        override fun describe(): String = "AccessibilityCommand($kind)"
    }

    public data object ListApps : Intent {
        override fun describe(): String = "ListApps"
    }

    public data class Remember(val fact: String = "") : Intent {
        override fun describe(): String = "Remember(factSet=${fact.isNotBlank()})"
    }

    public data class Recall(val query: String) : Intent {
        override fun describe(): String = "Recall(querySet=${query.isNotBlank()})"
    }

    public data class Forget(val query: String) : Intent {
        override fun describe(): String = "Forget(querySet=${query.isNotBlank()})"
    }

    public data class Custom(val rule: CustomRule) : Intent {
        override fun describe(): String = "Custom(trigger=${rule.trigger}, kind=${rule.kind})"
    }

    public data object Help : Intent {
        override fun describe(): String = "Help"
    }

    public data object StopListening : Intent {
        override fun describe(): String = "StopListening"
    }

    public data object Cancel : Intent {
        override fun describe(): String = "Cancel"
    }

    public data object Yes : Intent {
        override fun describe(): String = "Yes"
    }

    public data object No : Intent {
        override fun describe(): String = "No"
    }

    public data class Chat(val text: String) : Intent {
        override fun describe(): String = "Chat(chars=${text.length})"
    }
}

public object IntentRouter {
    private val LEADING_FILLER = Regex(
        """^(?:hey\s+vaaniq|vaaniq|please|can you|could you|will you|would you|kindly|just|okay|ok|now)[\s,]+""",
        RegexOption.IGNORE_CASE,
    )
    /** App names a custom "open_app" rule may target (executor maps to packages). */
    public val KNOWN_APPS: Set<String> = setOf(
        "gmail", "youtube", "whatsapp", "chrome", "maps", "google maps", "settings",
        "camera", "photos", "gallery", "telegram", "instagram", "spotify", "clock",
        "calendar", "files", "messages", "phone", "contacts", "calculator", "notes",
    )

    /** Strip fillers/punctuation STT adds; keep inner wording for slots. */
    public fun normalize(raw: String): String {
        var text = raw.trim().trim('.', '!', '?', ',', ';', ':').trim()
        text = text.replace(Regex("""\s+"""), " ")
        while (true) {
            val stripped = LEADING_FILLER.replaceFirst(text, "").trim()
            if (stripped == text) break
            text = stripped
        }
        text = Regex("""\s+please$""", RegexOption.IGNORE_CASE).replace(text, "")
        return text.trim().trim('.', '!', '?').trim()
    }

    public fun route(raw: String): Intent {
        val text = normalize(raw)
        val lower = text.lowercase()
        if (lower.isEmpty()) return Intent.Chat(raw)
        return when {
            lower in setOf("stop", "stop listening", "stop talking", "be quiet", "that's all", "thats all") ->
                Intent.StopListening
            lower in setOf("cancel", "cancel that", "never mind", "nevermind", "forget it", "leave it") ->
                Intent.Cancel
            lower in setOf("yes", "yeah", "yep", "yes please", "do it", "go ahead", "confirm", "ok do it") ->
                Intent.Yes
            lower in setOf("no", "nope", "no thanks", "don't", "dont", "not now") -> Intent.No
            lower in setOf(
                "help", "what can you do", "what all can you do", "show commands",
                "what can i say", "commands",
            ) -> Intent.Help
            isOpenGmail(lower) -> Intent.OpenGmail
            lower in setOf("list apps", "show apps", "what apps do i have", "my apps") ->
                Intent.ListApps
            else -> IntentRouterTasks.parse(text)
                ?: IntentRouterEmail.draftEmail(text)
                ?: IntentRouterActions.callContact(text)
                ?: IntentRouterActions.smsDraft(text)
                ?: IntentRouterActions.openUrl(text)
                ?: IntentRouterActions.remember(text)
                ?: IntentRouterActions.recall(text)
                ?: IntentRouterActions.forget(text)
                ?: Intent.Chat(text)
        }
    }

    private fun isOpenGmail(lower: String): Boolean {
        if (lower in setOf("gmail", "g mail", "open gmail app")) return true
        val match = Regex(
            """^(?:open|launch|start|show|check|go to)\s+(?:my\s+|the\s+)?(gmail|g mail|mail|email|inbox)(?:\s+app)?$""",
        ).matchEntire(lower)
        return match != null
    }

    public fun parseEmailSlots(rest: String): Intent.DraftEmail = IntentRouterEmail.parseEmailSlots(rest)

    /** "aman at gmail dot com", "aman dot nizar underscore mp at gmail dot com". */
    public fun spokenEmail(value: String): String = IntentRouterEmail.spokenEmail(value)

    public fun isEmail(value: String): Boolean = IntentRouterEmail.isEmail(value)

    /**
     * https to a public DNS name only; IP literals, localhost, and local
     * suffixes are blocked (see [IntentRouterSafety.isSafeHttps]).
     */
    public fun isSafeHttps(url: String): Boolean = IntentRouterSafety.isSafeHttps(url)

    public fun cleanWho(value: String): String = IntentRouterActions.cleanWho(value)

    public fun isPhoneNumber(value: String): Boolean = IntentRouterActions.isPhoneNumber(value)

    /** "nine eight seven six five" / "plus nine one ..." -> digits, else null. */
    public fun spokenNumber(value: String): String? = IntentRouterActions.spokenNumber(value)
}
