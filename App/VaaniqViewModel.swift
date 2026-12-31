import Combine
import Foundation
import VaaniqActions
import VaaniqCore
import VaaniqInference
import VaaniqVoice
import SwiftUI
import UIKit

/// Orchestrates one Vaaniq turn:
///   listen (Apple Speech) -> think (Qwen on-device, streaming)
///   -> validate (Rust core) -> act (EventKit / Mail / URL) -> speak.
@MainActor
final class VaaniqViewModel: ObservableObject {
    enum Phase: Equatable {
        case idle
        case listening
        case thinking
        case speaking
        case error(String)
    }

    @Published private(set) var phase: Phase = .idle
    @Published private(set) var turns: [ChatTurn] = []
    @Published var typedInput: String = ""
    @Published var mailDraft: MailDraft?
    @Published var showInbox = false
    @Published var showSettings = false
    /// Deep-link/widget launch arms the mic; the user taps to actually
    /// start it (any app can open vaaniq://listen, so it must never
    /// start recording by itself).
    @Published var micArmed = false
    /// Model-proposed URL awaiting explicit user confirmation.
    @Published var pendingURLOpen: PendingURLOpen?
    /// Forget request awaiting confirmation (shows match count).
    @Published var pendingForget: PendingForget?

    struct PendingURLOpen: Identifiable {
        let id = UUID()
        let url: URL
        let reply: String
    }

    struct PendingForget: Identifiable {
        let id = UUID()
        let query: String
        let ids: Set<UUID>
        let texts: [String]
        var count: Int { ids.count }
    }

    /// Model-proposed state-changing action awaiting confirmation.
    struct PendingModelAction: Identifiable {
        let id = UUID()
        let action: VaaniqAction
        let summary: String
    }

    @Published var pendingModelAction: PendingModelAction?

    enum ActionSource { case user, model, modelConfirmed }

    struct MailDraft: Identifiable {
        let id = UUID()
        let to: String
        let subject: String
        let body: String
    }

    let modelManager = ModelManager()
    let recognizer = SpeechRecognizer()
    let synthesizer = SpeechSynthesizer()
    let gmail = GmailService()
    let customActions = CustomActionStore()
    let memory = MemoryStore()

    @Published var language: VaaniqLanguage = .current {
        didSet {
            VaaniqLanguage.current = language
            applyLanguage()
        }
    }

    private let engine = LlamaEngine()
    private let eventKit = EventKitService()
    private var generationTask: Task<Void, Never>?
    private var engineLoaded = false
    private var loadedModelID: String?

    private var cancellables: Set<AnyCancellable> = []
    private var engineLoadTask: Task<Void, Never>?
    private var turnID = 0
    private var memorySessionUnlocked = false
    private var verifiedModelID: String?

    init() {
        // Nested ObservableObjects don't forward change notifications;
        // without this the download progress, transcript, orb level,
        // and Settings counts freeze until an unrelated publish.
        // Generic helper: objectWillChange is an associated-type member,
        // so it cannot be accessed through `any ObservableObject`.
        forward(modelManager)
        forward(recognizer)
        forward(synthesizer)
        forward(gmail)
        forward(customActions)
        forward(memory)
        recognizer.onFinished = { [weak self] final in
            Task { @MainActor in
                guard let self, self.phase == .listening else { return }
                if final.isEmpty {
                    self.phase = .idle
                } else {
                    await self.handle(userText: final)
                }
            }
        }
    }

    private func forward<T: ObservableObject>(_ child: T) {
        child.objectWillChange
            .receive(on: DispatchQueue.main)
            .sink { [weak self] _ in
                MainActor.assumeIsolated { self?.objectWillChange.send() }
            }
            .store(in: &cancellables)
    }

    private func applyLanguage() {
        recognizer.locale = language.locale
        synthesizer.language = language.rawValue
    }

    var coreVersion: String { VaaniqCore.version }

    // MARK: - Lifecycle

    func onAppear() {
        applyLanguage()
        modelManager.refreshState()
        if VaaniqLaunchFlag.consume() {
            micArmed = true
        }
        Task { await ensureEngineLoaded() }
    }

    /// Widget / deep link / App Intent entry: arm the mic, never
    /// auto-record. One tap on the orb/mic starts listening.
    func startListeningFromShortcut() {
        micArmed = true
    }

    /// App Intent while already running: onAppear won't re-fire.
    func consumeLaunchFlag() {
        if VaaniqLaunchFlag.consume() { micArmed = true }
    }

