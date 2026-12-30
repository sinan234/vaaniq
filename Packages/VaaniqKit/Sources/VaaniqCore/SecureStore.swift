import CryptoKit
import Foundation
import Security

/// Shared sealed-file persistence: AES-256-GCM with a random Keychain
/// key (this-device-only, never synced), complete Data Protection,
/// backup exclusion. Used by MemoryStore and CustomActionStore so
/// personal data is never plaintext on disk.
///
/// Failure contract (data-loss prevention):
/// - Missing file is a normal empty state.
/// - Present-but-unreadable file is an ERROR: callers must surface it
///   and must never save over it (the file is quarantined instead).
/// - save() returns success; callers must not claim "saved" on false.
enum SecureStore {
    enum LoadResult {
        case absent
        case loaded(Data)
        case unreadable(String)
    }

    static func load(fileURL: URL, keyAccount: String) -> LoadResult {
        guard FileManager.default.fileExists(atPath: fileURL.path) else {
            // A quarantined copy from a previous launch must keep
            // surfacing until the user resets — never silently empty.
            let directory = fileURL.deletingLastPathComponent()
            let prefix = fileURL.lastPathComponent + ".corrupt-"
            let siblings = (try? FileManager.default
                .contentsOfDirectory(atPath: directory.path)) ?? []
            if siblings.contains(where: { $0.hasPrefix(prefix) }) {
                return .unreadable(
                    "Previously saved data was unreadable and quarantined. "
                    + "Reset it in Settings to start fresh.")
            }
            return .absent
        }
        guard let sealed = try? Data(contentsOf: fileURL) else {
            return .unreadable("Saved data exists but could not be read.")
        }
        guard let key = loadOrCreateKey(account: keyAccount) else {
            return .unreadable("Encryption key unavailable (device locked?).")
        }
        guard let box = try? AES.GCM.SealedBox(combined: sealed),
              let plain = try? AES.GCM.open(box, using: key)
        else {
            quarantine(fileURL)
            return .unreadable(
                "Saved data could not be decrypted and was quarantined, not deleted.")
        }
        return .loaded(plain)
    }

    @discardableResult
    static func save(_ plain: Data, fileURL: URL, keyAccount: String) -> Bool {
        guard let key = loadOrCreateKey(account: keyAccount),
              let sealed = try? AES.GCM.seal(plain, using: key).combined
        else { return false }
        let directory = fileURL.deletingLastPathComponent()
        do {
            try FileManager.default.createDirectory(
                at: directory, withIntermediateDirectories: true)
            try sealed.write(to: fileURL,
                             options: [.atomic, .completeFileProtection])
        } catch {
            return false
        }
        var url = fileURL
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        // Best-effort by platform design; failure is logged, not hidden
        // behind a false "guaranteed" claim in docs.
        if (try? url.setResourceValues(values)) == nil {
            VaaniqLog.security.warning("Backup exclusion could not be set")
        }
        return true
    }

    @discardableResult
    static func destroy(fileURL: URL, keyAccount: String) -> Bool {
        var ok = (try? FileManager.default.removeItem(at: fileURL)) != nil
            || !FileManager.default.fileExists(atPath: fileURL.path)
        // Quarantined corrupt copies are still user data: delete them too.
        let directory = fileURL.deletingLastPathComponent()
        let prefix = fileURL.lastPathComponent + ".corrupt-"
        if let siblings = try? FileManager.default
            .contentsOfDirectory(atPath: directory.path) {
            for name in siblings where name.hasPrefix(prefix) {
                if (try? FileManager.default.removeItem(
                    at: directory.appendingPathComponent(name))) == nil {
                    ok = false
                }
            }
        }
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: "dev.sinan.vaaniq",
            kSecAttrAccount as String: keyAccount,
        ]
        let status = SecItemDelete(query as CFDictionary)
        return ok && (status == errSecSuccess || status == errSecItemNotFound)
    }

    private static func quarantine(_ fileURL: URL) {
        let stamp = Int(Date().timeIntervalSince1970)
        let quarantined = fileURL.appendingPathExtension("corrupt-\(stamp)")
        try? FileManager.default.moveItem(at: fileURL, to: quarantined)
    }

    /// Random 256-bit key in the Keychain, this-device-only, created
    /// once. Duplicate-item (race / pre-existing) re-reads instead of
    /// permanently breaking the store.
    static func loadOrCreateKey(account: String) -> SymmetricKey? {
        if let existing = readKey(account: account) { return existing }
        let key = SymmetricKey(size: .bits256)
        let keyData = key.withUnsafeBytes { Data($0) }
        let add: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: "dev.sinan.vaaniq",
            kSecAttrAccount as String: account,
            kSecValueData as String: keyData,
            kSecAttrAccessible as String:
                kSecAttrAccessibleWhenUnlockedThisDeviceOnly,
            kSecAttrSynchronizable as String: false,
        ]
        let status = SecItemAdd(add as CFDictionary, nil)
        if status == errSecSuccess { return key }
        if status == errSecDuplicateItem { return readKey(account: account) }
        return nil
    }

    private static func readKey(account: String) -> SymmetricKey? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: "dev.sinan.vaaniq",
            kSecAttrAccount as String: account,
            kSecAttrSynchronizable as String: false,
            kSecReturnData as String: true,
        ]
        var item: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &item) == errSecSuccess,
              let data = item as? Data, data.count == 32
        else { return nil }
        return SymmetricKey(data: data)
    }
}
