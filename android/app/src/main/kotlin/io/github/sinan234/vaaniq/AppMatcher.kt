package io.github.sinan234.vaaniq

/** One launcher-visible installed app (label + package). On-device only. */
public data class AppEntry(val label: String, val packageName: String)

public sealed interface AppMatch {
    public data class Found(val entry: AppEntry) : AppMatch
    public data class Ambiguous(val options: List<AppEntry>) : AppMatch
    public data object NotFound : AppMatch
}

/**
 * Generic spoken-app matching (voice-agent plan P2): exact, taught alias,
 * built-in alias, remembered choice, prefix/contains, then edit distance
 * for STT mis-hears. Ambiguity asks instead of launching the wrong app.
 */
public object AppMatcher {
    private val BUILTIN_ALIASES = mapOf(
        "insta" to "instagram", "yt" to "youtube", "gpay" to "google pay",
        "whats app" to "whatsapp", "wa" to "whatsapp", "g mail" to "gmail",
        "mail" to "gmail", "maps" to "google maps", "play store" to "google play store",
        "store" to "google play store", "browser" to "chrome", "gallery" to "photos",
        "msg" to "messages", "texts" to "messages", "calc" to "calculator",
        "tg" to "telegram", "fb" to "facebook", "x" to "x", "twitter" to "x",
    )

    public fun normalizeName(raw: String): String = raw.lowercase()
        .replace(Regex("[^a-z0-9 ]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()
        .removePrefix("the ")
        .removeSuffix(" app")
        .trim()

    public fun match(
        query: String,
        apps: List<AppEntry>,
        taughtAliases: Map<String, String> = emptyMap(),
        remembered: Map<String, String> = emptyMap(),
    ): AppMatch {
        val spoken = normalizeName(query)
        val target = BUILTIN_ALIASES[spoken] ?: spoken
        return if (spoken.isEmpty() || apps.isEmpty()) {
            AppMatch.NotFound
        } else {
            // Stages in priority order; the first stage with a verdict wins.
            chosenMatch(spoken, apps, remembered)
                ?: chosenMatch(spoken, apps, taughtAliases)
                ?: verdict(apps.filter { normalizeName(it.label) == target })
                ?: verdict(apps.filter { normalizeName(it.label).replace(" ", "") == target.replace(" ", "") })
                ?: partialMatch(target, apps)
                ?: fuzzyMatch(target, apps)
        }
    }

    /** Remembered/taught choice: the spoken name mapped to a package. */
    private fun chosenMatch(spoken: String, apps: List<AppEntry>, choices: Map<String, String>): AppMatch? =
        choices[spoken]?.let { pkg -> apps.firstOrNull { it.packageName == pkg } }?.let { AppMatch.Found(it) }

    /** One candidate launches it, several ask; none falls to the next stage. */
    private fun verdict(candidates: List<AppEntry>): AppMatch? = when {
        candidates.size == 1 -> AppMatch.Found(candidates.first())
        candidates.size > 1 -> AppMatch.Ambiguous(candidates.take(4))
        else -> null
    }

    private fun partialMatch(target: String, apps: List<AppEntry>): AppMatch? {
        val partial = apps.filter {
            val label = normalizeName(it.label)
            label.startsWith(target) ||
                label.split(" ").any { word -> word == target }
        }
        // Short targets are too ambiguous to ask about; let fuzzy decide.
        return verdict(if (partial.size > 1 && target.length < 3) emptyList() else partial)
    }

    private fun fuzzyMatch(target: String, apps: List<AppEntry>): AppMatch {
        val fuzzy = apps.map { it to editDistance(target, normalizeName(it.label)) }
            .filter { (_, d) -> d <= if (target.length >= 7) 2 else 1 }
            .sortedBy { it.second }
        val best = fuzzy.firstOrNull()?.second
        val tied = fuzzy.filter { it.second == best }.map { it.first }
        return verdict(tied) ?: AppMatch.NotFound
    }

    internal fun editDistance(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(cur[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            prev = cur
        }
        return prev[b.length]
    }
}
