import VaaniqActions
import VaaniqCore
import VaaniqInference
import SwiftUI

/// Settings: language, model picker, custom actions, memory, security.
/// Everything here is stored on-device only.
struct SettingsView: View {
    @EnvironmentObject private var vm: VaaniqViewModel
    @Environment(\.dismiss) private var dismiss
    @State private var showClearHistoryConfirm = false
    @State private var sensitiveUnlocked = false

    private var sensitiveLocked: Bool {
        BiometricGate.isEnabled && !sensitiveUnlocked
    }

    var body: some View {
        NavigationStack {
            List {
                Section("Language") {
                    Picker("Listen & reply in", selection: $vm.language) {
                        ForEach(VaaniqLanguage.allCases) { language in
                            Text(language.displayName).tag(language)
                        }
                    }
                    Text("Drives speech recognition, spoken replies, and the "
                         + "assistant's reply language. On-device voice "
                         + "availability depends on your iPhone.")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }

                Section("Custom Actions") {
                    if let error = vm.customActions.loadError {
                        Label(error, systemImage: "exclamationmark.triangle")
                            .font(.footnote).foregroundStyle(.orange)
                        Button("Reset unreadable custom actions", role: .destructive) {
                            _ = vm.customActions.resetUnreadable()
                        }
                        .disabled(sensitiveLocked)
                    }
                    NavigationLink {
                        CustomActionsView(store: vm.customActions)
                    } label: {
                        Label("When I say… do… (\(vm.customActions.actions.count))",
                              systemImage: "wand.and.stars")
                    }
                    .disabled(sensitiveLocked)
                    if sensitiveLocked {
                        Button("Unlock with Face ID") { unlockSensitive() }
                    }
                    Text("Your own voice commands — open apps/URLs, run "
                         + "Shortcuts, speak text, set reminders. Matched "
                         + "instantly on-device, before the AI model.")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }

                Section("Memory") {
                    if let error = vm.memory.loadError {
                        Label(error, systemImage: "exclamationmark.triangle")
                            .font(.footnote).foregroundStyle(.orange)
                        Button("Reset unreadable memory", role: .destructive) {
                            _ = vm.memory.resetUnreadable()
                        }
                        .disabled(sensitiveLocked)
                    }
                    NavigationLink {
                        MemoriesView(store: vm.memory)
                    } label: {
                        Label("Saved memories (\(vm.memory.memories.count))",
                              systemImage: "brain.head.profile")
                    }
                    .disabled(sensitiveLocked)
                    Text("Say “remember that…” and Vaaniq keeps it encrypted "
                         + "on this iPhone only. Ask “what did I tell you "
                         + "about…” or “forget…” anytime.")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }

                Section("Model") {
                    ForEach(ModelCatalog.all) { option in
                        modelRow(option)
                    }
                    if case .downloading(let progress) = vm.modelManager.state {
                        ProgressView(value: progress) {
                            Text("Downloading… \(Int(progress * 100))%")
                        }
                        Button("Cancel download", role: .destructive) {
                            vm.modelManager.cancelDownload()
                        }
                    }
                }

                Section("Conversation") {
                    if !vm.turns.isEmpty {
                        ShareLink(item: vm.exportText) {
                            Label("Export / share conversation",
                                  systemImage: "square.and.arrow.up")
                        }
                        Text("Export is plain text and may include things "
                             + "you asked Vaaniq to remember. Share carefully.")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                        Button("Clear history", role: .destructive) {
                            showClearHistoryConfirm = true
                        }
                    } else {
                        Text("No conversation yet.")
                            .foregroundStyle(.secondary)
                    }
                }

                Section("Core") {
                    LabeledContent("Rust vaaniq-core", value: "v\(vm.coreVersion)")
                    LabeledContent("Inference", value: "llama.cpp · Metal · offline")
                }

                Section("Gmail") {
                    LabeledContent("Status",
                                   value: vm.gmail.isConnected ? "Connected" : "Not connected")
                    if vm.gmail.isConnected {
                        Button("Disconnect Gmail", role: .destructive) {
                            vm.gmail.disconnect()
                        }
                    } else {
                        Text("Reading email needs the Gmail API (Apple Mail "
                             + "can't be read by apps). Setup steps are in "
                             + "the project README.")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                }

                Section("Security") {
                    Toggle("Require Face ID for email, memory & custom actions", isOn: Binding(
                        get: { BiometricGate.isEnabled },
                        set: { newValue in
                            if newValue {
                                UserDefaults.standard.set(true, forKey: BiometricGate.settingKey)
                            } else {
                                // Disabling the gate requires authentication.
                                Task {
                                    if await BiometricGate.authorize(
                                        reason: "Confirm it's you to turn off Face ID protection") {
                                        UserDefaults.standard.set(false, forKey: BiometricGate.settingKey)
                                        sensitiveUnlocked = false
                                    }
                                }
                            }
                        }
                    ))
                    LabeledContent("Debugger attached",
                                   value: EnvironmentIntegrity.isDebuggerAttached ? "Yes" : "No")
                    if EnvironmentIntegrity.isLikelyJailbroken {
                        Label("This device looks jailbroken. Vaaniq still "
                              + "runs, but no app can guarantee security here.",
                              systemImage: "exclamationmark.shield")
                            .font(.footnote)
                            .foregroundStyle(.orange)
                    }
                }

                Section("About") {
                    Text("Vaaniq runs entirely on this iPhone after the "
                         + "one-time model download. No account, no cloud, "
                         + "no background listening — open the app, tap the "
                         + "widget, or use the Action Button / “Ask Vaaniq” "
                         + "shortcut.")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
            }
            .navigationTitle("Settings")
            .toolbar {
                Button("Done") { dismiss() }
            }
            .confirmationDialog("Clear conversation history?",
                                isPresented: $showClearHistoryConfirm,
                                titleVisibility: .visible) {
                Button("Clear history", role: .destructive) {
                    vm.clearConversation()
                }
                Button("Cancel", role: .cancel) {}
            } message: {
                Text("This removes the current transcript from the app. "
                     + "Saved memories are not affected.")
            }
        }
    }

    private func unlockSensitive() {
        Task {
            sensitiveUnlocked = await BiometricGate.authorize(
                reason: "Confirm it's you to view memory and custom actions")
        }
    }

    @ViewBuilder
    private func modelRow(_ option: ModelOption) -> some View {
        let isSelected = vm.modelManager.selected.id == option.id
        let downloaded = vm.modelManager.isDownloaded(option)
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Button {
                    vm.selectModel(option)
                } label: {
                    HStack {
                        Image(systemName: isSelected
                              ? "largecircle.fill.circle" : "circle")
                            .foregroundStyle(isSelected ? .cyan : .secondary)
                        Text(option.displayName)
                            .foregroundStyle(.primary)
                    }
                }
                Spacer()
                if downloaded {
                    Text("Downloaded")
                        .font(.caption)
                        .foregroundStyle(.green)
                }
            }
            Text(option.detail)
                .font(.footnote)
                .foregroundStyle(.secondary)
            Text("\(option.sizeLabel) · \(option.ramLabel)"
                 + (option.isPinned ? " · SHA-256 verified" : " · integrity pin pending"))
                .font(.caption)
                .foregroundStyle(.secondary)
            HStack {
                if isSelected, !downloaded {
                    Button("Download") { vm.downloadModel() }
                        .buttonStyle(.borderedProminent)
                        .tint(.cyan)
                }
                if downloaded {
                    Button("Delete", role: .destructive) {
                        vm.deleteModel(option)
                    }
                }
            }
        }
        .padding(.vertical, 4)
    }
}

