package io.github.sinan234.vaaniq

/** URL safety gate for [IntentRouter]; see [isSafeHttps]. */
internal object IntentRouterSafety {
    /**
     * https to a public DNS name only. IP literals (private, loopback,
     * link-local/metadata, or public), localhost, and local suffixes
     * (.local/.internal/.home/.lan/.corp) are blocked: a voice/model/custom
     * link must never reach the LAN or a cloud metadata endpoint.
     *
     * Every check is evaluated and conjoined — the same set of conditions
     * as a sequence of early returns, with no check weakened or dropped.
     */
    internal fun isSafeHttps(url: String): Boolean {
        val lower = url.lowercase()
        val host = lower.removePrefix("https://")
            .substringBefore("/").substringBefore("?").substringBefore("#")
            .removeSuffix(".")
        val labels = host.split(".")
        val tld = labels.last()
        val schemeOk = lower.startsWith("https://")
        val hostShapeOk = host.contains(".") && !host.contains("@") && !host.contains("..")
        val hostCharsOk = host.all { it.isLetterOrDigit() || it in ".-" }
        val hostStartOk = !host.startsWith(".") && !host.startsWith("-")
        val labelEdgesOk = !host.contains(".-") && !host.contains("-.")
        val labelsOk = labels.none { it.isEmpty() }
        // Any all-numeric/hex label set is an IP literal in some encoding.
        val notIpLiteral = !labels.all { label -> label.all { it.isDigit() } || label.startsWith("0x") }
        val tldOk = tld.length >= 2 && tld.all { it.isLetter() }
        val notLocal = host != "localhost" && tld !in setOf("local", "internal", "home", "lan", "corp", "intranet")
        val hostOk = schemeOk && hostShapeOk && hostCharsOk
        val labelsAndTldOk = hostStartOk && labelEdgesOk && labelsOk
        val publicNameOk = notIpLiteral && tldOk && notLocal
        return hostOk && labelsAndTldOk && publicNameOk
    }
}
