package io.github.sinan234.vaaniq

/**
 * Non-email action intents for [IntentRouter] (call/text/open/memory) plus
 * spoken phone-number helpers. Split out of the router object so each
 * object stays small; behaviour is unchanged.
 */
internal object IntentRouterActions {
    private val DOMAIN_REGEX = Regex("""^(?:https://)?(?:www\.)?[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)+(?:/\S*)?$""")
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
    private val DIGIT_WORDS = mapOf(
        "zero" to "0", "oh" to "0", "one" to "1", "two" to "2", "three" to "3",
        "four" to "4", "five" to "5", "six" to "6", "seven" to "7", "eight" to "8",
        "nine" to "9", "plus" to "+",
    )

    internal fun callContact(text: String): Intent.CallContact? {
        val match = Regex(
            """^(?:call|ring|phone|dial)\s+(?:to\s+)?(.+)$""", RegexOption.IGNORE_CASE,
        ).find(text)
        return when {
            text.lowercase() in setOf("call", "dial", "phone") -> Intent.CallContact()
            match == null -> null
            else -> Intent.CallContact(cleanWho(match.groupValues[1]))
        }
    }

    internal fun smsDraft(text: String): Intent.SmsDraft? {
        val match = Regex(
            """^(?:send\s+)?(?:an?\s+)?(?:sms|text message|text|message)\s+(?:to\s+)?(.+)$""",
            RegexOption.IGNORE_CASE,
        ).find(text)
        return when {
            text.lowercase() in setOf("text", "sms", "message", "send sms", "send a text") -> Intent.SmsDraft()
            match == null -> null
            else -> smsDraftRest(match.groupValues[1].trim())
        }
    }

    private fun smsDraftRest(rest: String): Intent.SmsDraft {
        val saying = Regex("""^(.+?)\s+(?:saying|that says|message is|:)\s+(.+)$""", RegexOption.IGNORE_CASE)
            .find(rest)
        val parts = rest.split(" ", limit = 2)
        return when {
            saying != null -> Intent.SmsDraft(cleanWho(saying.groupValues[1]), saying.groupValues[2].trim())
            // "text Aman hello there" — first token is who, rest is body.
            parts.size == 2 && !isPhoneNumber(rest) -> Intent.SmsDraft(cleanWho(parts[0]), parts[1].trim())
            else -> Intent.SmsDraft(cleanWho(rest), "")
        }
    }

    internal fun openUrl(text: String): Intent.OpenUrl? {
        val match = Regex(
            """^(?:open|go to|visit|browse|launch)\s+(?:the\s+)?(?:website\s+)?(.+)$""",
            RegexOption.IGNORE_CASE,
        ).find(text)
        val known = match?.let { KNOWN_SITES[it.groupValues[1].trim().lowercase()] }
        val target = match?.groupValues?.get(1)?.trim()?.trim('.', ',')
            ?.replace(Regex("""\s+dot\s+""", RegexOption.IGNORE_CASE), ".")
            ?.replace(" ", "").orEmpty()
        val url = if (target.startsWith("https://")) target else "https://$target"
        return when {
            match == null -> null
            known != null -> Intent.OpenUrl(known)
            !DOMAIN_REGEX.matches(target) -> null
            else -> if (IntentRouterSafety.isSafeHttps(url)) Intent.OpenUrl(url) else null
        }
    }

    internal fun remember(text: String): Intent.Remember? {
        val match = Regex(
            """^(?:remember|note|save)(?:\s+that|\s+this)?\s*:?\s+(.+)$""", RegexOption.IGNORE_CASE,
        ).find(text)
        val mine = Regex("""^my\s+(.+?)\s+is\s+(.+)$""", RegexOption.IGNORE_CASE).find(text)
        return when {
            text.lowercase() in setOf("remember", "remember this", "note this") -> Intent.Remember()
            match != null -> Intent.Remember(match.groupValues[1].trim())
            mine != null && mine.groupValues[1].split(" ").size <= 4 ->
                Intent.Remember("My ${mine.groupValues[1].trim()} is ${mine.groupValues[2].trim()}")
            else -> null
        }
    }

    internal fun recall(text: String): Intent.Recall? {
        val match = Regex(
            """^(?:what do you remember about|do you remember|what did i tell you about|recall)\s+(.+)$""",
            RegexOption.IGNORE_CASE,
        ).find(text)
        val mine = Regex("""^what(?:'s| is)\s+my\s+(.+)$""", RegexOption.IGNORE_CASE).find(text)
        return when {
            match != null -> Intent.Recall(match.groupValues[1].trim().trim('?'))
            mine != null -> Intent.Recall(mine.groupValues[1].trim().trim('?'))
            text.lowercase() in setOf("what do you remember", "show memories", "my memories") -> Intent.Recall("")
            else -> null
        }
    }

    internal fun forget(text: String): Intent.Forget? {
        val match = Regex("""^forget\s+(?:about\s+)?(.+)$""", RegexOption.IGNORE_CASE).find(text)
        return if (match == null || text.lowercase().startsWith("forget it")) null else Intent.Forget(match.groupValues[1].trim())
    }

    internal fun cleanWho(value: String): String {
        val trimmed = value.trim().trim(',', '.', ';', '?')
            .replace(Regex("""^(?:to\s+)""", RegexOption.IGNORE_CASE), "")
        val number = spokenNumber(trimmed)
        return number ?: trimmed
    }

    internal fun isPhoneNumber(value: String): Boolean {
        val digits = value.filter { it.isDigit() }
        return digits.length >= 7 && value.all { it.isDigit() || it in "+-() " }
    }

    /** "nine eight seven six five" / "plus nine one ..." -> digits, else null. */
    internal fun spokenNumber(value: String): String? {
        val words = value.lowercase().split(" ").filter { it.isNotBlank() }
        if (words.size < 7 || words.any { it !in DIGIT_WORDS }) return null
        return words.joinToString("") { DIGIT_WORDS.getValue(it) }
    }
}
