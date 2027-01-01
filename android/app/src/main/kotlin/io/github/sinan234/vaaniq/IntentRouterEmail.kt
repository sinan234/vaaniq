package io.github.sinan234.vaaniq

/**
 * Email drafting slots for [IntentRouter]: spoken addresses and the
 * stateful to/subject/body marker parsing. Split out of the router object
 * so each object stays small; behaviour is unchanged.
 */
internal object IntentRouterEmail {
    private val EMAIL_REGEX = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")

    internal fun draftEmail(text: String): Intent.DraftEmail? {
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
    internal fun parseEmailSlots(rest: String): Intent.DraftEmail {
        val keyword = Regex(
            """\b(to|subject|body|message|saying|about|with subject|titled)\b\s*:?\s*""",
            RegexOption.IGNORE_CASE,
        )
        val hits = if (rest.isBlank()) emptyList() else keyword.findAll(rest).toList()
        return when {
            rest.isBlank() -> Intent.DraftEmail()
            // "draft email aman@example.com" or "email Aman"
            hits.isEmpty() -> Intent.DraftEmail(to = cleanRecipient(rest))
            else -> parseEmailSlotsWithHits(rest, hits)
        }
    }

    private fun parseEmailSlotsWithHits(rest: String, hits: List<MatchResult>): Intent.DraftEmail {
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
        return if (accepted.isEmpty()) {
            Intent.DraftEmail(to = cleanRecipient(rest))
        } else {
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
            Intent.DraftEmail(to, subject, body, subjectSet, bodySet)
        }
    }

    /** "aman at gmail dot com", "aman dot nizar underscore mp at gmail dot com". */
    internal fun spokenEmail(value: String): String {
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

    internal fun isEmail(value: String): Boolean = EMAIL_REGEX.matches(value.trim())

    private fun cleanRecipient(value: String): String {
        val trimmed = value.trim().trim(',', '.', ';')
            .replace(Regex("""^(?:to\s+)""", RegexOption.IGNORE_CASE), "")
        val asEmail = spokenEmail(trimmed)
        return if (isEmail(asEmail) || asEmail.contains("@")) asEmail else trimmed
    }
}
