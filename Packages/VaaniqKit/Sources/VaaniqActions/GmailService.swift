import Security
import Combine
import Foundation

/// Gmail API client skeleton (read/list + send).
///
/// IMPORTANT HONESTY NOTE: iOS apps cannot read Apple Mail. The only way
/// for Vaaniq to *read* email is the Gmail API with OAuth. That needs a
/// Google Cloud project + OAuth client ID that only the account owner can
/// create, so this file is a complete, working client *once* a valid
/// access token is supplied — the OAuth sign-in flow itself is the one
/// piece left to wire up. Full step-by-step in README → "Gmail setup".
///
/// Until then, sending works with zero setup via MailComposerView, and
/// "read my email" opens the inbox screen explaining the setup.
public struct GmailMessage: Identifiable, Equatable {
    public let id: String
    public let from: String
    public let subject: String
    public let snippet: String
    public let date: Date?
}

@MainActor
public final class GmailService: ObservableObject {
    public enum GmailError: LocalizedError {
        case notConnected
        case http(Int, String)
        case decoding

        public var errorDescription: String? {
            switch self {
            case .notConnected:
                return "Gmail isn't connected yet. See README → Gmail setup."
            case .http(let code, let body):
                return "Gmail API error \(code): \(body.prefix(200))"
            case .decoding:
                return "Couldn't read Gmail's response."
            }
        }
    }

    /// OAuth access token, stored in the Keychain once sign-in is wired up.
    /// TODO(owner): populate via GoogleSignIn / ASWebAuthenticationSession
    /// with scope https://www.googleapis.com/auth/gmail.modify
    /// (see README). Never hard-code a token here.
    @Published public var accessToken: String? {
        didSet {
            // On Keychain failure, roll back so UI never claims a
            // state that didn't persist (esp. disconnect).
            if !KeychainStore.save(accessToken, for: "gmailAccessToken"),
               accessToken != oldValue {
                accessToken = oldValue
            }
        }
    }

    public init() {
        accessToken = KeychainStore.load("gmailAccessToken")
    }

    public var isConnected: Bool { accessToken?.isEmpty == false }

    @discardableResult
    public func disconnect() -> Bool {
        accessToken = nil
        return accessToken == nil
    }

    // MARK: - API

    public func listMessages(query: String = "", maxResults: Int = 20) async throws -> [GmailMessage] {
        var components = URLComponents(string: "https://gmail.googleapis.com/gmail/v1/users/me/messages")!
        components.queryItems = [
            URLQueryItem(name: "maxResults", value: String(maxResults)),
            URLQueryItem(name: "q", value: query.isEmpty ? "in:inbox" : query),
        ]
        let list: MessageListResponse = try await get(components.url!)
        var messages: [GmailMessage] = []
        for ref in list.messages ?? [] {
            if let message = try? await fetchMessage(id: ref.id) {
                messages.append(message)
            }
        }
        return messages
    }

    public func fetchMessage(id: String) async throws -> GmailMessage {
        var components = URLComponents(
            string: "https://gmail.googleapis.com/gmail/v1/users/me/messages/"
                + (id.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) ?? id))!
        components.queryItems = [
            URLQueryItem(name: "format", value: "metadata"),
            URLQueryItem(name: "metadataHeaders", value: "From"),
            URLQueryItem(name: "metadataHeaders", value: "Subject"),
            URLQueryItem(name: "metadataHeaders", value: "Date"),
        ]
        let raw: MessageResponse = try await get(components.url!)
        // Duplicate headers are sender-controlled; uniqueKeysWithValues
        // would trap. First value wins.
        let headers = Dictionary(
            (raw.payload?.headers ?? []).map { ($0.name.lowercased(), $0.value) },
            uniquingKeysWith: { first, _ in first })
        return GmailMessage(
            id: raw.id,
            from: headers["from"] ?? "Unknown sender",
            subject: headers["subject"] ?? "(no subject)",
            snippet: raw.snippet ?? "",
            date: raw.internalDate.flatMap { Double($0) }
                .map { Date(timeIntervalSince1970: $0 / 1000) }
        )
    }

    /// Send via Gmail API. Callers must still confirm with the user first.
    public func send(to: String, subject: String, body: String) async throws {
        // Header-injection defense: single-line fields only.
        func header(_ value: String) -> String {
            value.replacingOccurrences(of: "\r", with: " ")
                .replacingOccurrences(of: "\n", with: " ")
        }
        let rfc822 = """
        To: \(header(to))\r
        Subject: \(header(subject))\r
        Content-Type: text/plain; charset="UTF-8"\r
        \r
        \(body)
        """
        let encoded = Data(rfc822.utf8).base64EncodedString()
            .replacingOccurrences(of: "+", with: "-")
            .replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: "=", with: "")
        let url = URL(string: "https://gmail.googleapis.com/gmail/v1/users/me/messages/send")!
        var request = try authorizedRequest(url)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = try JSONSerialization.data(withJSONObject: ["raw": encoded])
        let (_, response) = try await URLSession.shared.data(for: request)
        guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
            throw GmailError.http((response as? HTTPURLResponse)?.statusCode ?? -1, "send failed")
        }
    }

    // MARK: - Plumbing

    private func authorizedRequest(_ url: URL) throws -> URLRequest {
        guard let accessToken, !accessToken.isEmpty else { throw GmailError.notConnected }
        var request = URLRequest(url: url)
        request.setValue("Bearer \(accessToken)", forHTTPHeaderField: "Authorization")
        return request
    }

    private func get<T: Decodable>(_ url: URL) async throws -> T {
        let request = try authorizedRequest(url)
        let (data, response) = try await URLSession.shared.data(for: request)
        guard let http = response as? HTTPURLResponse else { throw GmailError.decoding }
        guard (200..<300).contains(http.statusCode) else {
            throw GmailError.http(http.statusCode, String(data: data, encoding: .utf8) ?? "")
        }
        do {
            return try JSONDecoder().decode(T.self, from: data)
        } catch {
            throw GmailError.decoding
        }
    }

    private struct MessageListResponse: Decodable {
        struct Ref: Decodable { let id: String }
        let messages: [Ref]?
    }

    private struct MessageResponse: Decodable {
        struct Header: Decodable { let name: String; let value: String }
        struct Payload: Decodable { let headers: [Header]? }
        let id: String
        let snippet: String?
        let internalDate: String?
        let payload: Payload?
    }
}

/// Minimal Keychain wrapper for the Gmail token.
public enum KeychainStore {
    @discardableResult
    public static func save(_ value: String?, for key: String) -> Bool {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: "dev.sinan.vaaniq",
            kSecAttrAccount as String: key,
        ]
        let deleteStatus = SecItemDelete(query as CFDictionary)
        guard let value, let data = value.data(using: .utf8) else {
            return deleteStatus == errSecSuccess
                || deleteStatus == errSecItemNotFound
        }
        var attributes = query
        attributes[kSecValueData as String] = data
        attributes[kSecAttrAccessible as String] =
            kSecAttrAccessibleWhenUnlockedThisDeviceOnly
        attributes[kSecAttrSynchronizable as String] = false
        return SecItemAdd(attributes as CFDictionary, nil) == errSecSuccess
    }

    public static func load(_ key: String) -> String? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: "dev.sinan.vaaniq",
            kSecAttrAccount as String: key,
            kSecAttrSynchronizable as String: false,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        var result: AnyObject?
        guard SecItemCopyMatching(query as CFDictionary, &result) == errSecSuccess,
              let data = result as? Data
        else { return nil }
        return String(data: data, encoding: .utf8)
    }
}
