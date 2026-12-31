package io.github.sinan234.vaaniq.engine.api

import kotlinx.coroutines.flow.Flow

/** Publishable engine contracts (plan §11). Implementations: speech + llama modules. */
public interface SpeechToText {
    /** True only when on-device recognition for [languageTag] is provable on this device. */
    public suspend fun isOfflineAvailable(languageTag: String): Boolean
    public fun listen(languageTag: String): Flow<Transcript>
}

public data class Transcript(public val text: String, public val isFinal: Boolean)

public interface TextToSpeech {
    /** Private content only to voices with isNetworkConnectionRequired == false (plan §18.1). */
    public suspend fun speak(text: String, languageTag: String, privateContent: Boolean): Unit
    public fun stop(): Unit
}

public interface LlmEngine {
    public fun generate(prompt: String): Flow<String>
    public fun cancel(): Unit
}
