import VaaniqActions
import VaaniqCore
import VaaniqInference
import VaaniqVoice
import SwiftUI

/// Dark, Vaaniq-style UI: a reactive orb (listening / thinking / speaking),
/// streaming transcript, push-to-talk, and typed fallback.
struct ContentView: View {
    @EnvironmentObject private var vm: VaaniqViewModel

    var body: some View {
        NavigationStack {
            ZStack {
                background
                VStack(spacing: 0) {
                    header
                    transcriptList
                    if !vm.modelManager.isReady {
                        modelDownloadCard
                    }
                    inputBar
                }
            }
            .navigationBarHidden(true)
            .sheet(item: $vm.mailDraft) { draft in
                if MailComposerView.canSendMail {
                    MailComposerView(to: draft.to, subject: draft.subject, body: draft.body) { _ in
                        vm.mailDraft = nil
                    }
                    .ignoresSafeArea()
                } else {
                    VStack(spacing: 16) {
                        Image(systemName: "envelope.badge")
                            .font(.largeTitle)
                        Text("No mail account is set up in Apple Mail on this iPhone, so I can't open a draft. Add your account in Settings → Mail, or connect Gmail (see README).")
                            .multilineTextAlignment(.center)
                        Button("Close") { vm.mailDraft = nil }
                    }
                    .padding()
                }
            }
            .sheet(isPresented: $vm.showInbox) {
                InboxView(gmail: vm.gmail)
            }
            .sheet(isPresented: $vm.showSettings) {
                SettingsView()
                    .environmentObject(vm)
            }
            .onAppear { vm.onAppear() }
        }
    }

    // MARK: - Pieces

    private var background: some View {
        LinearGradient(
            colors: [Color(red: 0.02, green: 0.04, blue: 0.10),
                     Color(red: 0.0, green: 0.10, blue: 0.18),
                     Color.black],
            startPoint: .top, endPoint: .bottom
        )
        .ignoresSafeArea()
    }

    private var header: some View {
        VStack(spacing: 10) {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text("VAANIQ")
                        .font(.system(size: 22, weight: .bold, design: .rounded))
                        .tracking(4)
                        .foregroundStyle(.cyan)
                    Text(statusText)
                        .font(.caption)
                        .foregroundStyle(.white.opacity(0.6))
                }
                Spacer()
                Button { vm.clearConversation() } label: {
                    Image(systemName: "trash")
                        .foregroundStyle(.white.opacity(0.7))
                }
                Button { vm.showSettings = true } label: {
                    Image(systemName: "gearshape")
                        .foregroundStyle(.white.opacity(0.7))
                }
            }
            VaaniqOrb(phase: vm.phase, level: vm.recognizer.audioLevel)
                .frame(height: 150)
            if vm.recognizer.isListening, !vm.recognizer.transcript.isEmpty {
                Text(vm.recognizer.transcript)
                    .font(.callout.italic())
                    .foregroundStyle(.white.opacity(0.85))
                    .multilineTextAlignment(.center)
                    .padding(.horizontal)
            }
        }
        .padding()
    }

    private var statusText: String {
        switch vm.phase {
        case .idle:
            return vm.modelManager.isReady
                ? "On-device · Qwen 0.5B · core v\(vm.coreVersion)"
                : "Basic commands ready · model not downloaded"
        case .listening: return "Listening… tap again to send"
        case .thinking: return "Thinking…"
        case .speaking: return "Speaking…"
        case .error(let message): return message
        }
    }

    private var transcriptList: some View {
        ScrollViewReader { proxy in
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 10) {
                    if vm.turns.isEmpty {
                        VStack(alignment: .leading, spacing: 8) {
                            Text("Try saying:")
                                .foregroundStyle(.white.opacity(0.5))
                            ForEach([
                                "“Remind me to call Aman tomorrow at 5 pm”",
                                "“Send an email to aman@example.com saying I'll be late”",
                                "“Check my email”",
                                "“Open GitHub”",
                                "“Explain recursion in one line”",
                            ], id: \.self) { example in
                                Text(example)
                                    .font(.callout)
                                    .foregroundStyle(.cyan.opacity(0.9))
                            }
                        }
                        .padding()
                    }
                    ForEach(vm.turns) { turn in
                        HStack {
                            if turn.role == .user { Spacer(minLength: 40) }
                            Text(turn.text.isEmpty ? "…" : turn.text)
                                .padding(12)
                                .background(
                                    turn.role == .user
                                        ? Color.cyan.opacity(0.25)
                                        : Color.white.opacity(0.10),
                                    in: RoundedRectangle(cornerRadius: 16)
                                )
                                .foregroundStyle(.white)
                            if turn.role == .assistant { Spacer(minLength: 40) }
                        }
                        .id(turn.id)
                    }
                }
                .padding(.horizontal)
            }
            .onChange(of: vm.turns) { _, turns in
                if let last = turns.last {
                    withAnimation { proxy.scrollTo(last.id, anchor: .bottom) }
                }
            }
        }
    }

    private var modelDownloadCard: some View {
        VStack(spacing: 10) {
            switch vm.modelManager.state {
            case .notDownloaded:
                Text("Download Qwen2.5-0.5B (469 MB) once, then Vaaniq thinks fully offline.")
                    .font(.callout)
                    .multilineTextAlignment(.center)
                Button {
                    vm.downloadModel()
                } label: {
                    Label("Download model", systemImage: "arrow.down.circle.fill")
                        .frame(maxWidth: .infinity)
                }
                .buttonStyle(.borderedProminent)
                .tint(.cyan)
            case .downloading(let progress):
                ProgressView(value: progress) {
                    Text("Downloading model… \(Int(progress * 100))%")
                        .font(.callout)
                }
                .tint(.cyan)
                Button("Cancel", role: .destructive) { vm.modelManager.cancelDownload() }
            case .failed(let message):
                Text(message)
                    .font(.callout)
                    .foregroundStyle(.red)
                    .multilineTextAlignment(.center)
                Button("Try again") { vm.downloadModel() }
                    .buttonStyle(.borderedProminent)
                    .tint(.cyan)
            case .ready:
                EmptyView()
            }
        }
        .padding()
        .background(Color.white.opacity(0.06), in: RoundedRectangle(cornerRadius: 16))
        .padding(.horizontal)
        .padding(.bottom, 8)
    }

    private var inputBar: some View {
        HStack(spacing: 12) {
            TextField("Type to Vaaniq…", text: $vm.typedInput)
                .textFieldStyle(.plain)
                .padding(12)
                .background(Color.white.opacity(0.08), in: Capsule())
                .foregroundStyle(.white)
                .onSubmit { vm.submitTyped() }

            if !vm.typedInput.isEmpty {
                Button { vm.submitTyped() } label: {
                    Image(systemName: "arrow.up.circle.fill")
                        .font(.system(size: 36))
                        .foregroundStyle(.cyan)
                }
            }

            Button {
                Task { await vm.toggleListening() }
            } label: {
                ZStack {
                    Circle()
                        .fill(vm.recognizer.isListening ? Color.red : Color.cyan)
                        .frame(width: 58, height: 58)
                        .shadow(color: .cyan.opacity(0.6), radius: vm.recognizer.isListening ? 18 : 8)
                    Image(systemName: vm.recognizer.isListening ? "stop.fill" : "mic.fill")
                        .font(.system(size: 24, weight: .semibold))
                        .foregroundStyle(.black)
                }
            }
            .accessibilityLabel(vm.recognizer.isListening ? "Stop and send" : "Talk to Vaaniq")
        }
        .padding()
    }
}