/// List + editor for user-defined "when I say X, do Y" rules.
struct CustomActionsView: View {
    @ObservedObject var store: CustomActionStore
    @State private var saveFailed = false
    @State private var editing: CustomAction?

    var body: some View {
        List {
            Section {
                Text("Say the trigger phrase and Vaaniq does the action "
                     + "instantly — no model, no cloud. Use {input} for the "
                     + "words after the trigger, e.g. trigger “search for” "
                     + "with value https://duckduckgo.com/?q={input}.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
            ForEach(store.actions) { action in
                Button {
                    editing = action
                } label: {
                    VStack(alignment: .leading, spacing: 4) {
                        Text("“\(action.trigger)”")
                            .font(.headline)
                            .foregroundStyle(.primary)
                        Text("\(action.kind.displayName): \(action.value)")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .lineLimit(2)
                    }
                }
                .swipeActions {
                    Button(role: .destructive) {
                        store.delete(id: action.id)
                    } label: {
                        Label("Delete", systemImage: "trash")
                    }
                }
            }
            .onDelete { store.delete(at: $0) }
        }
        .navigationTitle("Custom Actions")
        .toolbar {
            ToolbarItem(placement: .primaryAction) {
                Button {
                    editing = CustomAction(trigger: "", kind: .openURL, value: "")
                } label: {
                    Image(systemName: "plus")
                }
                .accessibilityLabel("Add custom action")
            }
            ToolbarItem(placement: .navigationBarLeading) {
                EditButton()
            }
        }
        .sheet(item: $editing) { action in
            CustomActionEditor(action: action, store: store) { saved in
                if store.actions.contains(where: { $0.id == saved.id }) {
                    return store.update(saved)
                }
                return store.add(saved)
            }
        }
    }
}

struct CustomActionEditor: View {
    @Environment(\.dismiss) private var dismiss
    @State private var draft: CustomAction
    @ObservedObject var store: CustomActionStore
    @State private var saveFailed = false
    let onSave: (CustomAction) -> Bool

    init(action: CustomAction, store: CustomActionStore,
         onSave: @escaping (CustomAction) -> Bool) {
        _draft = State(initialValue: action)
        self.store = store
        self.onSave = onSave
    }

    private var validationError: String? {
        if draft.value.trimmingCharacters(in: .whitespaces).isEmpty {
            return "Enter what Vaaniq should do."
        }
        return store.validationError(for: draft)
    }

    private var isValid: Bool { validationError == nil }

    var body: some View {
        NavigationStack {
            Form {
                Section("When I say") {
                    TextField("Trigger phrase, e.g. movie mode",
                              text: $draft.trigger)
                        .autocorrectionDisabled()
                }
                Section("Do this") {
                    Picker("Action", selection: $draft.kind) {
                        ForEach(CustomAction.Kind.allCases, id: \.self) { kind in
                            Text(kind.displayName).tag(kind)
                        }
                    }
                    TextField(draft.kind.valueHint, text: $draft.value)
                        .autocorrectionDisabled()
                        .textInputAutocapitalization(.never)
                }
                Section("Confirmation (optional)") {
                    TextField("What Vaaniq says, e.g. Movie mode on.",
                              text: $draft.reply)
                }
                Section {
                    Toggle("Enabled", isOn: $draft.isEnabled)
                    if saveFailed {
                        Label("Save failed — your change was not stored.",
                              systemImage: "exclamationmark.triangle")
                            .font(.footnote).foregroundStyle(.red)
                    }
                    if let validationError {
                        Label(validationError,
                              systemImage: "exclamationmark.triangle")
                            .font(.footnote)
                            .foregroundStyle(.orange)
                    }
                }
            }
            .navigationTitle("Custom Action")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") {
                        if onSave(draft) {
                            dismiss()
                        } else {
                            saveFailed = true
                        }
                    }
                    .disabled(!isValid)
                }
            }
        }
    }
}

