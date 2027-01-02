package io.github.sinan234.vaaniq

/**
 * Cross-app control guardrails (P4): off unless the user consented and
 * allowlisted the app; banking/OTP/password/settings surfaces are always
 * refused, even if allowlisted. Deterministic commands only.
 */
public object AccessibilityPolicy {
    private val DENY_PACKAGES = setOf(
        "com.android.settings", "com.google.android.packageinstaller",
        "com.android.packageinstaller", "com.google.android.permissioncontroller",
    )
    private val DENY_HINTS = listOf(
        "bank", "paytm", "phonepe", "gpay", "googlepay", "wallet", "upi",
        "password", "authenticator", "otp", "1password", "bitwarden", "lastpass",
    )

    public fun canControl(
        packageName: String,
        consentGiven: Boolean,
        allowlist: Set<String>,
    ): Boolean {
        if (!consentGiven || packageName.isBlank()) return false
        val pkg = packageName.lowercase()
        if (pkg in DENY_PACKAGES) return false
        if (DENY_HINTS.any { pkg.contains(it) }) return false
        return packageName in allowlist
    }

    /** Global navigation is allowed with consent alone (no app content read). */
    public fun canNavigate(consentGiven: Boolean): Boolean = consentGiven

    public fun needsConfirmation(command: Intent.AccessibilityCommand): Boolean =
        command.kind == "tap" && command.arg.lowercase().split(" ").any {
            it in setOf("send", "pay", "delete", "call", "confirm", "buy", "purchase")
        }
}
