package io.github.sinan234.vaaniq

import android.view.accessibility.AccessibilityNodeInfo

/**
 * Read-only view of the foreground screen for [VaaniqAccessibilityService]:
 * bounded node traversal, node labels, and speak-back/find queries.
 * Screen text is returned to the caller only — never stored or logged.
 */
internal object AccessibilityScreen {
    private const val MAX_NODES = 400

    internal fun nodes(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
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

    internal fun label(node: AccessibilityNodeInfo): String =
        (node.text?.toString() ?: node.contentDescription?.toString() ?: "").trim()

    internal fun read(root: AccessibilityNodeInfo): String {
        val texts = nodes(root).map { label(it) }.filter { it.length > 1 }.distinct().take(20)
        return if (texts.isEmpty()) {
            "I can't read anything on this screen."
        } else {
            texts.joinToString(". ").take(900)
        }
    }

    internal fun find(root: AccessibilityNodeInfo, target: String): ExecResult {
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
}