/// View/delete encrypted on-device memories.
struct MemoriesView: View {
    @ObservedObject var store: MemoryStore
    @State private var showDeleteAllConfirm = false

    var body: some View {
        List {
            Section {
                Text("Stored encrypted (AES-256-GCM, key in Keychain) on "
                     + "this iPhone only — never synced, never uploaded. "
                     + "Add by saying “remember that…”")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
            if store.memories.isEmpty {
                Text("No memories yet.")
                    .foregroundStyle(.secondary)
            }
            ForEach(store.memories.reversed()) { memory in
                VStack(alignment: .leading, spacing: 4) {
                    Text(memory.text)
                    Text(memory.createdAt, style: .date)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                .swipeActions {
                    Button(role: .destructive) {
                        store.delete(id: memory.id)
                    } label: {
                        Label("Delete", systemImage: "trash")
                    }
                }
            }
            .onDelete { offsets in
                // List shows newest first; map back to store order.
                let reversed = Array(store.memories.reversed())
                for offset in offsets {
                    store.delete(id: reversed[offset].id)
                }
            }
            if !store.memories.isEmpty || store.loadError != nil {
                Section {
                    Button("Delete all memories", role: .destructive) {
                        showDeleteAllConfirm = true
                    }
                }
            }
        }
        .navigationTitle("Memory")
        .toolbar { EditButton() }
        .confirmationDialog("Delete all memories?",
                            isPresented: $showDeleteAllConfirm,
                            titleVisibility: .visible) {
            Button("Delete all", role: .destructive) { store.deleteAll() }
            Button("Cancel", role: .cancel) {}
        }
    }
}
