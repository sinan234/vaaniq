import VaaniqActions
import VaaniqCore
import VaaniqInference
import VaaniqVoice
import SwiftUI

/// Dark, Vaaniq-style UI: a reactive orb (listening / thinking / speaking),
/// streaming transcript, push-to-talk, and typed fallback.
struct ContentView: View {
    @EnvironmentObject private var vm: VaaniqViewModel
    @Environment(\.scenePhase) private var scenePhase
    @State private var showClearConfirm = false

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
            .confirmationDialog("Clear conversation history?",
                                isPresented: $showClearConfirm,
                                titleVisibility: .visible) {
                Button("Clear history", role: .destructive) {
                    vm.clearConversation()
                }
                Button("Cancel", role: .cancel) {}
            }
            .alert("Open this link?",
                   isPresented: Binding(
                       get: { vm.pendingURLOpen != nil },
                       set: { if !$0 { vm.pendingURLOpen = nil } })) {
                Button("Open") { vm.confirmPendingURLOpen() }
                Button("Cancel", role: .cancel) { vm.pendingURLOpen = nil }
            } message: {
                Text(vm.pendingURLOpen?.url.absoluteString ?? "")
            }
            .alert("Confirm action",
                   isPresented: Binding(
                       get: { vm.pendingModelAction != nil },
                       set: { if !$0 { vm.pendingModelAction = nil } })) {
                Button("Do it") { vm.confirmPendingModelAction() }
                Button("Cancel", role: .cancel) { vm.pendingModelAction = nil }
            } message: {
                Text(vm.pendingModelAction?.summary ?? "")
            }
            .alert("Forget memories?",
                   isPresented: Binding(
                       get: { vm.pendingForget != nil },
                       set: { if !$0 { vm.pendingForget = nil } })) {
                Button("Forget", role: .destructive) { vm.confirmPendingForget() }
                Button("Cancel", role: .cancel) { vm.pendingForget = nil }
            } message: {
                if let pending = vm.pendingForget {
                    Text("Delete: " + pending.texts.prefix(5).joined(separator: "; ") + "\nThis cannot be undone.")
                }
            }
            .overlay {
                // Privacy blur in the app switcher.
                if scenePhase != .active {
                    ZStack {
                        Color.black.ignoresSafeArea()
                        Text("VAANIQ")
                            .font(.system(size: 22, weight: .bold, design: .rounded))
                            .tracking(4)
                            .foregroundStyle(.cyan)
                    }
                }
            }
            .onAppear { vm.onAppear() }
            .onChange(of: scenePhase) { _, newPhase in
                if newPhase == .active { vm.consumeLaunchFlag() }
            }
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
                if !vm.turns.isEmpty {
                    ShareLink(item: vm.exportText) {
                        Image(systemName: "square.and.arrow.up")
                            .foregroundStyle(.white.opacity(0.7))
                    }
                    .accessibilityLabel("Export conversation")
                    Button { showClearConfirm = true } label: {
                        Image(systemName: "trash")
                            .foregroundStyle(.white.opacity(0.7))
                    }
                    .accessibilityLabel("Clear history")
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
            if vm.micArmed { return "Tap the mic to talk" }
            return vm.modelManager.isReady
                ? "On-device · \(vm.modelManager.selected.displayName) · core v\(vm.coreVersion)"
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
                                "“Movie mode”  (your custom action)",
                                "“Remember that my car is KL 13 AB 1234”",
                                "“What did I tell you about my car?”",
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
                Text("Download \(vm.modelManager.selected.displayName) (\(vm.modelManager.selected.sizeLabel)) once, then Vaaniq thinks fully offline.")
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
