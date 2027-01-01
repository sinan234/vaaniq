package io.github.sinan234.vaaniq

/**
 * Recognizer signal/query surface of [SessionRuntime], split into
 * same-package extensions so the runtime class itself stays focused on
 * session lifecycle. Call sites are unchanged (`runtime.onPartial(...)`).
 */
public fun SessionRuntime.onPartial(text: String) { publisher.setPartial(text) }

public fun SessionRuntime.onLevel(rms: Float) { publisher.setLevel(rms) }

public fun SessionRuntime.wantsListening(): Boolean = synchronized(lock) { core.wantsListening() }

public fun SessionRuntime.isSpeaking(): Boolean = synchronized(lock) { core.isSpeaking }
