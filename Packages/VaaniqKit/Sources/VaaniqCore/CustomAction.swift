import Combine
import Foundation

/// A user-defined voice command: "When I say X, do Y".
/// This is Vaaniq's headline differentiator — the assistant is
/// *customizable* by its owner, not fixed by a vendor. Rules are stored
/// on-device only and matched by the Rust core before keyword parsing
/// and before the LLM, so they are instant, offline, and deterministic.
///
/// `{input}` inside `value`/`reply` is replaced by the words spoken
/// after the trigger (percent-encoded inside URLs by the Rust core).
public struct CustomAction: Identifiable, Codable, Equatable {
    public enum Kind: String, Codable, CaseIterable {
        case openURL = "open_url"
        case runShortcut = "run_shortcut"
        case speak
        case createReminder = "create_reminder"

        public var displayName: String {
            switch self {
            case .openURL: return "Open URL / app"
            case .runShortcut: return "Run Shortcut"
            case .speak: return "Speak text"
            case .createReminder: return "Create reminder"
            }
        }

        public var valueHint: String {
            switch self {
            case .openURL: return "https://example.com  or  whatsapp://"
            case .runShortcut: return "Exact Shortcut name, e.g. Movie Mode"
            case .speak: return "Text Vaaniq should say"
            case .createReminder: return "Reminder title"
            }
        }
    }

    public var id: UUID
    /// Phrase the user says, e.g. "movie mode" or "search for".
    public var trigger: String
    public var kind: Kind
    /// URL / Shortcut name / spoken text / reminder title.
    public var value: String
    /// Optional spoken confirmation; empty = default.
    public var reply: String
    public var isEnabled: Bool

    public init(id: UUID = UUID(), trigger: String, kind: Kind,
                value: String, reply: String = "", isEnabled: Bool = true) {
        self.id = id
        self.trigger = trigger
        self.kind = kind
        self.value = value
        self.reply = reply
        self.isEnabled = isEnabled
    }

    /// Starter rules shown on first launch so the feature is discoverable.
    public static let starters: [CustomAction] = [
        // Disabled until the owner creates the Shortcut and enables it.
        CustomAction(trigger: "movie mode", kind: .runShortcut,
                     value: "Movie Mode", reply: "Movie mode on.",
                     isEnabled: false),
        // Disabled until owner opts in (sends spoken input to a search engine).
        CustomAction(trigger: "search for", kind: .openURL,
                     value: "https://duckduckgo.com/?q={input}",
                     reply: "Searching for {input}.", isEnabled: false),
        CustomAction(trigger: "who are you", kind: .speak,
                     value: "I am Vaaniq, your on-device assistant. I run entirely on this iPhone."),
    ]
}

/// On-device persistence for custom actions, AES-256-GCM sealed like
/// memory (rules can contain personal URLs/tokens): never plaintext,
/// never leaves the phone. Load failure never overwrites user rules.
@MainActor
public final class CustomActionStore: ObservableObject {
    @Published public private(set) var actions: [CustomAction] = []
    @Published public private(set) var loadError: String?

    private let fileURL: URL
    private static let keychainAccount = "vaaniq.customactions.key.v1"
    public static let maxActions = 100

    public init(fileURL: URL? = nil) {
        if let fileURL {
            self.fileURL = fileURL
        } else {
            let base = FileManager.default
                .urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            self.fileURL = base.appendingPathComponent("vaaniq-custom-actions.sealed")
        }
        load()
    }

    private func load() {
        switch SecureStore.load(fileURL: fileURL,
                                keyAccount: Self.keychainAccount) {
        case .absent:
            // First launch only: seed starters. An existing-but-unreadable
            // file must never be seeded over (data loss).
            actions = CustomAction.starters
            save()
        case .loaded(let plain):
            if let decoded = try? JSONDecoder().decode(
                [CustomAction].self, from: plain) {
                actions = decoded
            } else {
                loadError = "Saved custom actions could not be decoded; "
                    + "they were left untouched."
            }
        case .unreadable(let message):
            loadError = message
            actions = []
        }
    }

