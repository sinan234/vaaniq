import Foundation
import llama

/// On-device LLM inference via llama.cpp (Metal-accelerated on iPhone).
/// Model: Qwen2.5-0.5B-Instruct, GGUF Q4_K_M (~469 MiB on disk,
/// ~600 MB RAM while generating). Fully offline once downloaded.
///
/// Streaming: tokens are yielded as they are sampled so the UI can show
/// the reply appearing word-by-word, Vaaniq-style.
public actor LlamaEngine {
    public enum EngineError: LocalizedError {
        case modelNotLoaded
        case failedToLoadModel(String)
        case failedToCreateContext
        case tokenizeFailed

        public var errorDescription: String? {
            switch self {
            case .modelNotLoaded: return "Model isn't loaded yet."
            case .failedToLoadModel(let p): return "Couldn't load model at \(p)."
            case .failedToCreateContext: return "Couldn't create the inference context (low memory?)."
            case .tokenizeFailed: return "Couldn't tokenise the prompt."
            }
        }
    }

    private var model: OpaquePointer?
    private var context: OpaquePointer?
    private var vocab: OpaquePointer?

    private let contextSize: Int32 = 4096

    public var isLoaded: Bool { model != nil && context != nil }

    public init() {}

    public func load(modelPath: String) throws {
        unload()
        llama_backend_init()

        var modelParams = llama_model_default_params()
        // Offload every layer to the GPU (Metal). The 0.5B model fits easily.
        modelParams.n_gpu_layers = 99

        guard let loadedModel = llama_model_load_from_file(modelPath, modelParams) else {
            throw EngineError.failedToLoadModel(modelPath)
        }
        model = loadedModel
        vocab = llama_model_get_vocab(loadedModel)

        var ctxParams = llama_context_default_params()
        ctxParams.n_ctx = UInt32(contextSize)
        ctxParams.n_batch = 512
        ctxParams.n_threads = Int32(max(2, ProcessInfo.processInfo.activeProcessorCount - 2))
        ctxParams.n_threads_batch = ctxParams.n_threads

        guard let ctx = llama_init_from_model(loadedModel, ctxParams) else {
            llama_model_free(loadedModel)
            model = nil
            throw EngineError.failedToCreateContext
        }
        context = ctx
    }

    public func unload() {
        if let context { llama_free(context) }
        if let model { llama_model_free(model) }
        context = nil
        model = nil
        vocab = nil
    }

    /// Generate a reply for a fully-rendered ChatML prompt, streaming tokens.
    public func generate(prompt: String, maxTokens: Int = 384) -> AsyncThrowingStream<String, Error> {
        AsyncThrowingStream { continuation in
            Task {
                do {
                    try self.runGeneration(prompt: prompt, maxTokens: maxTokens) { piece in
                        continuation.yield(piece)
                    }
                    continuation.finish()
                } catch {
                    continuation.finish(throwing: error)
                }
            }
        }
    }

    private func runGeneration(prompt: String, maxTokens: Int, onToken: (String) -> Void) throws {
        guard let context, let vocab else { throw EngineError.modelNotLoaded }

        // Fresh KV cache per request; conversation memory is carried in
        // the prompt itself (see VaaniqViewModel), which keeps this simple
        // and avoids stale-state bugs.
        llama_memory_clear(llama_get_memory(context), true)

        let tokens = try tokenize(prompt, vocab: vocab)
        guard !tokens.isEmpty else { throw EngineError.tokenizeFailed }

        // Sampler: mild temperature for chat, but the Rust core validates
        // any tool call, so a little creativity can't cause a bad action.
        let samplerParams = llama_sampler_chain_default_params()
        guard let sampler = llama_sampler_chain_init(samplerParams) else {
            throw EngineError.failedToCreateContext
        }
        defer { llama_sampler_free(sampler) }
        llama_sampler_chain_add(sampler, llama_sampler_init_top_k(40))
        llama_sampler_chain_add(sampler, llama_sampler_init_top_p(0.9, 1))
        llama_sampler_chain_add(sampler, llama_sampler_init_temp(0.6))
        llama_sampler_chain_add(sampler, llama_sampler_init_dist(42))

        var batch = llama_batch_get_one(tokens.withUnsafeBufferPointer { UnsafeMutablePointer(mutating: $0.baseAddress) },
                                        Int32(tokens.count))
        var generated = 0
        while generated < maxTokens {
            if Task.isCancelled { break }
            guard llama_decode(context, batch) == 0 else { break }

            let next = llama_sampler_sample(sampler, context, -1)
            if llama_vocab_is_eog(vocab, next) { break }

            onToken(piece(for: next, vocab: vocab))
            generated += 1

            var single = next
            batch = llama_batch_get_one(&single, 1)
        }
    }

    private func tokenize(_ text: String, vocab: OpaquePointer) throws -> [llama_token] {
        let capacity = text.utf8.count + 16
        var tokens = [llama_token](repeating: 0, count: capacity)
        let count = llama_tokenize(
            vocab, text, Int32(text.utf8.count),
            &tokens, Int32(capacity),
            /* add_special */ true, /* parse_special */ true
        )
        guard count > 0 else { throw EngineError.tokenizeFailed }
        return Array(tokens.prefix(Int(count)))
    }

    private func piece(for token: llama_token, vocab: OpaquePointer) -> String {
        var buffer = [CChar](repeating: 0, count: 64)
        let count = llama_token_to_piece(vocab, token, &buffer, Int32(buffer.count), 0, false)
        guard count > 0 else { return "" }
        let bytes = buffer.prefix(Int(count)).map { UInt8(bitPattern: $0) }
        return String(bytes: bytes, encoding: .utf8) ?? ""
    }
}

/// Prompt construction (Qwen2.5 ChatML) + the Vaaniq system prompt.
public enum PromptBuilder {
    public static let systemPrompt = """
    You are Vaaniq, a concise, capable personal assistant running entirely \
    on the user's iPhone. Keep replies short and spoken-friendly: one or \
    two sentences unless asked for detail. Never claim you did something \
    you cannot do.

    When the user asks for one of these actions, reply with ONLY a JSON \
    object, no other text:
    - Send email: {"action":"send_email","to":"name@example.com","subject":"...","body":"...","reply":"Draft ready."}
    - Read/check email: {"action":"read_email","query":"","reply":"Opening your inbox."}
    - Reminder: {"action":"create_reminder","title":"...","due_hint":"tomorrow at 5 pm","reply":"Reminder set."}
    - Calendar event: {"action":"create_event","title":"...","when_hint":"friday at 10 am","reply":"Event created."}
    - Open a website: {"action":"open_url","url":"https://example.com","reply":"Opening it."}
    For everything else, just answer normally in plain text.
    """

    public static func build(history: [(role: String, text: String)], userInput: String) -> String {
        var prompt = "<|im_start|>system\n\(systemPrompt)<|im_end|>\n"
        // Keep the last few turns for session memory within the 4k context.
        for turn in history.suffix(8) {
            prompt += "<|im_start|>\(turn.role)\n\(turn.text)<|im_end|>\n"
        }
        prompt += "<|im_start|>user\n\(userInput)<|im_end|>\n<|im_start|>assistant\n"
        return prompt
    }
}
