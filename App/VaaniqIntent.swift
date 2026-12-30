import AppIntents
import Foundation

/// "Hey Siri, ask Vaaniq" / Action Button / Shortcuts entry point.
/// Opens the app and starts listening immediately — the closest iOS
/// allows to a wake word for a third-party app.
struct AskVaaniqIntent: AppIntent {
    static var title: LocalizedStringResource = "Ask Vaaniq"
    static var description = IntentDescription(
        "Open Vaaniq and start listening for a voice command.")
    static var openAppWhenRun: Bool = true

    @MainActor
    func perform() async throws -> some IntentResult {
        // The app observes this flag on launch/foreground and starts
        // push-to-talk automatically. (Also reachable via vaaniq://listen.)
        UserDefaults.standard.set(true, forKey: VaaniqLaunchFlag.startListening)
        return .result()
    }
}

enum VaaniqLaunchFlag {
    static let startListening = "vaaniq.startListeningOnLaunch"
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
