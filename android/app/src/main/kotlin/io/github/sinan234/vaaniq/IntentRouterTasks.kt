package io.github.sinan234.vaaniq

/**
 * Voice-agent task intents (P2 generic open, P3 task intents, P4 in-app
 * control commands). Deterministic only; unmatched text returns null and
 * falls through to email/call/sms/memory/chat routing.
 */
internal object IntentRouterTasks {

    internal fun parse(text: String): Intent? =
        accessibility(text) ?: whatsapp(text) ?: alarm(text) ?: timer(text)
            ?: directions(text) ?: flashlight(text) ?: volume(text)
            ?: webSearch(text) ?: share(text) ?: genericOpen(text)

    private fun accessibility(text: String): Intent? {
        val lower = text.lowercase()
        val tap = Regex("""^(?:tap|click|press)\s+(?:on\s+)?(?:the\s+)?(.+)$""").find(lower)
        val type = Regex("""^type\s+(.+)$""", RegexOption.IGNORE_CASE).find(text)
        val find = Regex("""^(?:find|look for)\s+(.+)$""", RegexOption.IGNORE_CASE).find(text)
        return when {
            lower in setOf("go back", "back") -> Intent.AccessibilityCommand("back")
            lower in setOf("go home", "home screen", "home") -> Intent.AccessibilityCommand("home")
            lower in setOf("recent apps", "recents", "show recents") ->
                Intent.AccessibilityCommand("recents")
            lower in setOf("scroll down", "scroll") -> Intent.AccessibilityCommand("scroll_down")
            lower == "scroll up" -> Intent.AccessibilityCommand("scroll_up")
            lower in setOf("read screen", "read the screen", "what's on screen", "whats on screen") ->
                Intent.AccessibilityCommand("read")
            tap != null -> Intent.AccessibilityCommand("tap", tap.groupValues[1].trim())
            type != null -> Intent.AccessibilityCommand("type", type.groupValues[1].trim())
            find != null -> Intent.AccessibilityCommand("find", find.groupValues[1].trim())
            else -> null
        }
    }

    private fun whatsapp(text: String): Intent? {
        val patterns = listOf(
            Regex(
                """^(?:send\s+)?(?:a\s+)?whatsapp(?:\s+message)?\s+(?:to\s+)?(.+?)(?:\s+saying\s+(.+))?$""",
                RegexOption.IGNORE_CASE,
            ),
            Regex(
                """^(?:message|text)\s+(.+?)\s+on\s+whatsapp(?:\s+saying\s+(.+))?$""",
                RegexOption.IGNORE_CASE,
            ),
        )
        for (pattern in patterns) {
            val match = pattern.find(text) ?: continue
            val who = IntentRouter.cleanWho(match.groupValues[1].trim())
            val body = match.groupValues.getOrElse(2) { "" }.trim()
            if (who.isNotBlank() && who.lowercase() != "whatsapp") {
                return Intent.WhatsAppDraft(who, body)
            }
        }
        return null
    }

    private fun alarm(text: String): Intent? {
        val match = Regex(
            """^(?:set\s+)?(?:an?\s+)?alarm\s+(?:for\s+)?(\d{1,2})(?::(\d{2}))?\s*(am|pm)?(?:\s+(?:called|labelled|labeled)\s+(.+))?$""",
            RegexOption.IGNORE_CASE,
        ).find(text) ?: return null
        var hour = match.groupValues[1].toInt()
        val minute = match.groupValues[2].toIntOrNull() ?: 0
        val meridiem = match.groupValues[3].lowercase()
        if (meridiem == "pm" && hour < 12) hour += 12
        if (meridiem == "am" && hour == 12) hour = 0
        if (hour > 23 || minute > 59) return null
        return Intent.SetAlarm(hour, minute, match.groupValues[4].trim())
    }

    private fun timer(text: String): Intent? {
        val match = Regex(
            """^(?:set\s+)?(?:a\s+)?timer\s+(?:for\s+)?(\d+)\s*(seconds?|minutes?|hours?)$""",
            RegexOption.IGNORE_CASE,
        ).find(text) ?: return null
        val amount = match.groupValues[1].toLongOrNull() ?: return null
        val unit = match.groupValues[2].lowercase()
        val seconds = when {
            unit.startsWith("hour") -> amount * 3600
            unit.startsWith("minute") -> amount * 60
            else -> amount
        }
        return if (seconds in 1..86400) Intent.SetTimer(seconds.toInt()) else null
    }

    private fun directions(text: String): Intent? {
        val match = Regex(
            """^(?:directions\s+to|navigate\s+to|take me\s+to|how do i get\s+to)\s+(.+)$""",
            RegexOption.IGNORE_CASE,
        ).find(text) ?: return null
        val query = match.groupValues[1].trim()
        return if (query.isBlank()) null else Intent.Directions(query)
    }

    private fun flashlight(text: String): Intent? = when (text.lowercase()) {
        "flashlight on", "turn on flashlight", "turn on the flashlight", "torch on",
        "turn on torch", "turn on the torch" -> Intent.Flashlight(true)
        "flashlight off", "turn off flashlight", "turn off the flashlight", "torch off",
        "turn off torch", "turn off the torch" -> Intent.Flashlight(false)
        else -> null
    }

    private fun volume(text: String): Intent? = when (text.lowercase()) {
        "volume up", "turn up volume", "turn the volume up", "louder" -> Intent.Volume("up")
        "volume down", "turn down volume", "turn the volume down", "quieter" -> Intent.Volume("down")
        "mute", "mute volume", "silence" -> Intent.Volume("mute")
        "unmute", "unmute volume" -> Intent.Volume("unmute")
        "max volume", "full volume", "volume max" -> Intent.Volume("max")
        else -> null
    }

    private fun webSearch(text: String): Intent? {
        val match = Regex(
            """^(?:search(?:\s+for)?|google|look up)\s+(.+)$""", RegexOption.IGNORE_CASE,
        ).find(text) ?: return null
        val query = match.groupValues[1].trim()
        return if (query.isBlank()) null else Intent.WebSearch(query)
    }

    private fun share(text: String): Intent? {
        val match = Regex("""^share\s+(.+)$""", RegexOption.IGNORE_CASE).find(text) ?: return null
        val body = match.groupValues[1].trim()
        return if (body.isBlank()) null else Intent.ShareText(body)
    }

    /** "open Instagram", "launch Spotify" — any app name, resolved later. */
    private fun genericOpen(text: String): Intent? {
        val match = Regex(
            """^(?:open|launch|start|show)\s+(?:my\s+|the\s+)?(.+?)(?:\s+app)?$""",
            RegexOption.IGNORE_CASE,
        ).find(text) ?: return null
        val app = match.groupValues[1].trim()
        val lower = app.lowercase()
        // Domains and known-site phrases stay with the URL router.
        if (app.contains(".") || lower.contains(" dot ") ||
            lower in setOf("website", "link", "memories", "commands", "history")
        ) return null
        if (app.isBlank() || app.split(" ").size > 4) return null
        return Intent.OpenApp(app)
    }
}
