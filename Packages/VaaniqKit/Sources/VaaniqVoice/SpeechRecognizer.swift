import Combine
import AVFoundation
import Foundation
import Speech

/// Push-to-talk speech recognition using Apple's Speech framework.
/// On-device recognition is requested whenever the device supports it,
/// so audio stays on the phone. No wake word / background listening:
/// iOS reserves that for Siri, for every app.
@MainActor
public final class SpeechRecognizer: ObservableObject {
    public enum State: Equatable {
        case idle
        case requestingPermission
        case listening
        case denied(String)
    }

    @Published public private(set) var state: State = .idle
    @Published public private(set) var transcript: String = ""
    /// Normalised mic level 0...1, drives the waveform/orb animation.
    @Published public private(set) var audioLevel: Float = 0

    /// Recognition locale, driven by Settings → Language.
    public var locale: Locale = Locale(identifier: "en-IN") {
        didSet {
            // Never swap the recognizer under a running task.
            guard !isListening else { return }
            // No silent fallback to a different language.
            recognizer = SFSpeechRecognizer(locale: locale)
        }
    }

    /// Called when recognition finishes on its own (final result or
    /// error) so the view model can submit instead of hanging in
    /// "listening" forever.
    public var onFinished: ((String) -> Void)?
    private var recognizer = SFSpeechRecognizer(locale: Locale(identifier: "en-IN"))
        ?? SFSpeechRecognizer()
    private let audioEngine = AVAudioEngine()
    private var request: SFSpeechAudioBufferRecognitionRequest?
    private var task: SFSpeechRecognitionTask?

    public var isListening: Bool { state == .listening }

    public init() {}

    public func requestPermissions() async -> Bool {
        state = .requestingPermission
        let speechStatus = await withCheckedContinuation { continuation in
            SFSpeechRecognizer.requestAuthorization { continuation.resume(returning: $0) }
        }
        guard speechStatus == .authorized else {
            state = .denied("Speech recognition permission denied. Enable it in Settings → Privacy.")
            return false
        }
        let micGranted = await AVAudioApplication.requestRecordPermission()
        guard micGranted else {
            state = .denied("Microphone permission denied. Enable it in Settings → Privacy.")
            return false
        }
        state = .idle
        return true
    }

    public func start() throws {
        guard let recognizer, recognizer.isAvailable else {
            throw NSError(domain: "Vaaniq", code: 1,
                          userInfo: [NSLocalizedDescriptionKey:
                            "Speech recognition isn't available for \(locale.identifier) right now. "
                            + "Download the language in iOS Settings or pick another in Vaaniq Settings."])
        }
        stop()
        transcript = ""

        // Privacy guarantee: on-device recognition is REQUIRED. If this
        // language has no on-device model on this iPhone, fail clearly
        // instead of silently sending audio to Apple's servers.
        guard recognizer.supportsOnDeviceRecognition else {
            throw NSError(domain: "Vaaniq", code: 2,
                          userInfo: [NSLocalizedDescriptionKey:
                            "On-device speech recognition isn't available for "
                            + "\(locale.identifier) on this iPhone. Vaaniq never "
                            + "sends your voice to a server — download the "
                            + "language in iOS Settings or type instead."])
        }
        let session = AVAudioSession.sharedInstance()
        try session.setCategory(.playAndRecord, mode: .measurement,
                                options: [.duckOthers, .defaultToSpeaker])
        try session.setActive(true, options: .notifyOthersOnDeactivation)
        let request = SFSpeechAudioBufferRecognitionRequest()
        request.shouldReportPartialResults = true
        request.requiresOnDeviceRecognition = true
        self.request = request

        let input = audioEngine.inputNode
        let format = input.outputFormat(forBus: 0)
        input.installTap(onBus: 0, bufferSize: 1024, format: format) { [weak self] buffer, _ in
            request.append(buffer)
            self?.updateLevel(from: buffer)
        }

        audioEngine.prepare()
        do {
            try audioEngine.start()
        } catch {
            // Remove the tap unconditionally: leaving it installed makes
            // the next start() double-install and crash (NSException).
            input.removeTap(onBus: 0)
            try? session.setActive(false, options: .notifyOthersOnDeactivation)
            throw error
        }
        state = .listening

        task = recognizer.recognitionTask(with: request) { [weak self] result, error in
            Task { @MainActor in
                guard let self else { return }
                if let result {
                    self.transcript = result.bestTranscription.formattedString
                }
                if error != nil || (result?.isFinal ?? false) {
                    if self.state == .listening {
                        let final = self.stop()
                        self.onFinished?(final)
                    }
                }
            }
        }
    }

    /// Stops listening and returns the final transcript.
    @discardableResult
    public func stop() -> String {
        if audioEngine.isRunning { audioEngine.stop() }
        // Unconditional: a tap left from a failed start crashes retry.
        audioEngine.inputNode.removeTap(onBus: 0)
        request?.endAudio()
        task?.finish()
        request = nil
        task = nil
        audioLevel = 0
        if state == .listening { state = .idle }
        try? AVAudioSession.sharedInstance().setActive(
            false, options: .notifyOthersOnDeactivation)
        return transcript.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    /// Stop and wait briefly for the final transcription so the last
    /// words aren't dropped.
    public func stopAndFinalize() async -> String {
        let partial = transcript
        _ = stop()
        // The recognition task may deliver a final result shortly
        // after endAudio; give it a short window.
        for _ in 0..<10 {
            try? await Task.sleep(for: .milliseconds(100))
            if transcript != partial { break }
        }
        return transcript.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private nonisolated func updateLevel(from buffer: AVAudioPCMBuffer) {
        guard let channel = buffer.floatChannelData?[0] else { return }
        let frames = Int(buffer.frameLength)
        guard frames > 0 else { return }
        var sum: Float = 0
        for i in 0..<frames { sum += channel[i] * channel[i] }
        let rms = sqrt(sum / Float(frames))
        let level = min(1, max(0, (20 * log10(max(rms, 0.000_01)) + 50) / 50))
        Task { @MainActor in self.audioLevel = level }
    }
}
