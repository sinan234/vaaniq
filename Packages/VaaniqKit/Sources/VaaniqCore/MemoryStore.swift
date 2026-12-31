import Combine
import Foundation

/// One fact the user asked Vaaniq to remember ("remember that ...").
public struct VaaniqMemory: Identifiable, Codable, Equatable {
    public var id: UUID
    public var text: String
    public var createdAt: Date

    public init(id: UUID = UUID(), text: String, createdAt: Date = Date()) {
        self.id = id
        self.text = text
        self.createdAt = createdAt
    }
}

/// Encrypted-at-rest, on-device memory.
///
/// Privacy design (defense in depth, honest limits in SECURITY.md):
/// - Payload is AES-256-GCM sealed with a random key that lives only in
///   the Keychain (`WhenUnlockedThisDeviceOnly`, never synced/backed up).
/// - The sealed file also gets complete Data Protection and is excluded
///   from iCloud backup.
/// - Retrieval is local keyword scoring — no embeddings leave the phone,
///   no server ever sees a memory. The user can view/delete everything
///   in Settings → Memory.
@MainActor
public final class MemoryStore: ObservableObject {
    @Published public private(set) var memories: [VaaniqMemory] = []
    /// Set when saved data exists but could not be loaded. While set,
    /// saves are refused so unreadable data is never overwritten.
    @Published public private(set) var loadError: String?

    private let fileURL: URL
    private static let keychainAccount = "vaaniq.memory.key.v1"
    public static let maxMemories = 500

    public init(fileURL: URL? = nil) {
        if let fileURL {
            self.fileURL = fileURL
        } else {
            let base = FileManager.default
                .urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            self.fileURL = base.appendingPathComponent("vaaniq-memory.sealed")
        }
        load()
    }

    // MARK: - CRUD

    @discardableResult
    public func remember(_ text: String) -> VaaniqMemory? {
        let cleaned = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleaned.isEmpty, loadError == nil,
              memories.count < Self.maxMemories else { return nil }
        let memory = VaaniqMemory(text: String(cleaned.prefix(500)))
        memories.append(memory)
        guard save() else {
            memories.removeAll { $0.id == memory.id }
            return nil
        }
        return memory
    }

    @discardableResult
    public func delete(id: UUID) -> Bool {
        let backup = memories
        memories.removeAll { $0.id == id }
        if !save() { memories = backup; return false }
        return true
    }

    @discardableResult
    public func delete(at offsets: IndexSet) -> Bool {
        let backup = memories
        // Foundation-only removal (remove(atOffsets:) is a SwiftUI
        // extension; Core must not depend on SwiftUI). Descending
        // order keeps earlier indices valid while removing.
        for index in offsets.sorted(by: >) where memories.indices.contains(index) {
            memories.remove(at: index)
        }
        if !save() { memories = backup; return false }
        return true
    }

    @discardableResult
    public func deleteAll() -> Bool {
        // Destroy key + file (+ quarantined copies): delete means delete.
        let destroyed = SecureStore.destroy(
            fileURL: fileURL, keyAccount: Self.keychainAccount)
        if destroyed {
            memories.removeAll()
            loadError = nil
        }
        return destroyed
    }

    /// Reset an unreadable store (explicit user recovery path).
    @discardableResult
    public func resetUnreadable() -> Bool { deleteAll() }

    /// Delete memories matching a spoken query; returns how many went.
    /// Delete exactly these memories; returns count actually persisted.
    @discardableResult
    public func forget(ids: Set<UUID>) -> Int {
        let backup = memories
        memories.removeAll { ids.contains($0.id) }
        let removed = backup.count - memories.count
        guard removed > 0 else { return 0 }
        if !save() { memories = backup; return 0 }
        return removed
    }

    @discardableResult
    public func forget(matching query: String) -> Int {
        forget(ids: Set(search(query, limit: Int.max).map(\.id)))
    }

    // MARK: - Retrieval (keyword scoring, fully local)

    /// Memories relevant to a query, best first. Stop-words are ignored;
    /// score = distinct query terms present in the memory.
    public func search(_ query: String, limit: Int = 5) -> [VaaniqMemory] {
        let terms = Self.terms(in: query)
        // Empty/stop-word-only query matches NOTHING. Returning recent
        // memories here once made "forget about that" delete everything.
        guard !terms.isEmpty else { return [] }
        return memories
            .map { memory -> (VaaniqMemory, Int) in
                let words = Set(Self.terms(in: memory.text))
                return (memory, terms.intersection(words).count)
            }
            .filter { $0.1 > 0 }
            .sorted { $0.1 > $1.1 }
            .prefix(limit)
            .map(\.0)
    }

    /// Context block injected into the LLM prompt so chat can use memory.
    /// Empty when nothing is relevant (keeps the 4k context lean).
    public func promptContext(for query: String) -> String {
        let hits = search(query, limit: 5)
        guard !hits.isEmpty else { return "" }
        let lines = hits.map { "- \($0.text)" }.joined(separator: "\n")
        return "Things the user asked you to remember (use only if relevant):\n\(lines)"
    }

    private static let stopWords: Set<String> = [
        "the", "a", "an", "is", "are", "my", "me", "i", "you", "about",
        "what", "did", "tell", "do", "does", "that", "to", "of", "for",
        "and", "or", "in", "on", "it", "this",
    ]

    private static func terms(in text: String) -> Set<String> {
        // Keep short alphanumeric tokens like "KL"/"13" (plate numbers);
        // drop only stop-words and single letters.
        Set(text.lowercased()
            .components(separatedBy: CharacterSet.alphanumerics.inverted)
            .filter { $0.count >= 2 && !stopWords.contains($0) })
    }

    /// Most recent memories (explicit recall-all, never used by forget).
    public func recent(limit: Int = 5) -> [VaaniqMemory] {
        Array(memories.suffix(limit).reversed())
    }

    /// Matches a forget query would delete, for confirmation UI.
    public func forgetCandidates(matching query: String) -> [VaaniqMemory] {
        search(query, limit: Int.max)
    }

    // MARK: - Sealed persistence

    private func load() {
        switch SecureStore.load(fileURL: fileURL,
                                keyAccount: Self.keychainAccount) {
        case .absent:
            memories = []
        case .loaded(let plain):
            if let decoded = try? JSONDecoder().decode(
                [VaaniqMemory].self, from: plain) {
                memories = decoded
            } else {
                loadError = "Saved memories could not be decoded; "
                    + "they were left untouched."
            }
        case .unreadable(let message):
            loadError = message
            memories = []
        }
    }

    @discardableResult
    private func save() -> Bool {
        guard loadError == nil,
              let plain = try? JSONEncoder().encode(memories)
        else { return false }
        return SecureStore.save(plain, fileURL: fileURL,
                                keyAccount: Self.keychainAccount)
    }
}
