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

    private let recognizer = SFSpeechRecognizer(locale: Locale(identifier: "en-IN"))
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
                          userInfo: [NSLocalizedDescriptionKey: "Speech recognition isn't available right now."])
        }
        stop()
        transcript = ""

        let session = AVAudioSession.sharedInstance()
        try session.setCategory(.playAndRecord, mode: .measurement,
                                options: [.duckOthers, .defaultToSpeaker])
        try session.setActive(true, options: .notifyOthersOnDeactivation)

        let request = SFSpeechAudioBufferRecognitionRequest()
        request.shouldReportPartialResults = true
        if recognizer.supportsOnDeviceRecognition {
            request.requiresOnDeviceRecognition = true
        }
        self.request = request

        let input = audioEngine.inputNode
        let format = input.outputFormat(forBus: 0)
        input.installTap(onBus: 0, bufferSize: 1024, format: format) { [weak self] buffer, _ in
            request.append(buffer)
            self?.updateLevel(from: buffer)
        }

        audioEngine.prepare()
        try audioEngine.start()
        state = .listening

        task = recognizer.recognitionTask(with: request) { [weak self] result, error in
            Task { @MainActor in
                guard let self else { return }
                if let result {
                    self.transcript = result.bestTranscription.formattedString
                }
                if error != nil || (result?.isFinal ?? false) {
                    if self.state == .listening { self.stop() }
                }
            }
        }
    }

    /// Stops listening and returns the final transcript.
    @discardableResult
    public func stop() -> String {
        if audioEngine.isRunning {
            audioEngine.stop()
            audioEngine.inputNode.removeTap(onBus: 0)
        }
        request?.endAudio()
        task?.cancel()
        request = nil
        task = nil
        audioLevel = 0
        if state == .listening { state = .idle }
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
