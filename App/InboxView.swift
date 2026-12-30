import VaaniqActions
import SwiftUI

/// Inbox screen. Populated via the Gmail API once connected; until then it
/// explains honestly why Apple Mail can't be read and what to do.
struct InboxView: View {
    @ObservedObject var gmail: GmailService
    @Environment(\.dismiss) private var dismiss
    @State private var messages: [GmailMessage] = []
    @State private var errorText: String?
    @State private var isLoading = false

    var body: some View {
        NavigationStack {
            Group {
                if !gmail.isConnected {
                    VStack(spacing: 16) {
                        Image(systemName: "envelope.open")
                            .font(.system(size: 44))
                            .foregroundStyle(.cyan)
                        Text("Gmail isn't connected yet")
                            .font(.headline)
                        Text("""
                        iOS doesn't let any app read Apple Mail — that's an Apple \
                        privacy rule, not a Vaaniq limitation.

                        To let Vaaniq read and search your email, connect Gmail \
                        with the one-time Google Cloud OAuth setup in the project \
                        README (“Gmail setup”, about 10 minutes).

                        Sending email already works with no setup: just say \
                        “send an email to …” and Vaaniq opens a draft for you \
                        to review and send.
                        """)
                        .font(.callout)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                    }
                    .padding()
                } else if isLoading {
                    ProgressView("Loading inbox…")
                } else if let errorText {
                    VStack(spacing: 12) {
                        Text(errorText)
                            .foregroundStyle(.red)
                            .multilineTextAlignment(.center)
                        Button("Retry") { Task { await load() } }
                    }
                    .padding()
                } else if messages.isEmpty {
                    Text("Inbox is empty. Nice.")
                        .foregroundStyle(.secondary)
                } else {
                    List(messages) { message in
                        VStack(alignment: .leading, spacing: 4) {
                            HStack {
                                Text(message.from)
                                    .font(.subheadline.bold())
                                    .lineLimit(1)
                                Spacer()
                                if let date = message.date {
                                    Text(date, style: .relative)
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                }
                            }
                            Text(message.subject)
                                .font(.callout)
                                .lineLimit(1)
                            Text(message.snippet)
                                .font(.caption)
                                .foregroundStyle(.secondary)
                                .lineLimit(2)
                        }
                        .padding(.vertical, 2)
                    }
                    .refreshable { await load() }
                }
            }
            .navigationTitle("Inbox")
            .toolbar {
                Button("Done") { dismiss() }
            }
            .task { await load() }
        }
    }

    private func load() async {
        guard gmail.isConnected else { return }
        isLoading = true
        errorText = nil
        do {
            messages = try await gmail.listMessages()
        } catch {
            errorText = error.localizedDescription
        }
        isLoading = false
    }
}
