package io.github.sinan234.vaaniq

import android.accessibilityservice.AccessibilityService
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Deterministic in-app control (P4). Acts only when the user consented in
 * Vaaniq Settings AND allowlisted the foreground app; deny-list surfaces
 * (banking/OTP/settings) are refused by [AccessibilityPolicy]. Screen
 * text is spoken back on request only — never stored, logged, or sent.
 * Read-only screen traversal lives in [AccessibilityScreen].
 */
public class VaaniqAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    public fun perform(command: Intent.AccessibilityCommand, data: VaaniqData): ExecResult =
        if (command.kind in NAV_KINDS) navigate(command, data) else control(command, data)

    /** Global navigation needs consent only; no app content is read. */
    private fun navigate(command: Intent.AccessibilityCommand, data: VaaniqData): ExecResult {
        val action = when (command.kind) {
            "back" -> GLOBAL_ACTION_BACK
            "home" -> GLOBAL_ACTION_HOME
            else -> GLOBAL_ACTION_RECENTS
        }
        return when {
            !AccessibilityPolicy.canNavigate(data.accessibilityConsent) ->
                ExecResult.Failure(CONSENT_MESSAGE)
            performGlobalAction(action) -> ExecResult.Success("Done. I'm still listening.")
            else -> ExecResult.Failure("That didn't work on this screen.")
        }
    }

    /** In-app commands need consent plus an allowlisted foreground app. */
    private fun control(command: Intent.AccessibilityCommand, data: VaaniqData): ExecResult {
        val root = rootInActiveWindow
        val pkg = root?.packageName?.toString().orEmpty()
        return when {
            root == null -> ExecResult.Failure("I can't see this screen. It may be protected.")
            !AccessibilityPolicy.canControl(pkg, data.accessibilityConsent, data.accessibilityAllowlist()) ->
                ExecResult.Failure(
                    "Cross-app control is off for this app. Allow it in Vaaniq Settings first.",
                )
            else -> when (command.kind) {
                "tap" -> tap(root, command.arg)
                "type" -> type(root, command.arg)
                "read" -> ExecResult.Success(AccessibilityScreen.read(root), transient = true)
                "find" -> AccessibilityScreen.find(root, command.arg)
                "scroll_down", "scroll_up" -> scroll(root, command.kind)
                else -> ExecResult.Failure("I can't do that inside apps yet.")
            }
        }
    }

    private fun scroll(root: AccessibilityNodeInfo, kind: String): ExecResult {
        val scrollable = AccessibilityScreen.nodes(root).firstOrNull { it.isScrollable }
        val action = if (kind == "scroll_down") {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        } else {
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        }
        val done = scrollable?.performAction(action) == true
        return if (done) {
            ExecResult.Success("Done. I'm still listening.")
        } else {
            ExecResult.Failure("There's nothing to scroll here.")
        }
    }

    private fun tap(root: AccessibilityNodeInfo, target: String): ExecResult {
        val wanted = AppMatcher.normalizeName(target)
        val matches = AccessibilityScreen.nodes(root).filter {
            val text = AppMatcher.normalizeName(AccessibilityScreen.label(it))
            text.isNotEmpty() && (text == wanted || text.contains(wanted))
        }
        val exact = matches.filter { AppMatcher.normalizeName(AccessibilityScreen.label(it)) == wanted }
        val candidates = exact.ifEmpty { matches }
        // Only an unambiguous candidate is clicked; the rest just report.
        var node: AccessibilityNodeInfo? = candidates.singleOrNull()
        while (node != null && !node.isClickable) node = node.parent
        val clicked = node?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        return when {
            matches.isEmpty() -> ExecResult.Failure("I couldn't find $target on this screen.")
            candidates.size > 1 -> ExecResult.Failure(
                "I found ${candidates.size} things called $target. " +
                    "Say tap, then the full name.",
            )
            clicked -> ExecResult.Success("Tapped $target. I'm still listening.")
            else -> ExecResult.Failure("I found $target but couldn't tap it.")
        }
    }

    private fun type(root: AccessibilityNodeInfo, text: String): ExecResult {
        val field = AccessibilityScreen.nodes(root).firstOrNull { it.isEditable && it.isFocused && !it.isPassword }
            ?: AccessibilityScreen.nodes(root).firstOrNull { it.isEditable && !it.isPassword }
            ?: return ExecResult.Failure("There's no text field I can type into here.")
        val args = Bundle().apply {
            putCharSequence(
                AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                listOf(field.text?.toString().orEmpty(), text)
                    .filter { it.isNotBlank() }.joinToString(" "),
            )
        }
        val done = field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        return if (done) {
            ExecResult.Success("Typed. I'm still listening.")
        } else {
            ExecResult.Failure("I couldn't type into that field.")
        }
    }

    public companion object {
        private val NAV_KINDS = setOf("back", "home", "recents")
        public const val CONSENT_MESSAGE: String =
            "Cross-app control is off. Turn it on in Vaaniq Settings, then enable Vaaniq in Android Accessibility settings."

        @Volatile
        public var instance: VaaniqAccessibilityService? = null
            private set
    }
}
