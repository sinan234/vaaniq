package io.github.sinan234.vaaniq

/** How much Vaaniq says around an action (voice-agent plan P1). */
public enum class Verbosity { CHATTY, NORMAL, MINIMAL }

/** One installed TTS voice, mirrored pure for JVM tests. */
public data class VoiceInfo(
    val name: String,
    val localeTag: String,
    val quality: Int,
    val networkRequired: Boolean,
)

/**
 * Female-voice selection. Android exposes no gender flag, so: user pick
 * wins, then a voice whose name says female (Google naming), then known
 * female voice ids, then best offline English voice (caller raises pitch).
 */
public object VoiceSelection {
    private val KNOWN_FEMALE = setOf(
        "en-in-x-ene-local", "en-in-x-enc-local", "en-us-x-sfg-local",
        "en-us-x-iob-local", "en-gb-x-rjs-local", "en-gb-x-gba-local",
    )

    public fun pick(voices: List<VoiceInfo>, preferredName: String, language: String): VoiceInfo? {
        val english = voices.filter {
            it.localeTag.startsWith("en", ignoreCase = true) && !it.networkRequired
        }
        if (english.isEmpty()) return null
        english.firstOrNull { it.name == preferredName }?.let { return it }
        val lang = language.lowercase()
        val ranked = english.sortedWith(
            compareByDescending<VoiceInfo> { it.localeTag.lowercase() == lang }
                .thenByDescending { it.quality },
        )
        return ranked.firstOrNull { it.name.lowercase().contains("female") }
            ?: ranked.firstOrNull { it.name.lowercase() in KNOWN_FEMALE }
            ?: ranked.first()
    }

    public fun isFemaleNamed(voice: VoiceInfo): Boolean =
        voice.name.lowercase().contains("female") || voice.name.lowercase() in KNOWN_FEMALE
}

/** Spoken acknowledgement before acting, so she is never silent (P1). */
public object SpeechPhrases {
    public fun ack(intent: Intent): String = when (intent) {
        is Intent.OpenGmail -> "Opening Gmail."
        is Intent.OpenApp -> "Opening ${intent.app}."
        is Intent.DraftEmail -> "Drafting that email."
        is Intent.CallContact -> "Calling ${intent.who}."
        is Intent.SmsDraft -> "Drafting a message to ${intent.who}."
        is Intent.WhatsAppDraft -> "Opening WhatsApp for ${intent.who}."
        is Intent.OpenUrl -> "Opening that link."
        is Intent.SetAlarm -> "Setting your alarm."
        is Intent.SetTimer -> "Setting a timer."
        is Intent.Directions -> "Getting directions to ${intent.query}."
        is Intent.Flashlight -> if (intent.on) "Flashlight on." else "Flashlight off."
        is Intent.Volume -> "Adjusting the volume."
        is Intent.WebSearch -> "Searching for ${intent.query}."
        is Intent.ShareText -> "Sharing that."
        is Intent.AccessibilityCommand -> ackAccessibility(intent)
        is Intent.ListApps -> "Here are your apps."
        else -> "Okay."
    }

    private fun ackAccessibility(intent: Intent.AccessibilityCommand): String = when (intent.kind) {
        "tap" -> "Tapping ${intent.arg}."
        "scroll_down" -> "Scrolling down."
        "scroll_up" -> "Scrolling up."
        "back" -> "Going back."
        "home" -> "Going home."
        "recents" -> "Showing recent apps."
        "type" -> "Typing that."
        "read" -> "Reading the screen."
        "find" -> "Looking for ${intent.arg}."
        else -> "Okay."
    }

    /** True when the transcript is Vaaniq hearing her own TTS (echo guard). */
    public fun isEcho(transcript: String, justSpoken: String): Boolean {
        val heard = AppMatcher.normalizeName(transcript)
        val spoken = AppMatcher.normalizeName(justSpoken)
        if (heard.isEmpty() || spoken.isEmpty()) return false
        if (heard == "stop" || heard == "cancel") return false
        return spoken.contains(heard) || heard.contains(spoken)
    }
}
