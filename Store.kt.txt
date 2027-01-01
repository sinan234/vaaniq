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

public class VaaniqData(private val store: SecureStore) {
    // One process-wide lock + decrypted cache, shared by every instance.
    // All read-modify-write cycles run inside [mutate] under the lock, so
    // concurrent writers (UI toggles, session persist on IO, memory ops)
    // serialize instead of clobbering each other, and composition reads
    // hit the cache instead of decrypting the sealed file on the main
    // thread on every recompose. The cache is only replaced after a
    // successful sealed write; a failed write leaves it untouched.
    private fun root(): JSONObject = synchronized(lock) {
        cachedRoot ?: store.read().also { cachedRoot = it }
    }

    private fun <T> mutate(block: (JSONObject) -> T): T = synchronized(lock) {
        val working = JSONObject(root().toString())
        val result = block(working)
        store.write(working)
        cachedRoot = working
        result
    }

    private fun stringList(root: JSONObject, key: String): List<String> {
        val arr = root.optJSONArray(key) ?: return emptyList()
        return List(arr.length()) { arr.optString(it) }.filter { it.isNotBlank() }
    }

    private fun rulesFrom(root: JSONObject): List<CustomRule> {
        val arr = root.optJSONArray("rules") ?: return defaultRules()
        return List(arr.length()) {
            val o = arr.getJSONObject(it)
            CustomRule(o.optString("trigger"), o.optString("kind"), o.optString("value"), o.optString("reply"))
        }
    }

    public var language: String
        get() = root().optString("language", "en-IN")
        set(value) { mutate { it.put("language", value) } }

    public var continuousListening: Boolean
        get() = root().optBoolean("continuousListening", true)
        set(v) { mutate { it.put("continuousListening", v) } }
    public var speakReplies: Boolean
        get() = root().optBoolean("speakReplies", true)
        set(v) { mutate { it.put("speakReplies", v) } }
    public var reduceMotion: Boolean
        get() = root().optBoolean("reduceMotion", false)
        set(v) { mutate { it.put("reduceMotion", v) } }
    public var confirmBeforeActions: Boolean
        get() = root().optBoolean("confirmBeforeActions", false)
        set(v) { mutate { it.put("confirmBeforeActions", v) } }

    public fun memories(): List<String> = stringList(root(), "memories")

    public fun remember(fact: String) {
        mutate { r ->
            val existing = stringList(r, "memories")
            if (existing.none { it.equals(fact, true) }) {
                r.put("memories", JSONArray(existing + fact.take(500)))
            }
        }
    }

    public fun forget(query: String): Int {
        if (query.isBlank()) return 0
        return mutate { r ->
            val existing = stringList(r, "memories")
            val kept = existing.filterNot { it.contains(query, true) }
            r.put("memories", JSONArray(kept))
            existing.size - kept.size
        }
    }

    public fun recall(query: String): List<String> {
        val words = query.lowercase().split(Regex("\\W+")).filter { it.length > 2 }
        return memories().filter { m -> words.any { m.lowercase().contains(it) } }.take(5)
    }

    public fun rules(): List<CustomRule> = rulesFrom(root())

    public fun addRule(rule: CustomRule) {
        mutate { r ->
            val arr = JSONArray()
            (rulesFrom(r) + rule).forEach {
                arr.put(JSONObject().put("trigger", it.trigger).put("kind", it.kind)
                    .put("value", it.value).put("reply", it.reply))
            }
            r.put("rules", arr)
        }
    }

    public fun rulesJson(): String {
        val arr = JSONArray()
        rules().forEach {
            arr.put(JSONObject().put("trigger", it.trigger).put("kind", it.kind)
                .put("value", it.value).put("reply", it.reply))
        }
        return arr.toString()
    }

    /** Persisted session snapshot (Plan V2 P1): history + diagnostics survive process death. */
    public fun saveSession(messages: List<ChatMessage>, diagnostics: List<DiagEntry>, status: String) {
        mutate { r ->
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

    public fun savedMessages(): List<ChatMessage> {
        val arr = root().optJSONArray("messages") ?: return emptyList()
        return List(arr.length()) {
            val o = arr.getJSONObject(it)
            ChatMessage(o.optString("t"), o.optBoolean("m"))
        }.filter { it.text.isNotBlank() }
    }

    public fun savedDiagnostics(): List<DiagEntry> {
        val arr = root().optJSONArray("diagnostics") ?: return emptyList()
        return List(arr.length()) {
            val o = arr.getJSONObject(it)
            DiagEntry(o.optLong("at"), o.optString("tr"), o.optString("in"), o.optString("ac"), o.optString("re"))
        }
    }

    public fun savedStatus(): String = root().optString("lastStatus", "")

    private fun defaultRules(): List<CustomRule> = listOf(
        CustomRule("open youtube", "open_url", "https://www.youtube.com", "Opening YouTube."),
        CustomRule("search", "open_url", "https://duckduckgo.com/?q={input}", "Searching."),
    )

    private companion object {
        val lock = Any()
        var cachedRoot: JSONObject? = null
    }
}
