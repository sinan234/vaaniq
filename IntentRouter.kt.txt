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

    /** Open a named installed app (custom rules); never hardwired to Gmail. */
    public data class OpenApp(val app: String) : Intent {
        override fun describe(): String = "OpenApp($app)"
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
    private val EMAIL_REGEX = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
    private val DOMAIN_REGEX = Regex("""^(?:https://)?(?:www\.)?[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)+(?:/\S*)?$""")
    private val LEADING_FILLER = Regex(
        """^(?:hey\s+vaaniq|vaaniq|please|can you|could you|will you|would you|kindly|just|okay|ok|now)[\s,]+""",
        RegexOption.IGNORE_CASE,
    )
    private val KNOWN_SITES = mapOf(
        "youtube" to "https://www.youtube.com",
        "google" to "https://www.google.com",
        "github" to "https://github.com",
        "gmail" to "https://mail.google.com",
        "whatsapp web" to "https://web.whatsapp.com",
        "duckduckgo" to "https://duckduckgo.com",
        "wikipedia" to "https://en.wikipedia.org",
        "amazon" to "https://www.amazon.in",
        "flipkart" to "https://www.flipkart.com",
    )
    /** App names a custom "open_app" rule may target (executor maps to packages). */
    public val KNOWN_APPS: Set<String> = setOf(
        "gmail", "youtube", "whatsapp", "chrome", "maps", "google maps", "settings",
        "camera", "photos", "gallery", "telegram", "instagram", "spotify", "clock",
        "calendar", "files", "messages", "phone", "contacts", "calculator", "notes",
    )
    private val DIGIT_WORDS = mapOf(
        "zero" to "0", "oh" to "0", "one" to "1", "two" to "2", "three" to "3",
        "four" to "4", "five" to "5", "six" to "6", "seven" to "7", "eight" to "8",
        "nine" to "9", "plus" to "+",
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
            else -> draftEmail(text)
                ?: callContact(text)
                ?: smsDraft(text)
                ?: openUrl(text)
                ?: remember(text)
                ?: recall(text)
                ?: forget(text)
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

    private fun draftEmail(text: String): Intent.DraftEmail? {
        val verb = Regex(
            """^(?:draft|write|compose|create|make|send|prepare)\s+(?:a\s+|an\s+|the\s+)?(?:email|mail)\b\s*(.*)$""",
            RegexOption.IGNORE_CASE,
        ).find(text)
            ?: Regex("""^(?:draft|email|mail)\s+(.+)$""", RegexOption.IGNORE_CASE).find(text)
            ?: return null
        val rest = verb.groupValues[1].trim()
        return parseEmailSlots(rest)
    }

    /**
     * Slots in any spoken order: to X, subject Y, body/saying Z, about Y.
     * Keywords are accepted statefully, not greedily: each slot fills once,
     * "to" only counts before subject/body start, "about" only while the
     * subject is unset and no body has started, and once the body starts
     * it is terminal — words like "to"/"about"/"say" inside the body or
     * subject are content, never new slot markers that truncate the value.
     */
    public fun parseEmailSlots(rest: String): Intent.DraftEmail {
        if (rest.isBlank()) return Intent.DraftEmail()
        val keyword = Regex(
            """\b(to|subject|body|message|saying|about|with subject|titled)\b\s*:?\s*""",
            RegexOption.IGNORE_CASE,
        )
        val hits = keyword.findAll(rest).toList()
        if (hits.isEmpty()) {
            // "draft email aman@example.com" or "email Aman"
            return Intent.DraftEmail(to = cleanRecipient(rest))
        }
        var to = ""
        var subject = ""
        var body = ""
        var subjectSet = false
        var bodySet = false
        // Text before first keyword is the recipient ("email Aman subject hi").
        val head = rest.substring(0, hits.first().range.first).trim()
        if (head.isNotEmpty()) to = cleanRecipient(head)
        // Decide which hits are real markers before slicing values.
        val accepted = mutableListOf<MatchResult>()
        var toPending = to.isNotEmpty()
        hits.forEachIndexed { index, hit ->
            val kind = hit.groupValues[1].lowercase()
            val isBodyMarker = kind in setOf("body", "message", "saying")
            val isSubjectMarker = kind in setOf("subject", "with subject", "titled", "about")
            // Segment after this hit, for judging a late "to": after a
            // subject, "to" is a marker only if what follows is an email
            // ("subject hi to aman@x.com"), not subject content ("trip to Goa").
            val segmentEnd = hits.getOrNull(index + 1)?.range?.first ?: rest.length
            val segment = rest.substring(hit.range.last + 1, segmentEnd).trim()
            val accept = when {
                bodySet -> false // body is terminal; later keywords are content
                kind == "to" -> !toPending &&
                    (!subjectSet || isEmail(spokenEmail(segment)))
                kind == "about" -> !subjectSet && (toPending || index == 0)
                isSubjectMarker -> !subjectSet
                else -> true // body marker (keyword regex admits no other kinds)
            }
            if (accept) {
                accepted.add(hit)
                when {
                    kind == "to" -> toPending = true
                    isBodyMarker -> bodySet = true
                    isSubjectMarker -> subjectSet = true
                }
            }
        }
        if (accepted.isEmpty()) return Intent.DraftEmail(to = cleanRecipient(rest))
        subjectSet = false
        bodySet = false
        accepted.forEachIndexed { index, hit ->
            val start = hit.range.last + 1
            val end = accepted.getOrNull(index + 1)?.range?.first ?: rest.length
            val value = rest.substring(start, end).trim().trim(',', '.', ';')
            when (hit.groupValues[1].lowercase()) {
                "to" -> if (to.isEmpty()) to = cleanRecipient(value)
                "subject", "with subject", "titled", "about" -> {
                    if (!subjectSet) { subject = value; subjectSet = true }
                }
                else -> if (!bodySet) { body = value; bodySet = true }
            }
        }
        return Intent.DraftEmail(to, subject, body, subjectSet, bodySet)
    }

    /** "aman at gmail dot com", "aman dot nizar underscore mp at gmail dot com". */
    public fun spokenEmail(value: String): String {
        var candidate = value.trim().lowercase()
            .replace(Regex("""\s+at\s+"""), "@")
            .replace(Regex("""\s+dot\s+"""), ".")
            .replace(Regex("""\s+underscore\s+"""), "_")
            .replace(Regex("""\s+(?:hyphen|dash)\s+"""), "-")
            .replace(Regex("""\s*@\s*"""), "@")
            .replace(Regex("""\s*\.\s*"""), ".")
            .replace(" ", "")
        candidate = candidate.trim('.', ',', ';')
        return candidate
    }

    public fun isEmail(value: String): Boolean = EMAIL_REGEX.matches(value.trim())

    private fun cleanRecipient(value: String): String {
        val trimmed = value.trim().trim(',', '.', ';')
            .replace(Regex("""^(?:to\s+)""", RegexOption.IGNORE_CASE), "")
        val asEmail = spokenEmail(trimmed)
        return if (isEmail(asEmail) || asEmail.contains("@")) asEmail else trimmed
    }

    private fun callContact(text: String): Intent.CallContact? {
        if (text.lowercase() in setOf("call", "dial", "phone")) return Intent.CallContact()
        val match = Regex(
            """^(?:call|ring|phone|dial)\s+(?:to\s+)?(.+)$""", RegexOption.IGNORE_CASE,
        ).find(text) ?: return null
        return Intent.CallContact(cleanWho(match.groupValues[1]))
    }

    private fun smsDraft(text: String): Intent.SmsDraft? {
        if (text.lowercase() in setOf("text", "sms", "message", "send sms", "send a text")) {
            return Intent.SmsDraft()
        }
        val match = Regex(
            """^(?:send\s+)?(?:an?\s+)?(?:sms|text message|text|message)\s+(?:to\s+)?(.+)$""",
            RegexOption.IGNORE_CASE,
        ).find(text) ?: return null
        val rest = match.groupValues[1].trim()
        val saying = Regex("""^(.+?)\s+(?:saying|that says|message is|:)\s+(.+)$""", RegexOption.IGNORE_CASE)
            .find(rest)
        if (saying != null) {
            return Intent.SmsDraft(cleanWho(saying.groupValues[1]), saying.groupValues[2].trim())
        }
        val parts = rest.split(" ", limit = 2)
        return if (parts.size == 2 && !isPhoneNumber(rest)) {
            // "text Aman hello there" — first token is who, rest is body.
            Intent.SmsDraft(cleanWho(parts[0]), parts[1].trim())
        } else {
            Intent.SmsDraft(cleanWho(rest), "")
        }
    }

    private fun openUrl(text: String): Intent.OpenUrl? {
        val match = Regex(
            """^(?:open|go to|visit|browse|launch)\s+(?:the\s+)?(?:website\s+)?(.+)$""",
            RegexOption.IGNORE_CASE,
        ).find(text) ?: return null
        var target = match.groupValues[1].trim().trim('.', ',')
            .replace(Regex("""\s+dot\s+""", RegexOption.IGNORE_CASE), ".")
            .replace(" ", "")
        KNOWN_SITES[match.groupValues[1].trim().lowercase()]?.let { return Intent.OpenUrl(it) }
        if (!DOMAIN_REGEX.matches(target)) return null
        if (!target.startsWith("https://")) target = "https://$target"
        return if (isSafeHttps(target)) Intent.OpenUrl(target) else null
    }

    /**
     * https to a public DNS name only. IP literals (private, loopback,
     * link-local/metadata, or public), localhost, and local suffixes
     * (.local/.internal/.home/.lan/.corp) are blocked: a voice/model/custom
     * link must never reach the LAN or a cloud metadata endpoint.
     */
    public fun isSafeHttps(url: String): Boolean {
        val lower = url.lowercase()
        if (!lower.startsWith("https://")) return false
        val host = lower.removePrefix("https://")
            .substringBefore("/").substringBefore("?").substringBefore("#")
            .removeSuffix(".")
        if (!host.contains(".") || host.contains("@") || host.contains("..")) return false
        if (!host.all { it.isLetterOrDigit() || it in ".-" }) return false
        if (host.startsWith(".") || host.startsWith("-") || host.contains(".-") || host.contains("-.")) {
            return false
        }
        val labels = host.split(".")
        if (labels.any { it.isEmpty() }) return false
        // Any all-numeric/hex label set is an IP literal in some encoding.
        if (labels.all { label -> label.all { it.isDigit() } || label.startsWith("0x") }) return false
        val tld = labels.last()
        if (tld.length < 2 || !tld.all { it.isLetter() }) return false
        if (host == "localhost" || tld in setOf("local", "internal", "home", "lan", "corp", "intranet")) {
            return false
        }
        return true
    }

    private fun remember(text: String): Intent.Remember? {
        if (text.lowercase() in setOf("remember", "remember this", "note this")) return Intent.Remember()
        val match = Regex(
            """^(?:remember|note|save)(?:\s+that|\s+this)?\s*:?\s+(.+)$""", RegexOption.IGNORE_CASE,
        ).find(text)
        if (match != null) return Intent.Remember(match.groupValues[1].trim())
        val mine = Regex("""^my\s+(.+?)\s+is\s+(.+)$""", RegexOption.IGNORE_CASE).find(text)
        if (mine != null && mine.groupValues[1].split(" ").size <= 4) {
            return Intent.Remember("My ${mine.groupValues[1].trim()} is ${mine.groupValues[2].trim()}")
        }
        return null
    }

    private fun recall(text: String): Intent.Recall? {
        val match = Regex(
            """^(?:what do you remember about|do you remember|what did i tell you about|recall)\s+(.+)$""",
            RegexOption.IGNORE_CASE,
        ).find(text)
        if (match != null) return Intent.Recall(match.groupValues[1].trim().trim('?'))
        val mine = Regex("""^what(?:'s| is)\s+my\s+(.+)$""", RegexOption.IGNORE_CASE).find(text)
        if (mine != null) return Intent.Recall(mine.groupValues[1].trim().trim('?'))
        if (text.lowercase() in setOf("what do you remember", "show memories", "my memories")) {
            return Intent.Recall("")
        }
        return null
    }

    private fun forget(text: String): Intent.Forget? {
        val match = Regex("""^forget\s+(?:about\s+)?(.+)$""", RegexOption.IGNORE_CASE).find(text)
            ?: return null
        if (text.lowercase().startsWith("forget it")) return null
        return Intent.Forget(match.groupValues[1].trim())
    }

    public fun cleanWho(value: String): String {
        val trimmed = value.trim().trim(',', '.', ';', '?')
            .replace(Regex("""^(?:to\s+)""", RegexOption.IGNORE_CASE), "")
        val number = spokenNumber(trimmed)
        return number ?: trimmed
    }

    public fun isPhoneNumber(value: String): Boolean {
        val digits = value.filter { it.isDigit() }
        return digits.length >= 7 && value.all { it.isDigit() || it in "+-() " }
    }

    /** "nine eight seven six five" / "plus nine one ..." -> digits, else null. */
    public fun spokenNumber(value: String): String? {
        val words = value.lowercase().split(" ").filter { it.isNotBlank() }
        if (words.size < 7 || words.any { it !in DIGIT_WORDS }) return null
        return words.joinToString("") { DIGIT_WORDS.getValue(it) }
    }
}
