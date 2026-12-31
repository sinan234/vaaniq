package io.github.sinan234.vaaniq.engine.llama

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.io.File

/** Thin llama.cpp facade. Native code in src/main/cpp (pinned llama.cpp). */
public class LlamaEngine {
    @Volatile private var handle: Long = 0L
    @Volatile public var cancelled: Boolean = false
        private set

    public fun isLoaded(): Boolean = handle != 0L

    public fun load(model: File): Boolean {
        if (!libraryLoaded || handle != 0L) return handle != 0L
        handle = nativeLoad(model.absolutePath)
        return handle != 0L
    }

    public fun generate(prompt: String): Flow<String> = flow {
        cancelled = false
        check(handle != 0L) { "model not loaded" }
        val out = nativeGenerate(handle, prompt, DEFAULT_MAX_TOKENS)
        emit(out)
    }.flowOn(Dispatchers.Default)

    public fun cancel() {
        cancelled = true
        if (handle != 0L) { nativeCancel(handle) }
    }

    public fun close() {
        if (handle != 0L) { nativeFree(handle) }
        handle = 0L
    }

    private external fun nativeLoad(path: String): Long
    private external fun nativeGenerate(handle: Long, prompt: String, maxTokens: Int): String
    private external fun nativeCancel(handle: Long)
    private external fun nativeFree(handle: Long)

    public companion object {
        private const val DEFAULT_MAX_TOKENS: Int = 256
        private val libraryLoaded: Boolean = try {
            System.loadLibrary("vaaniq_llama")
            true
        } catch (e: UnsatisfiedLinkError) {
            Log.w("Vaaniq", "llama native library missing", e); false
        } catch (e: SecurityException) {
            Log.w("Vaaniq", "llama native library blocked", e); false
        }
    }
}
