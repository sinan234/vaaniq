import AppIntents
import Foundation

/// "Hey Siri, ask Vaaniq" / Action Button / Shortcuts entry point.
/// Opens the app with push-to-talk armed (one tap to record).
struct AskVaaniqIntent: AppIntent {
    static var title: LocalizedStringResource = "Ask Vaaniq"
    static var description = IntentDescription(
        "Open Vaaniq ready to listen for a voice command.")
    static var openAppWhenRun: Bool = true

    @MainActor
    func perform() async throws -> some IntentResult {
        // Timestamped flag; app arms the mic (never auto-records).
        VaaniqLaunchFlag.arm()
        return .result()
    }
}

enum VaaniqLaunchFlag {
    static let startListening = "vaaniq.startListeningOnLaunch"

    /// Timestamped so a stale flag can't arm the mic on a later
    /// unrelated launch.
    static func arm() {
        UserDefaults.standard.set(Date().timeIntervalSince1970,
                                  forKey: startListening)
    }

    static func consume() -> Bool {
        let armedAt = UserDefaults.standard.double(forKey: startListening)
        UserDefaults.standard.removeObject(forKey: startListening)
        return armedAt > 0 && Date().timeIntervalSince1970 - armedAt < 30
    }
}

struct VaaniqShortcuts: AppShortcutsProvider {
    static var appShortcuts: [AppShortcut] {
        AppShortcut(
            intent: AskVaaniqIntent(),
            phrases: [
                "Ask \(.applicationName)",
                "Talk to \(.applicationName)",
                "Open \(.applicationName) and listen",
            ],
            shortTitle: "Ask Vaaniq",
            systemImageName: "waveform.circle.fill"
        )
    }
}
