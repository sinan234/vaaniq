package io.github.sinan234.vaaniq.security

/**
 * Phase 1: Keystore AES-256-GCM, per-record DEKs, crypto-shredding forget (plan §10, §18.5).
 * No deprecated EncryptedFile/EncryptedSharedPreferences (ADR-A7).
 */
public object SecurityInfo {
    public const val PHASE: String = "Phase 1 - not yet implemented"
}
