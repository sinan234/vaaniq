import Combine
import AVFoundation
import Foundation

/// Spoken replies via AVSpeechSynthesizer (system voice, zero extra MB,
/// works offline). Picks the best-quality voice for the chosen language.
@MainActor
public final class SpeechSynthesizer: NSObject, ObservableObject {
    @Published public private(set) var isSpeaking = false

    /// Reply language (BCP-47), driven by Settings → Language.
    public var language: String = "en-IN"

    private let synthesizer = AVSpeechSynthesizer()
    private var currentUtterance: AVSpeechUtterance?

    public override init() {
        super.init()
        synthesizer.delegate = self
    }

    public func speak(_ text: String) {
        let cleaned = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleaned.isEmpty else { return }
        synthesizer.stopSpeaking(at: .immediate)

        try? AVAudioSession.sharedInstance().setCategory(
            .playback, mode: .spokenAudio, options: [.duckOthers])
        try? AVAudioSession.sharedInstance().setActive(true)

        // Set synchronously: polling didStart races and can end the
        // "speaking" phase before speech begins.
        isSpeaking = true
        let utterance = AVSpeechUtterance(string: cleaned)
        currentUtterance = utterance
        utterance.voice = Self.bestVoice(language: language)
        utterance.rate = AVSpeechUtteranceDefaultSpeechRate * 1.02
        utterance.pitchMultiplier = 0.95
        synthesizer.speak(utterance)
    }

    public func stop() {
        currentUtterance = nil
        synthesizer.stopSpeaking(at: .immediate)
        isSpeaking = false
        try? AVAudioSession.sharedInstance().setActive(
            false, options: .notifyOthersOnDeactivation)
    }

    private static func bestVoice(language: String) -> AVSpeechSynthesisVoice? {
        let prefix = String(language.prefix(2))
        let voices = AVSpeechSynthesisVoice.speechVoices()
            .filter { $0.language.hasPrefix(prefix) }
        // Prefer premium/enhanced quality in the exact locale, then any
        // voice for the language, then Indian/US English as a last resort.
        // Exact locale beats quality tier (en-IN enhanced > en-US premium).
        // Explicit types + broken sub-expressions: the chained ?? with
        // implicit-member enum comparisons exceeded the type-checker's
        // reasonable-time budget (CI #108).
        let premium: AVSpeechSynthesisVoiceQuality = .premium
        let enhanced: AVSpeechSynthesisVoiceQuality = .enhanced
        let exactPremium: AVSpeechSynthesisVoice? = voices.first { (voice: AVSpeechSynthesisVoice) -> Bool in
            voice.quality == premium && voice.language == language
        }
        if let exactPremium { return exactPremium }
        let exactEnhanced: AVSpeechSynthesisVoice? = voices.first { (voice: AVSpeechSynthesisVoice) -> Bool in
            voice.quality == enhanced && voice.language == language
        }
        if let exactEnhanced { return exactEnhanced }
        let exact: AVSpeechSynthesisVoice? = voices.first { (voice: AVSpeechSynthesisVoice) -> Bool in
            voice.language == language
        }
        if let exact { return exact }
        let anyPremium: AVSpeechSynthesisVoice? = voices.first { (voice: AVSpeechSynthesisVoice) -> Bool in
            voice.quality == premium
        }
        if let anyPremium { return anyPremium }
        let anyEnhanced: AVSpeechSynthesisVoice? = voices.first { (voice: AVSpeechSynthesisVoice) -> Bool in
            voice.quality == enhanced
        }
        if let anyEnhanced { return anyEnhanced }
        if let first: AVSpeechSynthesisVoice = voices.first { return first }
        if let byLanguage = AVSpeechSynthesisVoice(language: language) { return byLanguage }
        if let indian = AVSpeechSynthesisVoice(language: "en-IN") { return indian }
        return AVSpeechSynthesisVoice(language: "en-US")
    }
}

extension SpeechSynthesizer: AVSpeechSynthesizerDelegate {
    public nonisolated func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer,
                                       didStart utterance: AVSpeechUtterance) {
        Task { @MainActor in
            guard utterance === self.currentUtterance else { return }
            self.isSpeaking = true
        }
    }

    public nonisolated func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer,
                                       didFinish utterance: AVSpeechUtterance) {
        Task { @MainActor in
            guard utterance === self.currentUtterance else { return }
            self.currentUtterance = nil
            self.isSpeaking = false
            try? AVAudioSession.sharedInstance().setActive(
                false, options: .notifyOthersOnDeactivation)
        }
    }

    public nonisolated func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer,
                                       didCancel utterance: AVSpeechUtterance) {
        Task { @MainActor in
            guard utterance === self.currentUtterance else { return }
            self.currentUtterance = nil
            self.isSpeaking = false
        }
    }
}