/// Animated orb: pulses with mic level while listening, spins a ring while
/// thinking, breathes while speaking.
struct VaaniqOrb: View {
    let phase: VaaniqViewModel.Phase
    let level: Float
    @State private var rotation: Double = 0
    @State private var breathe = false

    var body: some View {
        ZStack {
            ForEach(0..<3, id: \.self) { ring in
                Circle()
                    .stroke(
                        AngularGradient(
                            colors: [.cyan.opacity(0.0), .cyan.opacity(0.8), .blue.opacity(0.2), .cyan.opacity(0.0)],
                            center: .center),
                        lineWidth: 2
                    )
                    .frame(width: 90 + CGFloat(ring) * 26, height: 90 + CGFloat(ring) * 26)
                    .rotationEffect(.degrees(rotation * (ring % 2 == 0 ? 1 : -0.6) + Double(ring) * 40))
            }
            Circle()
                .fill(
                    RadialGradient(
                        colors: [.white, .cyan, .blue.opacity(0.4), .clear],
                        center: .center, startRadius: 2, endRadius: 55)
                )
                .frame(width: 84, height: 84)
                .scaleEffect(scale)
                .animation(.easeOut(duration: 0.12), value: level)
                .animation(.easeInOut(duration: 1.2).repeatForever(autoreverses: true), value: breathe)
        }
        .onAppear {
            breathe = true
            withAnimation(.linear(duration: 14).repeatForever(autoreverses: false)) {
                rotation = 360
            }
        }
    }

    private var scale: CGFloat {
        switch phase {
        case .listening: return 1 + CGFloat(level) * 0.45
        case .thinking: return breathe ? 1.08 : 0.96
        case .speaking: return breathe ? 1.15 : 1.0
        default: return breathe ? 1.03 : 0.99
        }
    }
}

struct SettingsView: View {
    @EnvironmentObject private var vm: VaaniqViewModel
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            List {
                Section("Model") {
                    LabeledContent("Model", value: "Qwen2.5-0.5B-Instruct Q4_K_M")
                    LabeledContent("Size on disk", value: "469 MB")
                    LabeledContent("Status", value: vm.modelManager.isReady ? "Downloaded" : "Not downloaded")
                    if vm.modelManager.isReady {
                        Button("Delete model", role: .destructive) { vm.deleteModel() }
                    }
                }
                Section("Core") {
                    LabeledContent("Rust vaaniq-core", value: "v\(vm.coreVersion)")
                    LabeledContent("Inference", value: "llama.cpp · Metal · offline")
                }
                Section("Gmail") {
                    LabeledContent("Status", value: vm.gmail.isConnected ? "Connected" : "Not connected")
                    if vm.gmail.isConnected {
                        Button("Disconnect Gmail", role: .destructive) { vm.gmail.disconnect() }
                    } else {
                        Text("Reading email needs the Gmail API (Apple Mail can't be read by apps). Setup steps are in the project README.")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                }
                Section("Security") {
                    Toggle("Require Face ID for email", isOn: Binding(
                        get: { BiometricGate.isEnabled },
                        set: { UserDefaults.standard.set($0, forKey: BiometricGate.settingKey) }
                    ))
                    if EnvironmentIntegrity.isLikelyJailbroken {
                        Label("This device looks jailbroken. Vaaniq still runs, but no app can guarantee security here.",
                              systemImage: "exclamationmark.shield")
                            .font(.footnote)
                            .foregroundStyle(.orange)
                    }
                }
                Section("About") {
                    Text("Vaaniq runs entirely on this iPhone after the one-time model download. No account, no cloud, no background listening — open the app or use the Action Button / “Ask Vaaniq” shortcut.")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
            }
            .navigationTitle("Settings")
            .toolbar {
                Button("Done") { dismiss() }
            }
        }
    }
}
