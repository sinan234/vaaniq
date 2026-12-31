package io.github.sinan234.vaaniq.core

/**
 * Startup version handshake, fail-closed (plan §18.6): bindings/core/schema/catalogue
 * must agree before any command is parsed. UniFFI-generated bindings land here in Phase 0/1.
 */
public object CoreHandshake {
    public const val EXPECTED_SCHEMA_VERSION: Int = 1
}