    @discardableResult
    private func save() -> Bool {
        guard loadError == nil,
              let plain = try? JSONEncoder().encode(actions)
        else { return false }
        return SecureStore.save(plain, fileURL: fileURL,
                                keyAccount: Self.keychainAccount)
    }

    @discardableResult
    public func add(_ action: CustomAction) -> Bool {
        guard actions.count < Self.maxActions else { return false }
        actions.append(action)
        if !save() {
            actions.removeAll { $0.id == action.id }
            return false
        }
        return true
    }

    @discardableResult
    public func update(_ action: CustomAction) -> Bool {
        guard let index = actions.firstIndex(where: { $0.id == action.id })
        else { return false }
        let backup = actions
        actions[index] = action
        if !save() { actions = backup; return false }
        return true
    }

    @discardableResult
    public func delete(at offsets: IndexSet) -> Bool {
        let backup = actions
        // Foundation-only removal (remove(atOffsets:) is a SwiftUI
        // extension; Core must not depend on SwiftUI). Descending
        // order keeps earlier indices valid while removing.
        for index in offsets.sorted(by: >) where actions.indices.contains(index) {
            actions.remove(at: index)
        }
        if !save() { actions = backup; return false }
        return true
    }

    @discardableResult
    public func delete(id: UUID) -> Bool {
        let backup = actions
        actions.removeAll { $0.id == id }
        if !save() { actions = backup; return false }
        return true
    }

    @discardableResult
    public func resetUnreadable() -> Bool {
        let destroyed = SecureStore.destroy(
            fileURL: fileURL, keyAccount: Self.keychainAccount)
        if destroyed {
            actions = CustomAction.starters
            loadError = nil
            save()
        }
        return destroyed
    }

    /// JSON handed to the Rust matcher (enabled rules only).
    public var rulesJSON: String {
        let rules: [[String: String]] = actions
            .filter(\.isEnabled)
            .map {
                ["trigger": $0.trigger, "kind": $0.kind.rawValue,
                 "value": $0.value, "reply": $0.reply]
            }
        guard let data = try? JSONSerialization.data(withJSONObject: rules),
              let json = String(data: data, encoding: .utf8)
        else { return "[]" }
        return json
    }

    /// Editor validation mirroring the Rust matcher: trigger must
    /// normalise to something matchable, duplicates/reserved phrases
    /// and sensitive URL schemes are rejected before saving.
    public func validationError(for candidate: CustomAction) -> String? {
        var trigger = candidate.trigger
            .lowercased()
            .components(separatedBy: CharacterSet.alphanumerics.inverted)
            .filter { !$0.isEmpty }
            .joined(separator: " ")
        // Mirror Rust filler stripping so "please forget" can't hijack.
        for filler in ["hey vaaniq ", "vaaniq ", "please "] {
            while trigger.hasPrefix(filler) {
                trigger = String(trigger.dropFirst(filler.count))
            }
        }
        if trigger.count < 3 {
            return "Trigger is too short — use at least 3 characters."
        }
        let reserved = ["remember", "forget", "recall", "remind me",
                        "open", "email", "schedule"]
        if reserved.contains(trigger) {
            return "\"\(trigger)\" is a built-in command; pick another trigger."
        }
        if actions.contains(where: {
            $0.id != candidate.id
                && $0.trigger.lowercased()
                    .components(separatedBy: CharacterSet.alphanumerics.inverted)
                    .filter { !$0.isEmpty }.joined(separator: " ") == trigger
        }) {
            return "Another custom action already uses this trigger."
        }
        if candidate.kind == .openURL {
            let value = candidate.value
                .trimmingCharacters(in: .whitespaces).lowercased()
            let blocked = ["file:", "javascript:", "data:", "blob:",
                           "about:", "upi:", "sms:", "tel:", "telprompt:",
                           "prefs:", "app-prefs:", "vaaniq:", "facetime:",
                           "facetime-audio:", "mailto:", "imessage:",
                           "itms-services:", "workflow:"]
            if blocked.contains(where: { value.hasPrefix($0) }) {
                return "That URL scheme is blocked for safety."
            }
            if value.contains("{input}") && !value.hasPrefix("https://") {
                return "{input} is only allowed inside an https:// URL."
            }
        }
        return nil
    }
}
