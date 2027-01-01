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
    private val lock = Any()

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
    }
}

public data class CustomRule(val trigger: String, val kind: String, val value: String, val reply: String)

public class VaaniqData(private val store: SecureStore) {
    private fun root(): JSONObject = store.read() // fail-closed: tamper/corruption throws, never silently wipes

    public var language: String
        get() = root().optString("language", "en-IN")
        set(value) { root().also { it.put("language", value); store.write(it) } }

    public var continuousListening: Boolean
        get() = root().optBoolean("continuousListening", true)
        set(v) { root().also { it.put("continuousListening", v); store.write(it) } }
    public var speakReplies: Boolean
        get() = root().optBoolean("speakReplies", true)
        set(v) { root().also { it.put("speakReplies", v); store.write(it) } }
    public var reduceMotion: Boolean
        get() = root().optBoolean("reduceMotion", false)
        set(v) { root().also { it.put("reduceMotion", v); store.write(it) } }
    public var confirmBeforeActions: Boolean
        get() = root().optBoolean("confirmBeforeActions", false)
        set(v) { root().also { it.put("confirmBeforeActions", v); store.write(it) } }

    public fun memories(): List<String> {
        val arr = root().optJSONArray("memories") ?: return emptyList()
        return List(arr.length()) { arr.optString(it) }.filter { it.isNotBlank() }
    }

    public fun remember(fact: String) {
        val r = root(); val arr = r.optJSONArray("memories") ?: JSONArray()
        if (memories().none { it.equals(fact, true) }) arr.put(fact.take(500))
        r.put("memories", arr); store.write(r)
    }

    public fun forget(query: String): Int {
        if (query.isBlank()) return 0
        val kept = memories().filterNot { it.contains(query, true) }
        val removed = memories().size - kept.size
        val r = root(); r.put("memories", JSONArray(kept)); store.write(r); return removed
    }

    public fun recall(query: String): List<String> {
        val words = query.lowercase().split(Regex("\\W+")).filter { it.length > 2 }
        return memories().filter { m -> words.any { m.lowercase().contains(it) } }.take(5)
    }

    public fun rules(): List<CustomRule> {
        val arr = root().optJSONArray("rules") ?: return defaultRules()
        return List(arr.length()) {
            val o = arr.getJSONObject(it)
            CustomRule(o.optString("trigger"), o.optString("kind"), o.optString("value"), o.optString("reply"))
        }
    }

    public fun addRule(rule: CustomRule) {
        val all = rules() + rule
        val arr = JSONArray()
        all.forEach {
            arr.put(JSONObject().put("trigger", it.trigger).put("kind", it.kind)
                .put("value", it.value).put("reply", it.reply))
        }
        val r = root(); r.put("rules", arr); store.write(r)
    }

    public fun rulesJson(): String {
        val arr = JSONArray()
        rules().forEach {
            arr.put(JSONObject().put("trigger", it.trigger).put("kind", it.kind)
                .put("value", it.value).put("reply", it.reply))
        }
        return arr.toString()
    }

    private fun defaultRules(): List<CustomRule> = listOf(
        CustomRule("open youtube", "open_url", "https://www.youtube.com", "Opening YouTube."),
        CustomRule("search", "open_url", "https://duckduckgo.com/?q={input}", "Searching."),
    )
}