    private func ensureEngineLoaded() async {
        if let engineLoadTask {
            await engineLoadTask.value
            return
        }
        let task = Task { @MainActor in
            let option = modelManager.selected
            guard modelManager.isReady else { return }
            if engineLoaded, loadedModelID == option.id { return }
            // Integrity is re-verified before every first load of a
            // model in this session (pinned SHA / recorded TOFU SHA).
            if verifiedModelID != option.id {
                guard await modelManager.verifySelectedForLoad() else {
                    phase = .error(
                        "Model integrity check failed. Delete and re-download it in Settings.")
                    return
                }
                verifiedModelID = option.id
            }
            do {
                try await engine.load(
                    modelPath: modelManager.modelURLOnDisk(for: option).path)
                engineLoaded = true
                loadedModelID = option.id
            } catch {
                engineLoaded = false
                loadedModelID = nil
                phase = .error(error.localizedDescription)
            }
        }
        engineLoadTask = task
        await task.value
        engineLoadTask = nil
    }

    /// Switch model in Settings: unload current, load the new one if present.
    func selectModel(_ option: ModelOption) {
        guard option.id != modelManager.selected.id else { return }
        generationTask?.cancel()
        Task {
            await engine.unload()
            engineLoaded = false
            loadedModelID = nil
            verifiedModelID = nil
            modelManager.select(option)
            await ensureEngineLoaded()
        }
    }

    func downloadModel() {
        modelManager.startDownload()
        Task {
            // Poll until ready, then load. Simple and robust for one file.
            while case .downloading = modelManager.state {
                try? await Task.sleep(for: .seconds(1))
            }
            await ensureEngineLoaded()
        }
    }

    func deleteModel(_ option: ModelOption? = nil) {
        generationTask?.cancel()
        Task {
            if option == nil || option?.id == modelManager.selected.id {
                await engine.unload()
                engineLoaded = false
                loadedModelID = nil
                verifiedModelID = nil
            }
            modelManager.deleteModel(option)
        }
    }

    // MARK: - Listening

    func toggleListening() async {
        micArmed = false
        turnID += 1  // invalidate any in-flight generation turn
        generationTask?.cancel()
        if recognizer.isListening {
            let text = await recognizer.stopAndFinalize()
            if text.isEmpty {
                phase = .idle
            } else {
                await handle(userText: text)
            }
            return
        }
        synthesizer.stop()
        generationTask?.cancel()
        if await recognizer.requestPermissions() {
            do {
                try recognizer.start()
                phase = .listening
            } catch {
                phase = .error(error.localizedDescription)
            }
        } else if case .denied(let message) = recognizer.state {
            phase = .error(message)
        }
    }

    func submitTyped() {
        let text = typedInput.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { return }
        typedInput = ""
        Task { await handle(userText: text) }
    }

    // MARK: - Thinking + acting

    func handle(userText: String) async {
        // Cancel-and-replace: a new command supersedes generation.
        // turnID guards every mutation so a superseded turn can never
        // clobber phase/bubbles or execute after being replaced.
        turnID += 1
        let myTurn = turnID
        generationTask?.cancel()
        turns.append(ChatTurn(role: .user, text: userText))
        if turns.count > 100 { turns.removeFirst(turns.count - 100) }
        phase = .thinking

        // 1) The owner's own custom actions always win ("when I say X,
        //    do Y"), matched deterministically in the Rust core.
        let custom = VaaniqCore.matchCustomAction(
            userText, rulesJSON: customActions.rulesJSON)
        if case .none = custom {} else {
            await execute(custom, source: .user)
            return
        }

        // 2) Deterministic Rust keyword parsing handles basic tasks
        //    (reminders, email, memory) instantly, even without a model.
        let keywordAction = VaaniqCore.parse(userText)
        let isBasicTask: Bool = {
            switch keywordAction {
            case .chat, .none: return false
            default: return true
            }
        }()

        if isBasicTask {
            guard myTurn == turnID else { return }
            await execute(keywordAction, source: .user)
            return
        }

        guard modelManager.isReady else {
            let reply = "I need my brain first — download the \(modelManager.selected.displayName) model below, then ask me anything."
            appendAssistant(reply)
            speak(reply)
            return
        }
        await ensureEngineLoaded()
        guard myTurn == turnID else { return }
        guard engineLoaded else {
            let reply = "The model couldn't load. Check Settings in the app."
            appendAssistant(reply)
            speak(reply)
            return
        }

        // Stream tokens into a live assistant bubble.
        let history = turns.dropLast().map {
            (role: $0.role == .user ? "user" : "assistant", text: $0.text)
        }
        let prompt = PromptBuilder.build(
            history: Array(history), userInput: userText,
            languageName: language.promptName,
            memoryContext: (BiometricGate.isEnabled && !memorySessionUnlocked)
                ? "" : memory.promptContext(for: userText))
        let bubbleID = appendAssistant("")

        generationTask = Task {
            var raw = ""
            do {
                for try await piece in await engine.generate(prompt: prompt) {
                    raw += piece
                    updateTurn(id: bubbleID, text: displayText(forRawModelOutput: raw))
                }
            } catch {
                updateTurn(id: bubbleID, text: "Generation failed: \(error.localizedDescription)")
                phase = .idle
                return
            }
            if Task.isCancelled || myTurn != self.turnID {
                // Cancelled/superseded output must never execute, and
                // must not clobber the new turn's phase.
                removeTurn(id: bubbleID)
                if myTurn == self.turnID { phase = .idle }
                return
            }
            // Model proposed; Rust validates (JSON allow-list only —
            // keyword parsing never runs on model output).
            let action = VaaniqCore.parseModelOutput(raw)
            if case .none = action {
                updateTurn(id: bubbleID, text: "I didn't catch that. Try again?")
                speak("I didn't catch that. Try again?")
            } else if case .chat = action {
                updateTurn(id: bubbleID, text: action.spokenReply)
                speak(action.spokenReply)
            } else {
                removeTurn(id: bubbleID)
                await execute(action, source: .model)
            }
        }
        await generationTask?.value
    }

