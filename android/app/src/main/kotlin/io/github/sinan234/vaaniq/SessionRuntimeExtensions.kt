package io.github.sinan234.vaaniq

/**
 * Recognizer signal/query surface and voice picker of [SessionRuntime],
 * split into same-package extensions so the runtime class itself stays
 * focused on session lifecycle. Call sites are unchanged
 * (`runtime.onPartial(...)`, `runtime.cycleVoice()`).
 */
public fun SessionRuntime.onPartial(text: String) { publisher.setPartial(text) }

public fun SessionRuntime.onLevel(rms: Float) { publisher.setLevel(rms) }

public fun SessionRuntime.wantsListening(): Boolean = synchronized(lock) { core.wantsListening() }

public fun SessionRuntime.isSpeaking(): Boolean = synchronized(lock) { core.isSpeaking }

/** Cycle to the next installed English voice and preview it (P1 picker). */
public fun SessionRuntime.cycleVoice(): String {
    val all = tts.englishVoices()
    val female = all.filter { VoiceSelection.isFemaleNamed(it) }
    val voices = female.ifEmpty { all }
    if (voices.isEmpty()) return "No offline English voice found on this phone."
    val current = voices.indexOfFirst { it.name == data.voiceName }
    val next = voices[(current + 1) % voices.size]
    data.voiceName = next.name
    tts.speak("Hi, I'm Vaaniq.", data.language, next.name) {}
    return "Voice: ${next.name}"
}
