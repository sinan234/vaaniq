import Foundation

/// Normalised action produced by the Rust core (`vaaniq_parse_command`).
/// The model never touches the phone directly — it proposes, Rust
/// validates, Swift executes, and the user confirms anything outbound.
public enum VaaniqAction: Equatable {
    case sendEmail(to: String, subject: String, body: String, reply: String)
    case readEmail(query: String, reply: String)
    case createReminder(title: String, dueHint: String, reply: String)
    case createEvent(title: String, whenHint: String, reply: String)
    case openURL(url: URL, reply: String)
    case chat(reply: String)

    public var spokenReply: String {
        switch self {
        case .sendEmail(_, _, _, let r), .readEmail(_, let r),
             .createReminder(_, _, let r), .createEvent(_, _, let r),
             .openURL(_, let r), .chat(let r):
            return r
        }
    }

    /// Decode the JSON string returned by the Rust core.
    public static func decode(fromJSON json: String) -> VaaniqAction {
        guard let data = json.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let name = obj["action"] as? String
        else { return .chat(reply: "I didn't quite get that.") }

        func s(_ key: String) -> String { obj[key] as? String ?? "" }
        let reply = s("reply").isEmpty ? "Done." : s("reply")

        switch name {
        case "send_email":
            return .sendEmail(to: s("to"), subject: s("subject"), body: s("body"), reply: reply)
        case "read_email":
            return .readEmail(query: s("query"), reply: reply)
        case "create_reminder":
            return .createReminder(title: s("title"), dueHint: s("due_hint"), reply: reply)
        case "create_event":
            return .createEvent(title: s("title"), whenHint: s("when_hint"), reply: reply)
        case "open_url":
            if let url = URL(string: s("url")) { return .openURL(url: url, reply: reply) }
            return .chat(reply: reply)
        default:
            return .chat(reply: reply)
        }
    }
}

public struct ChatTurn: Identifiable, Equatable {
    public enum Role { case user, assistant }
    public let id = UUID()
    public let role: Role
    public var text: String

    public init(role: Role, text: String) {
        self.role = role
        self.text = text
    }
}