    /// While streaming, hide a half-written JSON tool call from the user.
    private func displayText(forRawModelOutput raw: String) -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.hasPrefix("{") || trimmed.hasPrefix("```") {
            return "Working on it…"
        }
        return trimmed
    }

    private func execute(_ action: VaaniqAction, source: ActionSource) async {
        // Source enforcement (defense in depth): memory/shortcut/speak
        // actions only ever come from the user's own command or rules.
        if source == .model {
            switch action {
            case .remember, .recall, .forget, .runShortcut, .speak:
                appendAssistant("I blocked that action for safety.")
                phase = .idle
                return
            case .createReminder(let title, let dueHint, _):
                pendingModelAction = PendingModelAction(
                    action: action,
                    summary: "Create reminder \"\(title)\""
                        + (dueHint.isEmpty ? "" : " (\(dueHint))") + "?")
                appendAssistant(pendingModelAction!.summary)
                phase = .idle
                return
            case .createEvent(let title, let whenHint, _):
                pendingModelAction = PendingModelAction(
                    action: action,
                    summary: "Create calendar event \"\(title)\""
                        + (whenHint.isEmpty ? "" : " (\(whenHint))") + "?")
                appendAssistant(pendingModelAction!.summary)
                phase = .idle
                return
            case .readEmail:
                pendingModelAction = PendingModelAction(
                    action: action, summary: "Open your inbox?")
                appendAssistant("Open your inbox?")
                phase = .idle
                return
            default:
                break
            }
        }
        switch action {
        case .sendEmail(let to, let subject, let body, let reply):
            // Swift-side recipient re-validation.
            guard to.contains("@"), !to.contains(where: { $0.isWhitespace }) else {
                appendAssistant("That email address doesn't look valid.")
                phase = .idle
                return
            }
            guard await BiometricGate.authorize(reason: "Confirm it's you before sending email") else {
                appendAssistant("Cancelled — authentication didn't pass.")
                phase = .idle
                return
            }
            appendAssistant(reply)
            speak(reply)
            // Confirm-before-send: user reviews the draft and taps Send.
            mailDraft = MailDraft(to: to, subject: subject, body: body)

        case .readEmail(_, let reply):
            guard await BiometricGate.authorize(reason: "Confirm it's you before opening your inbox") else {
                appendAssistant("Cancelled — authentication didn't pass.")
                phase = .idle
                return
            }
            appendAssistant(reply)
            speak(reply)
            showInbox = true

        case .createReminder(let title, let dueHint, _):
            do {
                let confirmation = try await eventKit.createReminder(title: title, dueHint: dueHint)
                appendAssistant(confirmation)
                speak(confirmation)
            } catch {
                report(error)
            }

        case .createEvent(let title, let whenHint, _):
            do {
                let confirmation = try await eventKit.createEvent(title: title, whenHint: whenHint)
                appendAssistant(confirmation)
                speak(confirmation)
            } catch {
                report(error)
            }

        case .openURL(let url, let reply):
            // Swift-side re-validation (defense in depth if Rust regresses).
            guard ["https", "maps"].contains(url.scheme?.lowercased() ?? "")
                    || source == .user else {
                appendAssistant("I blocked that link for safety.")
                phase = .idle
                return
            }
            if source == .model {
                // Model-proposed URLs need explicit confirmation: an
                // injected URL is an exfiltration channel.
                pendingURLOpen = PendingURLOpen(url: url, reply: reply)
                appendAssistant("Open \(url.host ?? url.absoluteString)?")
                phase = .idle
                return
            }
            appendAssistant(reply)
            let opened = await UIApplication.shared.open(url)
            if opened {
                speak(reply)
            } else {
                appendAssistant("I couldn't open that — the app may not be installed.")
                phase = .idle
            }

        case .runShortcut(let name, let url, let reply):
            appendAssistant(reply)
            let opened = await UIApplication.shared.open(url)
            if opened {
                speak(reply)
            } else {
                appendAssistant("I couldn't run the Shortcut \"\(name)\" — check it exists in the Shortcuts app.")
                phase = .idle
            }

        case .speak(let text, _):
            appendAssistant(text)
            speak(text)

        case .remember(let fact, _):
            if memory.remember(fact) != nil {
                let confirmation = "Saved to memory: \(fact)"
                appendAssistant(confirmation)
                speak(confirmation)
            } else {
                appendAssistant(memory.loadError ?? "I couldn't save that memory.")
                phase = .idle
            }

        case .recall(let query, _):
            let authorized = await BiometricGate.authorize(
                reason: "Confirm it's you before recalling memories")
            if authorized { memorySessionUnlocked = true }
            guard authorized else {
                appendAssistant("Cancelled — authentication didn't pass.")
                phase = .idle
                return
            }
            let hits = query.isEmpty
                ? memory.recent(limit: 5)
                : memory.search(query, limit: 5)
            let answer = hits.isEmpty
                ? "I don't have anything saved about \(query) yet. Say 'remember that…' and I'll keep it."
                : "Here's what you told me: "
                    + hits.map(\.text).joined(separator: "; ")
            appendAssistant(answer)
            speak(answer)

        case .forget(let query, _):
            let candidates = memory.forgetCandidates(matching: query)
            if candidates.isEmpty {
                let answer = "I found no memories about \(query) to forget."
                appendAssistant(answer)
                speak(answer)
            } else {
                pendingForget = PendingForget(
                    query: query, ids: Set(candidates.map(\.id)),
                    texts: candidates.map(\.text))
                appendAssistant(
                    "Forget \(candidates.count) memor\(candidates.count == 1 ? "y" : "ies") about \(query)?")
                phase = .idle
            }

        case .none:
            phase = .idle

        case .chat(let reply):
            appendAssistant(reply)
            speak(reply)
        }
        if phase == .thinking { phase = .idle }
    }

    // MARK: - Helpers

    @discardableResult
    private func appendAssistant(_ text: String) -> UUID {
        let turn = ChatTurn(role: .assistant, text: text)
        turns.append(turn)
        return turn.id
    }

    private func updateTurn(id: UUID, text: String) {
        guard let index = turns.firstIndex(where: { $0.id == id }) else { return }
        turns[index].text = text
    }

    private func removeTurn(id: UUID) {
        turns.removeAll { $0.id == id }
    }

    private func speak(_ text: String) {
        phase = .speaking
        synthesizer.speak(text)
        Task {
            // Return to idle once speech finishes (polled; delegate also tracks).
            while synthesizer.isSpeaking {
                try? await Task.sleep(for: .milliseconds(200))
            }
            if phase == .speaking { phase = .idle }
        }
    }

    private func report(_ error: Error) {
        let message = error.localizedDescription
        appendAssistant(message)
        phase = .error(message)
    }

    func confirmPendingURLOpen() {
        guard let pending = pendingURLOpen else { return }
        pendingURLOpen = nil
        Task {
            let opened = await UIApplication.shared.open(pending.url)
            appendAssistant(opened ? pending.reply : "I couldn't open that link.")
            if opened { speak(pending.reply) } else { phase = .idle }
        }
    }

    func confirmPendingForget() {
        guard let pending = pendingForget else { return }
        pendingForget = nil
        let count = memory.forget(ids: pending.ids)
        let answer = count > 0
            ? "Forgot \(count) memor\(count == 1 ? "y" : "ies") about \(pending.query)."
            : "I couldn't delete those memories — nothing was removed."
        appendAssistant(answer)
        speak(answer)
    }

    func confirmPendingModelAction() {
        guard let pending = pendingModelAction else { return }
        pendingModelAction = nil
        Task { await execute(pending.action, source: .modelConfirmed) }
    }

    /// Plain-text transcript for the share sheet (export). Generated
    /// locally; where it goes is entirely the user's choice.
    var exportText: String {
        let formatter = DateFormatter()
        formatter.dateStyle = .medium
        formatter.timeStyle = .short
        var lines = ["Vaaniq conversation — \(formatter.string(from: Date()))", ""]
        for turn in turns {
            lines.append("\(turn.role == .user ? "You" : "Vaaniq"): \(turn.text)")
        }
        return lines.joined(separator: "\n")
    }

    func clearConversation() {
        generationTask?.cancel()
        synthesizer.stop()
        turns.removeAll()
        phase = .idle
    }
}
