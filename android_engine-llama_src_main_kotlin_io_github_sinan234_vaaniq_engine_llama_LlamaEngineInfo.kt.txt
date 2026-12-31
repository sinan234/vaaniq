package io.github.sinan234.vaaniq.engine.llama

/**
 * Phase 2: vendored pinned llama.cpp Android + own facade (plan §7.1, ADR-A3/A4).
 * CPU KleidiAI default, GPU opt-in per SoC, SHA-256 gate before load, no user GGUF v1.
 */
public object LlamaEngineInfo {
    public const val PHASE: String = "Phase 2 - not yet implemented"
}
