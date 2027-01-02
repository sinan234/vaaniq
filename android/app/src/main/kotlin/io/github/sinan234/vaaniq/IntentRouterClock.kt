package io.github.sinan234.vaaniq

/**
 * Alarm/timer task intents, split from [IntentRouterTasks] so each
 * router object stays focused. Deterministic only; unmatched or
 * out-of-range text returns null and falls through to chat routing.
 */
internal object IntentRouterClock {

    internal fun alarm(text: String): Intent? {
        val match = Regex(
            """^(?:set\s+)?(?:an?\s+)?alarm\s+(?:for\s+)?(\d{1,2})(?::(\d{2}))?\s*(am|pm)?(?:\s+(?:called|labelled|labeled)\s+(.+))?$""",
            RegexOption.IGNORE_CASE,
        ).find(text)
        return match?.let {
            var hour = it.groupValues[1].toInt()
            val minute = it.groupValues[2].toIntOrNull() ?: 0
            val meridiem = it.groupValues[3].lowercase()
            if (meridiem == "pm" && hour < 12) hour += 12
            if (meridiem == "am" && hour == 12) hour = 0
            if (hour > 23 || minute > 59) null else Intent.SetAlarm(hour, minute, it.groupValues[4].trim())
        }
    }

    internal fun timer(text: String): Intent? {
        val match = Regex(
            """^(?:set\s+)?(?:a\s+)?timer\s+(?:for\s+)?(\d+)\s*(seconds?|minutes?|hours?)$""",
            RegexOption.IGNORE_CASE,
        ).find(text)
        return match?.let {
            // An unparseable (overflowing) amount becomes 0, out of range below.
            val amount = it.groupValues[1].toLongOrNull() ?: 0
            val unit = it.groupValues[2].lowercase()
            val seconds = when {
                unit.startsWith("hour") -> amount * 3600
                unit.startsWith("minute") -> amount * 60
                else -> amount
            }
            if (seconds in 1..86400) Intent.SetTimer(seconds.toInt()) else null
        }
    }
}
