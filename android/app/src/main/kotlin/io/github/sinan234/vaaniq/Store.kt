package io.github.sinan234.vaaniq

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Keystore AES-256-GCM sealed storage (plan §18.5). No plaintext fallback. */
public class SecureStore(context: Context) {
    private val file = File(context.noBackupFilesDir, "vaaniq-sealed.json")
    // Shared across instances: two SecureStore objects over the same file
    // must not interleave read-modify-write cycles and lose updates.
    private val lock: Any = sharedLock

    public fun read(): JSONObject = synchronized(lock) {
        if (!file.exists()) return JSONObject()
        val raw = JSONObject(file.readText())
        val iv = Base64.decode(raw.getString("iv"), Base64.NO_WRAP)
        val ct = Base64.decode(raw.getString("ct"), Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        JSONObject(String(cipher.doFinal(ct), Charsets.UTF_8))
    }

    public fun write(data: JSONObject): Unit = synchronized(lock) {
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val out = JSONObject()
            .put("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .put("ct", Base64.encodeToString(cipher.doFinal(data.toString().toByteArray()), Base64.NO_WRAP))
        val tmp = File(file.parentFile, "vaaniq-sealed.tmp")
        tmp.writeText(out.toString())
        check(tmp.renameTo(file)) { "sealed store rename failed" }
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return gen.generateKey()
    }

    private companion object {
        const val ALIAS = "vaaniq-store-v1"
        const val TRANSFORM = "AES/GCM/NoPadding"
        val sharedLock = Any()
    }
}

public data class CustomRule(val trigger: String, val kind: String, val value: String, val reply: String)

/** Settings slice of [VaaniqData]. */
public interface VaaniqSettings {
    public var language: String
    public var continuousListening: Boolean
    public var speakReplies: Boolean
    public var reduceMotion: Boolean
    public var confirmBeforeActions: Boolean
    public var voiceName: String
    public var verbosity: String
    public var accessibilityConsent: Boolean
    public fun accessibilityAllowlist(): Set<String>
    public fun setAccessibilityAllowed(packageName: String, allowed: Boolean)
    public fun taughtAliases(): Map<String, String>
    public fun teachAlias(spoken: String, packageName: String)
    public fun rememberedApps(): Map<String, String>
    public fun rememberAppChoice(spoken: String, packageName: String)
}

/** Memory slice of [VaaniqData]. */
public interface VaaniqMemories {
    public fun memories(): List<String>
    public fun remember(fact: String)
    public fun forget(query: String): Int
    public fun recall(query: String): List<String>
}

/** Custom-rules slice of [VaaniqData]. */
public interface VaaniqRules {
    public fun rules(): List<CustomRule>
    public fun addRule(rule: CustomRule)
    public fun rulesJson(): String
}

/** Persisted-session slice of [VaaniqData]. */
public interface VaaniqSession {
    public fun saveSession(messages: List<ChatMessage>, diagnostics: List<DiagEntry>, status: String)
    public fun savedMessages(): List<ChatMessage>
    public fun savedDiagnostics(): List<DiagEntry>
    public fun savedStatus(): String
}

/**
 * Shared sealed-root access for the [VaaniqData] collaborators.
 * One process-wide lock + decrypted cache, shared by every instance.
 * All read-modify-write cycles run inside [mutate] under the lock, so
 * concurrent writers (UI toggles, session persist on IO, memory ops)
 * serialize instead of clobbering each other, and composition reads
 * hit the cache instead of decrypting the sealed file on the main
 * thread on every recompose. The cache is only replaced after a
 * successful sealed write; a failed write leaves it untouched.
 */
internal class SealedRoot(private val store: SecureStore) {
    internal fun root(): JSONObject = synchronized(lock) {
        cachedRoot ?: store.read().also { cachedRoot = it }
    }

    internal fun <T> mutate(block: (JSONObject) -> T): T = synchronized(lock) {
        val working = JSONObject(root().toString())
        val result = block(working)
        store.write(working)
        cachedRoot = working
        result
    }

    internal fun stringList(root: JSONObject, key: String): List<String> {
        val arr = root.optJSONArray(key) ?: return emptyList()
        return List(arr.length()) { arr.optString(it) }.filter { it.isNotBlank() }
    }

    private companion object {
        val lock = Any()
        var cachedRoot: JSONObject? = null
    }
}

internal class SettingsStore(private val sealed: SealedRoot) : VaaniqSettings {
    override var language: String
        get() = sealed.root().optString("language", "en-IN")
        set(value) { sealed.mutate { it.put("language", value) } }

    override var continuousListening: Boolean
        get() = sealed.root().optBoolean("continuousListening", true)
        set(v) { sealed.mutate { it.put("continuousListening", v) } }
    override var speakReplies: Boolean
        get() = sealed.root().optBoolean("speakReplies", true)
        set(v) { sealed.mutate { it.put("speakReplies", v) } }
    override var reduceMotion: Boolean
        get() = sealed.root().optBoolean("reduceMotion", false)
        set(v) { sealed.mutate { it.put("reduceMotion", v) } }
    override var confirmBeforeActions: Boolean
        get() = sealed.root().optBoolean("confirmBeforeActions", false)
        set(v) { sealed.mutate { it.put("confirmBeforeActions", v) } }
    override var voiceName: String
        get() = sealed.root().optString("voiceName", "")
        set(v) { sealed.mutate { it.put("voiceName", v) } }
    override var verbosity: String
        get() = sealed.root().optString("verbosity", "NORMAL")
        set(v) { sealed.mutate { it.put("verbosity", v) } }
    override var accessibilityConsent: Boolean
        get() = sealed.root().optBoolean("accessibilityConsent", false)
        set(v) { sealed.mutate { it.put("accessibilityConsent", v) } }

    override fun accessibilityAllowlist(): Set<String> =
        sealed.stringList(sealed.root(), "accessibilityAllowlist").toSet()

    override fun setAccessibilityAllowed(packageName: String, allowed: Boolean) {
        sealed.mutate { r ->
            val current = sealed.stringList(r, "accessibilityAllowlist").toMutableSet()
            if (allowed) current.add(packageName) else current.remove(packageName)
            r.put("accessibilityAllowlist", JSONArray(current.toList()))
        }
    }

    override fun taughtAliases(): Map<String, String> = stringMap("taughtAliases")

    override fun teachAlias(spoken: String, packageName: String) {
        putStringMap("taughtAliases", AppMatcher.normalizeName(spoken), packageName)
    }

    override fun rememberedApps(): Map<String, String> = stringMap("rememberedApps")

    override fun rememberAppChoice(spoken: String, packageName: String) {
        putStringMap("rememberedApps", AppMatcher.normalizeName(spoken), packageName)
    }

    private fun stringMap(key: String): Map<String, String> {
        val obj = sealed.root().optJSONObject(key) ?: return emptyMap()
        return obj.keys().asSequence().associateWith { obj.optString(it) }
            .filterValues { it.isNotBlank() }
    }

    private fun putStringMap(key: String, name: String, value: String) {
        if (name.isBlank() || value.isBlank()) return
        sealed.mutate { r ->
            val obj = r.optJSONObject(key) ?: JSONObject()
            obj.put(name, value)
            r.put(key, obj)
        }
    }
}

internal class MemoriesStore(private val sealed: SealedRoot) : VaaniqMemories {
    override fun memories(): List<String> = sealed.stringList(sealed.root(), "memories")

    override fun remember(fact: String) {
        sealed.mutate { r ->
            val existing = sealed.stringList(r, "memories")
            if (existing.none { it.equals(fact, true) }) {
                r.put("memories", JSONArray(existing + fact.take(500)))
            }
        }
    }

    override fun forget(query: String): Int {
        if (query.isBlank()) return 0
        return sealed.mutate { r ->
            val existing = sealed.stringList(r, "memories")
            val kept = existing.filterNot { it.contains(query, true) }
            r.put("memories", JSONArray(kept))
            existing.size - kept.size
        }
    }

    override fun recall(query: String): List<String> {
        val words = query.lowercase().split(Regex("\\W+")).filter { it.length > 2 }
        return memories().filter { m -> words.any { m.lowercase().contains(it) } }.take(5)
    }
}

internal class RuleStore(private val sealed: SealedRoot) : VaaniqRules {
    override fun rules(): List<CustomRule> = rulesFrom(sealed.root())

    override fun addRule(rule: CustomRule) {
        sealed.mutate { r -> r.put("rules", encode(rulesFrom(r) + rule)) }
    }

    override fun rulesJson(): String = encode(rules()).toString()

    private fun encode(rules: List<CustomRule>): JSONArray {
        val arr = JSONArray()
        rules.forEach {
            arr.put(JSONObject().put("trigger", it.trigger).put("kind", it.kind)
                .put("value", it.value).put("reply", it.reply))
        }
        return arr
    }

    private fun rulesFrom(root: JSONObject): List<CustomRule> {
        val arr = root.optJSONArray("rules") ?: return defaultRules()
        return List(arr.length()) {
            val o = arr.getJSONObject(it)
            CustomRule(o.optString("trigger"), o.optString("kind"), o.optString("value"), o.optString("reply"))
        }
    }

    private fun defaultRules(): List<CustomRule> = listOf(
        CustomRule("open youtube", "open_url", "https://www.youtube.com", "Opening YouTube."),
        CustomRule("search", "open_url", "https://duckduckgo.com/?q={input}", "Searching."),
    )
}

internal class SessionStore(private val sealed: SealedRoot) : VaaniqSession {
    /** Persisted session snapshot (Plan V2 P1): history + diagnostics survive process death. */
    override fun saveSession(messages: List<ChatMessage>, diagnostics: List<DiagEntry>, status: String) {
        sealed.mutate { r ->
            val msgArr = JSONArray()
            messages.takeLast(60).forEach { msgArr.put(JSONObject().put("t", it.text).put("m", it.mine)) }
            r.put("messages", msgArr)
            val diagArr = JSONArray()
            diagnostics.takeLast(50).forEach {
                diagArr.put(
                    JSONObject().put("at", it.atMs).put("tr", it.transcript)
                        .put("in", it.intent).put("ac", it.action).put("re", it.result),
                )
            }
            r.put("diagnostics", diagArr)
            r.put("lastStatus", status)
        }
    }

    override fun savedMessages(): List<ChatMessage> {
        val arr = sealed.root().optJSONArray("messages") ?: return emptyList()
        return List(arr.length()) {
            val o = arr.getJSONObject(it)
            ChatMessage(o.optString("t"), o.optBoolean("m"))
        }.filter { it.text.isNotBlank() }
    }

    override fun savedDiagnostics(): List<DiagEntry> {
        val arr = sealed.root().optJSONArray("diagnostics") ?: return emptyList()
        return List(arr.length()) {
            val o = arr.getJSONObject(it)
            DiagEntry(o.optLong("at"), o.optString("tr"), o.optString("in"), o.optString("ac"), o.optString("re"))
        }
    }

    override fun savedStatus(): String = sealed.root().optString("lastStatus", "")
}

/**
 * Facade over the settings/memory/rules/session collaborators, all
 * sharing one [SealedRoot]. Public API is the union of the four
 * slice interfaces, delegated to the collaborators.
 */
public class VaaniqData private constructor(sealed: SealedRoot) :
    VaaniqSettings by SettingsStore(sealed),
    VaaniqMemories by MemoriesStore(sealed),
    VaaniqRules by RuleStore(sealed),
    VaaniqSession by SessionStore(sealed) {
    public constructor(store: SecureStore) : this(SealedRoot(store))
}
