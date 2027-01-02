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

    public fun perform(command: Intent.AccessibilityCommand, data: VaaniqData): ExecResult {
        if (command.kind in NAV_KINDS) {
            if (!AccessibilityPolicy.canNavigate(data.accessibilityConsent)) {
                return ExecResult.Failure(CONSENT_MESSAGE)
            }
            val action = when (command.kind) {
                "back" -> GLOBAL_ACTION_BACK
                "home" -> GLOBAL_ACTION_HOME
                else -> GLOBAL_ACTION_RECENTS
            }
            return if (performGlobalAction(action)) {
                ExecResult.Success("Done. I'm still listening.")
            } else {
                ExecResult.Failure("That didn't work on this screen.")
            }
        }
        val root = rootInActiveWindow
            ?: return ExecResult.Failure("I can't see this screen. It may be protected.")
        val pkg = root.packageName?.toString().orEmpty()
        if (!AccessibilityPolicy.canControl(pkg, data.accessibilityConsent, data.accessibilityAllowlist())) {
            return ExecResult.Failure(
                "Cross-app control is off for this app. Allow it in Vaaniq Settings first.",
            )
        }
        val result = when (command.kind) {
            "tap" -> tap(root, command.arg)
            "type" -> type(root, command.arg)
            "read" -> ExecResult.Success(readScreen(root), transient = true)
            "find" -> find(root, command.arg)
            "scroll_down", "scroll_up" -> scroll(root, command.kind)
            else -> ExecResult.Failure("I can't do that inside apps yet.")
        }
        return result
    }

    private fun scroll(root: AccessibilityNodeInfo, kind: String): ExecResult {
        val scrollable = nodes(root).firstOrNull { it.isScrollable }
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

    private fun nodes(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val out = mutableListOf<AccessibilityNodeInfo>()
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(root)
        while (stack.isNotEmpty() && out.size < MAX_NODES) {
            val node = stack.removeFirst()
            out.add(node)
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { stack.add(it) }
            }
        }
        return out
    }

    private fun label(node: AccessibilityNodeInfo): String =
        (node.text?.toString() ?: node.contentDescription?.toString() ?: "").trim()

    private fun tap(root: AccessibilityNodeInfo, target: String): ExecResult {
        val wanted = AppMatcher.normalizeName(target)
        val matches = nodes(root).filter {
            val text = AppMatcher.normalizeName(label(it))
            text.isNotEmpty() && (text == wanted || text.contains(wanted))
        }
        if (matches.isEmpty()) {
            return ExecResult.Failure("I couldn't find $target on this screen.")
        }
        val exact = matches.filter { AppMatcher.normalizeName(label(it)) == wanted }
        val candidates = exact.ifEmpty { matches }
        if (candidates.size > 1) {
            return ExecResult.Failure(
                "I found ${candidates.size} things called $target. " +
                    "Say tap, then the full name.",
            )
        }
        val chosen = candidates.first()
        var node: AccessibilityNodeInfo? = chosen
        while (node != null && !node.isClickable) node = node.parent
        val clicked = node?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        return if (clicked) {
            ExecResult.Success("Tapped $target. I'm still listening.")
        } else {
            ExecResult.Failure("I found $target but couldn't tap it.")
        }
    }

    private fun type(root: AccessibilityNodeInfo, text: String): ExecResult {
        val field = nodes(root).firstOrNull { it.isEditable && it.isFocused && !it.isPassword }
            ?: nodes(root).firstOrNull { it.isEditable && !it.isPassword }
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

    private fun readScreen(root: AccessibilityNodeInfo): String {
        val texts = nodes(root).map { label(it) }.filter { it.length > 1 }.distinct().take(20)
        return if (texts.isEmpty()) {
            "I can't read anything on this screen."
        } else {
            texts.joinToString(". ").take(900)
        }
    }

    private fun find(root: AccessibilityNodeInfo, target: String): ExecResult {
        val wanted = AppMatcher.normalizeName(target)
        val found = nodes(root).any {
            AppMatcher.normalizeName(label(it)).contains(wanted)
        }
        return if (found) {
            ExecResult.Success("Yes, $target is on this screen.")
        } else {
            ExecResult.Failure("I couldn't find $target on this screen.")
        }
    }

    public companion object {
        private const val MAX_NODES = 400
        private val NAV_KINDS = setOf("back", "home", "recents")
        public const val CONSENT_MESSAGE: String =
            "Cross-app control is off. Turn it on in Vaaniq Settings, then enable Vaaniq in Android Accessibility settings."

        @Volatile
        public var instance: VaaniqAccessibilityService? = null
            private set
    }
}
