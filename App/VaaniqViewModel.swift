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

    private let engine = LlamaEngine()
    private let eventKit = EventKitService()
    private var generationTask: Task<Void, Never>?
    private var engineLoaded = false

    var coreVersion: String { VaaniqCore.version }

    // MARK: - Lifecycle

    func onAppear() {
        modelManager.refreshState()
        if UserDefaults.standard.bool(forKey: VaaniqLaunchFlag.startListening) {
            UserDefaults.standard.set(false, forKey: VaaniqLaunchFlag.startListening)
            startListeningFromShortcut()
        }
        Task { await ensureEngineLoaded() }
    }

    func startListeningFromShortcut() {
        Task {
            // Give the UI a beat to appear before grabbing the mic.
            try? await Task.sleep(for: .milliseconds(400))
            await toggleListening()
        }
    }

    private func ensureEngineLoaded() async {
        guard modelManager.isReady, !engineLoaded else { return }
        do {
            try await engine.load(modelPath: modelManager.modelURLOnDisk.path)
            engineLoaded = true
        } catch {
            phase = .error(error.localizedDescription)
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

    func deleteModel() {
        Task {
            await engine.unload()
            engineLoaded = false
            modelManager.deleteModel()
        }
    }

    // MARK: - Listening

    func toggleListening() async {
        if recognizer.isListening {
            let text = recognizer.stop()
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
        turns.append(ChatTurn(role: .user, text: userText))
        phase = .thinking

        // Fast path: deterministic Rust keyword parsing handles the basic
        // tasks instantly and reliably, even before/without the model.
        let keywordAction = VaaniqCore.parse(userText)
        let isBasicTask: Bool = {
            switch keywordAction {
            case .chat: return false
            default: return true
            }
        }()

        if isBasicTask {
            await execute(keywordAction)
            return
        }

        guard modelManager.isReady else {
            let reply = "I need my brain first — download the Qwen model below, then ask me anything."
            appendAssistant(reply)
            speak(reply)
            return
        }
        await ensureEngineLoaded()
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
        let prompt = PromptBuilder.build(history: Array(history), userInput: userText)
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
            // Model proposed; Rust validates before anything happens.
            let action = VaaniqCore.parse(raw)
            if case .chat = action {
                updateTurn(id: bubbleID, text: action.spokenReply)
                speak(action.spokenReply)
            } else {
                removeTurn(id: bubbleID)
                await execute(action)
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

    private func execute(_ action: VaaniqAction) async {
        switch action {
        case .sendEmail(let to, let subject, let body, let reply):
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
            appendAssistant(reply)
            speak(reply)
            await UIApplication.shared.open(url)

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

    func clearConversation() {
        generationTask?.cancel()
        synthesizer.stop()
        turns.removeAll()
        phase = .idle
    }
}
